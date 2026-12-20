#!/usr/bin/env bash
# Cenários de falha e de ponta a ponta contra o ambiente do Docker Compose, com verificação de cada
# resultado: respostas HTTP, health checks, métricas, traces (Tempo) e logs (Loki).
#
#   docker compose up -d --build --wait
#   scripts/resilience-scenarios.sh
#
# ATENÇÃO: cria um produto e pedidos de teste, para e reinicia containers (Catalog, RabbitMQ,
# Notification) e deixa duas mensagens na DLQ. Rode num ambiente de teste, não sobre dados que importam.
# Leva cerca de 5 minutos. Termina com código 1 se algum cenário falhar.
set -uo pipefail

GW=${GATEWAY_URL:-http://localhost:5000}
ORDER=${ORDER_URL:-http://localhost:5002}
NOTIFICATION=${NOTIFICATION_URL:-http://localhost:5003}
RABBIT_API=${RABBITMQ_API_URL:-http://localhost:15672/api}
RABBIT_AUTH=${RABBITMQ_USER:-microcommerce}:${RABBITMQ_PASSWORD:-microcommerce}
GRAFANA_CONTAINER=microcommerce-java-grafana   # Tempo e Loki só são alcançáveis pela rede interna

PASSED=0
FAILED=0
pass() { echo "  [OK]    $1"; PASSED=$((PASSED + 1)); }
fail() { echo "  [FALHA] $1"; FAILED=$((FAILED + 1)); }
check() { if [ "$2" = "$3" ]; then pass "$1 ($2)"; else fail "$1: esperado '$3', obtido '$2'"; fi; }
section() { echo; echo "== $1"; }

status_of() { curl -s -o /dev/null -w '%{http_code}' "$@"; }
body_of() { curl -s "$@"; }
json_field() { grep -o "\"$1\":\"[^\"]*\"" | head -1 | cut -d'"' -f4; }

wait_until() { # descrição, tentativas (2 s cada), comando...
  local description=$1 attempts=$2; shift 2
  for _ in $(seq 1 "$attempts"); do "$@" >/dev/null 2>&1 && return 0; sleep 2; done
  echo "  (tempo esgotado: $description)"; return 1
}
ready() { [ "$(status_of "$1/health/ready")" = "200" ]; }
notified() { body_of "$NOTIFICATION/api/notifications?count=100" | grep -q "$1"; }

metric() { # endpoint, nome com labels (soma das séries que casam)
  curl -s "$1/actuator/prometheus" | grep "^$2" | awk '{ s += $NF } END { printf "%d", s }'
}

create_order() { # productId, quantidade, correlationId -> "status id"
  local response
  response=$(curl -s -w '\n%{http_code}' -X POST "$GW/api/orders" -H 'Content-Type: application/json' \
    -H "X-Correlation-Id: $3" \
    -d "{\"customerEmail\":\"resiliencia@exemplo.com\",\"items\":[{\"productId\":\"$1\",\"quantity\":$2}]}")
  echo "$(echo "$response" | tail -1) $(echo "$response" | head -1 | json_field id)"
}

publish_raw() { # payload JSON (string escapada), direto no exchange de pedidos pela API do RabbitMQ
  curl -s -u "$RABBIT_AUTH" -H 'Content-Type: application/json' -X POST \
    "$RABBIT_API/exchanges/%2F/microcommerce.orders/publish" \
    -d "{\"properties\":{\"content_type\":\"application/json\"},\"routing_key\":\"order.created\",\"payload\":$1,\"payload_encoding\":\"string\"}" >/dev/null
}
queue_ready() { curl -s -u "$RABBIT_AUTH" "$RABBIT_API/queues/%2F/$1" | grep -o '"messages_ready":[0-9]*' | head -1 | cut -d: -f2; }

tempo_search() { # TraceQL -> primeiro traceID
  docker exec "$GRAFANA_CONTAINER" curl -s -G http://tempo:3200/api/search --data-urlencode "q=$1" \
    --data-urlencode "start=$(( $(date +%s) - 3600 ))" --data-urlencode "end=$(( $(date +%s) + 60 ))" \
    | grep -o '"traceID":"[^"]*"' | head -1 | cut -d'"' -f4
}
trace_services() { # traceID -> serviços distintos no trace
  docker exec "$GRAFANA_CONTAINER" curl -s "http://tempo:3200/api/traces/$1" \
    | grep -o '"service.name","value":{"stringValue":"[^"]*"' | sed 's/.*"stringValue":"//; s/"$//' | sort -u | tr '\n' ' '
}
loki_services() { # traceID -> serviços com logs desse trace
  docker exec "$GRAFANA_CONTAINER" curl -s -G http://loki:3100/loki/api/v1/query_range \
    --data-urlencode "query={service_name=~\".+\"} | trace_id=\"$1\"" --data-urlencode 'since=1h' \
    | grep -o '"service_name":"[^"]*"' | cut -d'"' -f4 | sort -u | tr '\n' ' '
}

# ---------------------------------------------------------------------------------------------
section "Pré-condições"
for url in "$GW" http://localhost:5001 "$ORDER" "$NOTIFICATION"; do
  if ready "$url"; then pass "$url pronto"; else fail "$url não está pronto"; exit 1; fi
done
PRODUCT=$(body_of -X POST "$GW/api/products" -H 'Content-Type: application/json' \
  -d '{"name":"Produto de resiliência","description":"cenários de falha","price":10.00,"stockQuantity":100}' | json_field id)
[ -n "$PRODUCT" ] && pass "produto de teste $PRODUCT" || { fail "produto de teste não criado"; exit 1; }

# ---------------------------------------------------------------------------------------------
section "1. Fluxo completo: gateway -> Order -> Catalog -> outbox -> RabbitMQ -> Notification"
CORRELATION=$(cat /proc/sys/kernel/random/uuid)
read -r STATUS ID <<< "$(create_order "$PRODUCT" 2 "$CORRELATION")"
check "POST /api/orders" "$STATUS" "201"
wait_until "notificação" 15 notified "$ID" && pass "notificação do pedido registrada" || fail "notificação não chegou"
# O trace só fica pesquisável no Tempo alguns segundos depois de terminar (exportação em lote e
# indexação): tenta por até 60 s.
TRACE=""
for _ in $(seq 1 30); do
  TRACE=$(tempo_search "{ span.correlation.id = \"$CORRELATION\" }")
  [ -n "$TRACE" ] && break
  sleep 2
done
if [ -n "$TRACE" ]; then
  pass "trace encontrado no Tempo pelo correlation.id ($TRACE)"
  check "serviços no trace" "$(trace_services "$TRACE")" "api-gateway catalog-service notification-service order-service "
  LOGS=$(loki_services "$TRACE")
  case "$LOGS" in *notification-service*order-service*|*order-service*notification-service*) pass "logs do trace no Loki: $LOGS";; *) fail "logs do trace no Loki: '$LOGS'";; esac
else
  fail "trace não encontrado no Tempo pelo correlation.id"
fi

# ---------------------------------------------------------------------------------------------
section "2. Timeout: Catalog congelado (docker pause)"
docker pause microcommerce-java-catalog >/dev/null
START=$(date +%s)
read -r STATUS _ <<< "$(create_order "$PRODUCT" 1 "$(cat /proc/sys/kernel/random/uuid)")"
ELAPSED=$(( $(date +%s) - START ))
docker unpause microcommerce-java-catalog >/dev/null
check "POST /api/orders com o Catalog sem responder" "$STATUS" "503"
if [ "$ELAPSED" -ge 6 ] && [ "$ELAPSED" -le 12 ]; then pass "3 tentativas de 3 s cortadas pelo timeout (${ELAPSED} s)"; else fail "duração ${ELAPSED} s, esperado entre 6 e 12 s"; fi

# ---------------------------------------------------------------------------------------------
section "3. Catalog fora do ar (docker stop) e circuit breaker"
REJECTED_BEFORE=$(metric "$ORDER" 'microcommerce_orders_rejected_total{reason="catalog_unavailable"')
docker stop microcommerce-java-catalog >/dev/null
check "GET /api/products pelo gateway" "$(status_of "$GW/api/products")" "502"
for _ in 1 2 3; do create_order "$PRODUCT" 1 "$(cat /proc/sys/kernel/random/uuid)" >/dev/null; done
START=$(date +%s%N)
read -r STATUS _ <<< "$(create_order "$PRODUCT" 1 "$(cat /proc/sys/kernel/random/uuid)")"
ELAPSED_MS=$(( ($(date +%s%N) - START) / 1000000 ))
check "POST /api/orders com o Catalog fora" "$STATUS" "503"
if [ "$ELAPSED_MS" -lt 1500 ]; then pass "circuito aberto: recusa sem chamar o Catalog (${ELAPSED_MS} ms)"; else fail "recusa levou ${ELAPSED_MS} ms (circuito não abriu?)"; fi
REJECTED_AFTER=$(metric "$ORDER" 'microcommerce_orders_rejected_total{reason="catalog_unavailable"')
check "métrica de recusas por catalog_unavailable (+4)" "$((REJECTED_AFTER - REJECTED_BEFORE))" "4"
docker start microcommerce-java-catalog >/dev/null
wait_until "Catalog pronto" 30 ready http://localhost:5001 && pass "Catalog de volta"
sleep 16 # circuito meio-aberto depois de 15 s
read -r STATUS _ <<< "$(create_order "$PRODUCT" 1 "$(cat /proc/sys/kernel/random/uuid)")"
check "POST /api/orders depois da volta do Catalog" "$STATUS" "201"
sleep 8
[ -n "$(tempo_search '{ resource.service.name = "order-service" && status = error }')" ] \
  && pass "traces com erro do Order no Tempo" || fail "nenhum trace com erro no Tempo"

# ---------------------------------------------------------------------------------------------
section "4. RabbitMQ fora do ar"
docker stop microcommerce-java-rabbitmq >/dev/null
read -r STATUS ID <<< "$(create_order "$PRODUCT" 1 "$(cat /proc/sys/kernel/random/uuid)")"
check "POST /api/orders com o broker fora (outbox)" "$STATUS" "201"
check "Order /health/ready" "$(body_of "$ORDER/health/ready")" "Healthy"
check "eventos no outbox" "$(metric "$ORDER" microcommerce_outbox_pending)" "1"
sleep 35
check "Order /health depois de 30 s" "$(body_of "$ORDER/health")" "Degraded"
check "Notification /health/ready" "$(status_of "$NOTIFICATION/health/ready")" "503"
docker start microcommerce-java-rabbitmq >/dev/null
wait_until "evento represado entregue" 50 notified "$ID" && pass "evento represado entregue e notificado" || fail "evento represado não chegou"
wait_until "Order Healthy" 15 sh -c "[ \"\$(curl -s $ORDER/health)\" = Healthy ]" && pass "Order de volta a Healthy" || fail "Order não voltou a Healthy"
check "eventos no outbox depois da volta" "$(metric "$ORDER" microcommerce_outbox_pending)" "0"

# ---------------------------------------------------------------------------------------------
section "5. Notification fora do ar"
wait_until "Notification pronto" 15 ready "$NOTIFICATION"
docker stop microcommerce-java-notification >/dev/null
read -r STATUS ID <<< "$(create_order "$PRODUCT" 1 "$(cat /proc/sys/kernel/random/uuid)")"
check "POST /api/orders com o Notification fora" "$STATUS" "201"
wait_until "mensagem na fila" 10 sh -c "[ \"\$(curl -s -u $RABBIT_AUTH $RABBIT_API/queues/%2F/notification.order-created | grep -o '\"messages_ready\":[0-9]*' | head -1 | cut -d: -f2)\" = 1 ]" \
  && pass "mensagem esperando na fila durável" || fail "mensagem não ficou na fila"
docker start microcommerce-java-notification >/dev/null
wait_until "Notification pronto" 30 ready "$NOTIFICATION"
wait_until "mensagem consumida" 15 notified "$ID" && pass "mensagem consumida quando o Notification voltou" || fail "mensagem não foi consumida"

# ---------------------------------------------------------------------------------------------
section "6. Falha no processamento do evento: retry e DLQ"
DLQ_BEFORE=$(queue_ready notification.order-created.dlq)
FAILED_BEFORE=$(metric "$NOTIFICATION" microcommerce_notifications_failed_total)
# Evento sem orderId: o processamento falha (não há pedido para notificar) em todas as tentativas.
publish_raw "\"{\\\"eventId\\\":\\\"$(cat /proc/sys/kernel/random/uuid)\\\",\\\"customerEmail\\\":\\\"a@b.c\\\",\\\"orderDate\\\":\\\"2026-12-20T00:00:00Z\\\",\\\"totalAmount\\\":1,\\\"version\\\":1}\""
wait_until "mensagem na DLQ" 10 sh -c "[ \"\$(curl -s -u $RABBIT_AUTH $RABBIT_API/queues/%2F/notification.order-created.dlq | grep -o '\"messages_ready\":[0-9]*' | head -1 | cut -d: -f2)\" -gt $DLQ_BEFORE ]" \
  && pass "mensagem na DLQ depois das tentativas" || fail "mensagem não chegou à DLQ"
check "tentativas que falharam (métrica)" "$(( $(metric "$NOTIFICATION" microcommerce_notifications_failed_total) - FAILED_BEFORE ))" "4"

section "7. Mensagem malformada: direto para a DLQ"
DLQ_BEFORE=$(queue_ready notification.order-created.dlq)
publish_raw '"{ isto nao e json"'
wait_until "mensagem malformada na DLQ" 10 sh -c "[ \"\$(curl -s -u $RABBIT_AUTH $RABBIT_API/queues/%2F/notification.order-created.dlq | grep -o '\"messages_ready\":[0-9]*' | head -1 | cut -d: -f2)\" -gt $DLQ_BEFORE ]" \
  && pass "mensagem malformada na DLQ, sem travar a fila" || fail "mensagem malformada não chegou à DLQ"

section "8. Idempotência: o mesmo evento entregue duas vezes"
EVENT=$(cat /proc/sys/kernel/random/uuid)
DUP_ORDER=$(cat /proc/sys/kernel/random/uuid)
DUP_BEFORE=$(metric "$NOTIFICATION" microcommerce_notifications_duplicates_ignored_total)
PAYLOAD="\"{\\\"eventId\\\":\\\"$EVENT\\\",\\\"orderId\\\":\\\"$DUP_ORDER\\\",\\\"customerEmail\\\":\\\"dup@exemplo.com\\\",\\\"orderDate\\\":\\\"2026-12-20T00:00:00Z\\\",\\\"totalAmount\\\":1,\\\"correlationId\\\":\\\"$(cat /proc/sys/kernel/random/uuid)\\\",\\\"version\\\":1}\""
publish_raw "$PAYLOAD"
publish_raw "$PAYLOAD"
wait_until "notificação do evento" 10 notified "$DUP_ORDER"
sleep 3
check "notificações para o evento repetido" "$(body_of "$NOTIFICATION/api/notifications?count=100" | grep -o "$DUP_ORDER" | wc -l | tr -d ' ')" "1"
check "duplicatas ignoradas (métrica)" "$(( $(metric "$NOTIFICATION" microcommerce_notifications_duplicates_ignored_total) - DUP_BEFORE ))" "1"

# ---------------------------------------------------------------------------------------------
section "Resultado"
echo "  $PASSED verificações passaram, $FAILED falharam."
[ "$FAILED" -eq 0 ]
