# Tracing distribuído

Micrometer Tracing com a bridge OpenTelemetry, propagação **W3C Trace Context** (`traceparent`) e
exportação OTLP. Um pedido gera **um único trace**, do gateway ao e-mail simulado.

## O trace de um pedido

Trace real de um `POST /api/orders`, como o Collector o recebeu (validação da Etapa 6):

```text
api-gateway            http post                                   server
api-gateway              HTTP POST                                 client
order-service              http post /api/orders                   server
order-service                order.create                          internal  (manual)
order-service                  catalog.validate-items              internal  (manual)
order-service                    http get                          client    ×2
catalog-service                    http get /api/products/{id}     server
catalog-service                    http get /api/products/{id}/availability
order-service                  query                               client    (JDBC: insert do pedido, do item e do evento)
order-service                outbox.relay                          internal  (manual, em segundo plano)
order-service                  microcommerce.orders/order.created send     producer
notification-service             notification.order-created receive        consumer
notification-service               notification.process                    internal  (manual)
```

```mermaid
sequenceDiagram
    participant G as Gateway
    participant O as Order
    participant K as Catalog
    participant DB as PostgreSQL
    participant MQ as RabbitMQ
    participant N as Notification

    G->>O: HTTP + traceparent
    O->>K: HTTP + traceparent (produto, disponibilidade)
    O->>DB: pedido + evento + traceparent no outbox
    Note over O: depois, em segundo plano
    O->>O: outbox.relay (filho do order.create, pelo traceparent gravado)
    O->>MQ: mensagem + header traceparent
    MQ->>N: consumo continua o trace
```

## Como o contexto atravessa cada fronteira

| Fronteira | Como | Quem faz |
|---|---|---|
| Cliente → Gateway → serviço | Header `traceparent` | Spring Cloud Gateway (observabilidade do gateway) |
| Order → Catalog | Header `traceparent` | `RestClient` do Spring Boot |
| Requisição → publicador do outbox | Coluna `outbox_messages.trace_parent` | `JpaEventOutbox` grava; `OutboxRelay` restaura |
| Order → RabbitMQ → Notification | Header `traceparent` na mensagem AMQP | Spring AMQP (`observation-enabled`) |

**O outbox é a fronteira que a instrumentação automática não cobre.** O evento é publicado depois, numa
thread agendada, fora da requisição. Sem o `traceparent` gravado com o evento, a publicação e o consumo
virariam um trace separado. O MassTransit faz isso sozinho na versão .NET; aqui é código do projeto
(`OutboxRelay`), coberto por `OutboxRelayIntegrationTest`.

## Spans manuais

Só onde a instrumentação automática não enxerga a operação de negócio como uma unidade, para não
duplicar spans:

| Span | Serviço | O que agrupa | Atributos |
|---|---|---|---|
| `order.create` | Order | O caso de uso inteiro | `order.item_count`, `order.id` |
| `catalog.validate-items` | Order | As chamadas ao Catalog de todos os itens | `catalog.items_checked`, `catalog.items_rejected` |
| `outbox.relay` | Order | Uma entrega do outbox (filho do `order.create`) | `messaging.message.id`, `event.type`; erro quando a entrega falha |
| `notification.process` | Notification | Idempotência, e-mail e registro | `messaging.message.id`, `order.id`, `correlation.id`, `notification.attempt` |

Os spans HTTP, JDBC e AMQP são da instrumentação do Spring Boot. As consultas JDBC vêm do
`datasource-micrometer`, só as consultas (`jdbc.includes=QUERY`).

## O que fica fora dos traces

| O quê | Por quê |
|---|---|
| `/health*` e `/actuator/*` | Chamados a cada poucos segundos (Docker, Prometheus, front); encheriam o Tempo |
| Polling do outbox e consultas sem span ativo | O publicador consulta o banco a cada segundo: seriam dezenas de milhares de traces por dia. Equivale ao `DropOrphanDatabaseSpansProcessor` do .NET |
| Consultas da inicialização (Flyway, Hibernate) | Mesmo critério: sem span ativo |

Regra em `ObservabilityAutoConfiguration` (módulo `observability`). O critério é haver um **span ativo**, e
não uma observação pai: na primeira versão, que olhava a observação pai, consultas do polling herdavam
uma observação descartada (que não gera span) e vazavam como traces próprios. A validação com um Collector
real mostrou o vazamento (73 consultas sem pai num minuto); com o critério do span ativo, nenhuma.

**Falhas de entrega não lotam o trace.** Com o broker fora, as tentativas se espaçam (1 s, 2 s, 4 s...
até 30 s): cada tentativa é um span de erro no trace do pedido parado, e uma queda longa geraria
centenas deles.

## CorrelationId

O `X-Correlation-Id` continua existindo (é o identificador que o cliente vê) e é ligado ao trace como o
atributo `correlation.id` do span da requisição, no gateway e no Order, e do `notification.process`. Uma
busca por ele no Tempo encontra o trace.

## Configuração

| Propriedade | Valor | Onde |
|---|---|---|
| `management.tracing.sampling.probability` | `1.0` (todos os traces) | Padrão do módulo `observability` |
| `management.tracing.propagation.type` | `w3c` | Padrão do módulo |
| `management.otlp.tracing.endpoint` | `http://otel-collector:4318/v1/traces` | Variável de ambiente no Compose; sem ela, nada é exportado |
