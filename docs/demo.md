# Roteiro de demonstração

Cenários para mostrar o projeto funcionando, cada um com o que fazer e o que observar. Leva de 15 a 20
minutos. Pré-requisito: o ambiente no ar.

```bash
docker compose up -d --build --wait
```

Abas úteis: Grafana (http://localhost:3000, `admin`/`microcommerce`), Swagger do Order
(http://localhost:5002/swagger) e o painel do RabbitMQ (http://localhost:15672, `microcommerce`/`microcommerce`).

## 1. Um pedido de ponta a ponta

```bash
# cadastra um produto pelo gateway (anote o "id")
curl -s -X POST http://localhost:5000/api/products -H "Content-Type: application/json" \
  -d '{"name":"Teclado mecânico","description":"ABNT2","price":349.90,"stockQuantity":10}'

# cria o pedido com um correlation id conhecido
curl -i -X POST http://localhost:5000/api/orders -H "Content-Type: application/json" \
  -H "X-Correlation-Id: 11111111-2222-3333-4444-555555555555" \
  -d '{"customerEmail":"ana@exemplo.com","items":[{"productId":"<id>","quantity":2}]}'

# a notificação gerada pelo evento
curl -s http://localhost:5003/api/notifications
```

**O que mostrar:**

- `201 Created` com `Location` apontando para o gateway (não para o serviço interno) e o mesmo
  `X-Correlation-Id`.
- O preço do item veio do Catalog, não do cliente.
- No Grafana, *Explore → Tempo* com `{ span.correlation.id = "11111111-2222-3333-4444-555555555555" }`:
  **um trace** com gateway, Order, as duas chamadas ao Catalog, as consultas ao banco, o `outbox.relay`
  (que roda depois, em segundo plano, e mesmo assim continua o trace), a publicação, o consumo e o
  `notification.process`.
- Num span, *Logs for this span*: os logs do pedido no Loki, com `trace_id` e `correlationId`.
- Dashboard **Distributed Tracing**: o mapa de serviços, com os bancos como nós.

## 2. Pedido recusado: todos os motivos de uma vez

```bash
curl -s -X POST http://localhost:5000/api/orders -H "Content-Type: application/json" \
  -d '{"customerEmail":"ana@exemplo.com","items":[
        {"productId":"00000000-0000-0000-0000-000000000001","quantity":1},
        {"productId":"<id>","quantity":999}]}'
```

**O que mostrar:** `422` com `errors` listando o produto inexistente **e** o estoque insuficiente, e o
`traceId` no corpo. No dashboard **Overview**, *Pedidos recusados por motivo*.

## 3. RabbitMQ fora do ar: o outbox segura o evento

```bash
docker stop microcommerce-java-rabbitmq
curl -s -o /dev/null -w '%{http_code}\n' -X POST http://localhost:5000/api/orders \
  -H "Content-Type: application/json" \
  -d '{"customerEmail":"ana@exemplo.com","items":[{"productId":"<id>","quantity":1}]}'   # 201
curl -s http://localhost:5002/health/ready    # Healthy: o Order continua aceitando pedidos
sleep 35; curl -s http://localhost:5002/health   # Degraded: evento parado há mais de 30 s
docker start microcommerce-java-rabbitmq
```

**O que mostrar:** o pedido foi aceito com o broker fora (gravar o pedido e o evento é uma transação
só); *Eventos no outbox* sobe no **Overview**; com o broker de volta, o evento sai, a notificação
aparece e o `/health` volta a Healthy. É a diferença entre o outbox e um "salva e publica".

## 4. Catalog fora do ar: timeout, retry e circuit breaker

```bash
docker pause microcommerce-java-catalog     # aceita a conexão e não responde
time curl -s -o /dev/null -w '%{http_code}\n' -X POST http://localhost:5000/api/orders \
  -H "Content-Type: application/json" \
  -d '{"customerEmail":"ana@exemplo.com","items":[{"productId":"<id>","quantity":1}]}'   # 503 em ~10 s
docker unpause microcommerce-java-catalog

docker stop microcommerce-java-catalog
for i in 1 2 3 4; do time curl -s -o /dev/null -w '%{http_code}\n' -X POST http://localhost:5000/api/orders \
  -H "Content-Type: application/json" \
  -d '{"customerEmail":"ana@exemplo.com","items":[{"productId":"<id>","quantity":1}]}'; done
docker start microcommerce-java-catalog
```

**O que mostrar:** com o Catalog congelado, 3 tentativas de 3 s; com ele parado, as primeiras recusas
tentam e falham, e depois o **circuito abre** e o 503 sai em milissegundos, sem esperar timeout.
`GET /api/products` pelo gateway responde 502. No dashboard **Distributed Tracing**, *Traces com erro*.

## 5. Falha no consumo: retry e DLQ

```bash
# evento sem orderId: o processamento falha em todas as tentativas
curl -s -u microcommerce:microcommerce -H "Content-Type: application/json" -X POST \
  http://localhost:15672/api/exchanges/%2F/microcommerce.orders/publish \
  -d '{"properties":{"content_type":"application/json"},"routing_key":"order.created","payload_encoding":"string",
       "payload":"{\"eventId\":\"aaaaaaaa-0000-0000-0000-000000000001\",\"customerEmail\":\"a@b.c\",\"totalAmount\":1,\"version\":1}"}'
```

**O que mostrar:** nos logs do Notification (`docker compose logs notification-service`), as tentativas
1 a 4; a mensagem em `notification.order-created.dlq` no painel do RabbitMQ e em *Mensagens na DLQ* no
dashboard **RabbitMQ**. Publicar duas vezes o mesmo evento válido gera um único e-mail (idempotência).

## 6. A mesma base, duas implementações

Com a versão .NET do MicroCommerce disponível:

```bash
docker compose down                       # desliga o Java (os dados ficam)
(cd <pasta do MicroCommerce .NET> && docker compose up -d --wait)
curl -s http://localhost:5000/api/orders/<id-do-pedido-criado-pelo-java>
```

**O que mostrar:** o .NET lê o pedido criado pelo Java, com o mesmo JSON, e o front funciona com
qualquer um dos dois. Banco, contratos e health checks são compatíveis nos dois sentidos
([database.md](database.md)).

## Automatizado

`scripts/resilience-scenarios.sh` executa os cenários 1, 3, 4 e 5 (e mais alguns) e confere cada
resultado. Cria dados de teste: use num ambiente de teste.
