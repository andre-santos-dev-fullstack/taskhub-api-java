# Métricas

Micrometer com registro Prometheus. Cada serviço expõe `/actuator/prometheus` (porta 8080 no container;
5000 a 5003 no host), que o Prometheus coleta.

## Técnicas

Da instrumentação do Spring Boot, sem código no projeto:

| Métrica (Prometheus) | O que mede | Serviços |
|---|---|---|
| `http_server_requests_seconds_*` | Requisições recebidas: quantidade, latência (histograma para percentis), status, `uri` em template | Todos |
| `http_client_requests_seconds_*` | Chamadas do Order ao Catalog, com `uri` em template (`/api/products/{id}`) | Order |
| `spring_cloud_gateway_requests_seconds_*` | Requisições por rota (`routeId`), status e resultado | Gateway |
| `jvm_memory_*`, `jvm_threads_*`, `jvm_gc_*` | Memória, threads e coleta de lixo | Todos |
| `process_cpu_usage`, `system_cpu_usage` | CPU | Todos |
| `hikaricp_connections_*`, `jdbc_connections_*` | Pool de conexões com o banco (ativas, ociosas, pendentes) | Catalog, Order |
| `jdbc_query_seconds_*` | Consultas ao banco (datasource-micrometer) | Catalog, Order |
| `rabbitmq_*` | Cliente AMQP: conexões, canais, mensagens publicadas, confirmadas, não roteadas, consumidas, rejeitadas | Order, Notification |
| `spring_rabbit_template_seconds_*`, `spring_rabbit_listener_seconds_*` | Tempo de publicação e de consumo (aparecem depois da primeira mensagem) | Order, Notification |
| `tomcat_threads_*` | Threads do servidor HTTP (`server.tomcat.mbeanregistry.enabled`) | Catalog, Order, Notification |

As métricas HTTP e de mensageria só aparecem depois da primeira requisição ou mensagem desde a
inicialização.

O estado dos serviços (no ar ou não) vem do próprio Prometheus: a métrica `up` de cada alvo coletado.

**Health checks ficam de fora.** `/health*` e `/actuator/*` não entram em `http_server_requests`: são
chamados a cada poucos segundos e distorceriam taxa e latência (`ObservabilityAutoConfiguration`).

## De negócio

| Métrica (Prometheus) | Tipo | Labels | Serviço |
|---|---|---|---|
| `microcommerce_products_registered_total` | Contador | — | Catalog |
| `microcommerce_orders_placed_total` | Contador | — | Order |
| `microcommerce_orders_cancelled_total` | Contador | — | Order |
| `microcommerce_orders_rejected_total` | Contador | `reason`: `product_not_found`, `insufficient_stock`, `catalog_unavailable` | Order |
| `microcommerce_orders_amount_sum` / `_count` / `_max` | Resumo | — | Order: valor total dos pedidos (R$) e quantidade |
| `microcommerce_events_published_total` | Contador | `event` | Order: eventos entregues ao broker |
| `microcommerce_events_publish_failures_total` | Contador | `event` | Order: tentativas de entrega que falharam |
| `microcommerce_outbox_pending` | Gauge | — | Order: eventos ainda não entregues |
| `microcommerce_events_consumed_total` | Contador | `event` | Notification (cada nova tentativa conta) |
| `microcommerce_notifications_sent_total` | Contador | — | Notification |
| `microcommerce_notifications_failed_total` | Contador | — | Notification (cada tentativa que falhou) |
| `microcommerce_notifications_duplicates_ignored_total` | Contador | — | Notification |
| `microcommerce_notifications_processing_seconds_*` | Timer (histograma) | `outcome`: `sent`, `failed` | Notification: tempo de processamento de um evento |

Os spans manuais (`order.create`, `catalog.validate-items`, `notification.process`) também geram
timers com o mesmo nome.

## Cardinalidade

Labels só com valores de um conjunto fixo e pequeno: nunca IDs de pedido, produto, cliente ou evento.
Esses identificadores vão para os **traces** (atributos de span) e para os **logs**, onde a cardinalidade
não custa caro.

Dois cuidados que o projeto precisou tomar:

- **URI em template.** O cliente do Catalog chama `uri("/api/products/{id}", id)`, e não a URI montada
  com o UUID: a métrica `http_client_requests` usa a URI como label, e a versão concatenada criaria uma
  série por produto.
- **Sem o sufixo `_created`.** O Prometheus trata `_created` como sufixo reservado (OpenMetrics): um
  contador `microcommerce.orders.created` seria exposto como `microcommerce_orders_total`. Daí
  `orders.placed` e `products.registered`.

## Diferença em relação à versão .NET

No .NET as métricas saem por OTLP para o Collector, que as expõe ao Prometheus. Aqui o Prometheus
coleta direto de cada serviço, como pede o enunciado. Os nomes das métricas são os do Micrometer, então
os dashboards das duas versões não são intercambiáveis.
