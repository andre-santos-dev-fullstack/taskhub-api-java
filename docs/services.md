# Serviços

Quatro serviços independentes, cada um com o próprio módulo Maven, Dockerfile e imagem. Nenhum depende
do código de outro; os módulos compartilhados (`contracts` e `observability`) não têm regra de negócio.

| Serviço | Porta (host) | Depende de | Dados | Pronto quando |
|---|---|---|---|---|
| [API Gateway](#api-gateway) | 5000 | Catalog, Order | — | Sempre (sem dependências próprias) |
| [Catalog Service](#catalog-service) | 5001 | PostgreSQL | `microcommerce_catalog` | O banco responde |
| [Order Service](#order-service) | 5002 | PostgreSQL, Catalog, RabbitMQ | `microcommerce_order` | O banco responde (o RabbitMQ fica de fora, por causa do outbox) |
| [Notification Service](#notification-service) | 5003 | RabbitMQ | Em memória | O broker responde |

Organização de cada serviço: pacotes `domain` (entidades e regras), `application` (casos de uso, DTOs,
portas), `infrastructure` (JPA, HTTP, RabbitMQ) e `presentation` (controllers, erros, health checks),
com as dependências apontando para o domínio.

## API Gateway

Ponto único de entrada (Spring Cloud Gateway sobre WebFlux). Não tem regra de negócio.

| Responsabilidade | Como |
|---|---|
| Rotas | `/api/products/**` → Catalog, `/api/orders/**` → Order, sem reescrita (configuração em `application.yml`) |
| URLs públicas | `PreserveHostHeader`: o serviço monta o `Location` com o endereço do gateway |
| Correlação | `CorrelationIdFilter`: repassa ou gera `X-Correlation-Id`, devolve na resposta sem duplicar; vira atributo do span |
| CORS | Centralizado, para as origens do front |
| Falhas | `UpstreamUnavailableFilter`: serviço fora do ar vira 502; resposta que não chega em 30 s, 504 |
| Health | `/health*` em texto e `/actuator/health/*`, sem encaminhar |

## Catalog Service

Catálogo de produtos e estoque.

| Peça | Classe |
|---|---|
| Entidade | `Product`: nome (até 200), descrição (até 1000), preço > 0, estoque ≥ 0, disponibilidade |
| Caso de uso | `ProductService`: cadastro, listagem paginada por nome, consulta, atualização, exclusão, disponibilidade, estoque |
| Persistência | `JpaProductRepository` (JPA com `EntityManager`); Flyway (`V1`, `V2`) |
| API | `ProductController` (`/api/products`), `ApiExceptionHandler` (ProblemDetails no formato do ASP.NET) |
| Métrica | `CatalogMetrics`: produtos cadastrados |

## Order Service

Pedidos: valida no Catalog, grava e publica `OrderCreated`.

| Peça | Classe |
|---|---|
| Entidades | `Order` e `OrderItem`: e-mail válido, ao menos um item, sem produto repetido, total, cancelamento único; status `Created`/`Cancelled` |
| Caso de uso | `OrderService`: cria (validação no Catalog fora da transação; pedido e evento na mesma transação), lista, consulta, cancela |
| Catalog | `CatalogHttpClient`: `RestClient` com timeout, retry e circuit breaker (Resilience4j); 404 vira "não encontrado", o resto vira 503 |
| Outbox | `JpaEventOutbox` grava o evento (com o `traceparent`); `OutboxRelay` publica com confirmação e apaga |
| Saúde | `OutboxBacklogHealthIndicator`: eventos parados há mais de 30 s deixam o `/health` Degraded |
| API | `OrderController` (`/api/orders`), `CorrelationIdFilter`, `ApiExceptionHandler` (400, 422, 503) |
| Persistência | `JpaOrderRepository`; Flyway (`V1` a `V5`, incluindo as tabelas e o histórico do .NET) |
| Métricas | `OrderMetrics`: pedidos criados, cancelados, recusados por motivo, valor; eventos publicados, falhas, outbox |

## Notification Service

Consome `OrderCreated` e simula o e-mail de confirmação. Sem banco nesta versão.

| Peça | Classe |
|---|---|
| Consumo | `OrderCreatedListener` (`@RabbitListener`): MDC com correlação, evento e pedido; número da tentativa |
| Processamento | `OrderCreatedProcessor`: idempotência pelo `eventId`, e-mail (mesmo texto da versão .NET), registro |
| Idempotência | `InMemoryNotificationStore`: reserva, conclusão e liberação após falha |
| E-mail | `SimulatedEmailSender`: registra o envio no log, com o endereço mascarado |
| Topologia | `MessagingTopology`: fila, DLX, DLQ e bindings; conversão JSON pelo tipo do parâmetro |
| Saúde | `BrokerHealthIndicator`: broker fora deixa o serviço Degraded e fora da readiness |
| API | `NotificationController` (`GET /api/notifications`, fora do gateway) |
| Métricas | `NotificationMetrics`: consumidos, enviados, falhas, duplicados, tempo de processamento |

## Módulos compartilhados

| Módulo | Conteúdo | Usado por |
|---|---|---|
| `contracts` | `OrderCreated` (record, sem dependências) | Order, Notification |
| `observability` | Dependências e padrões de telemetria, logs JSON, filtros de traces e métricas | Os quatro |

Detalhes de cada assunto: [api-endpoints.md](api-endpoints.md), [database.md](database.md),
[messaging.md](messaging.md), [resilience.md](resilience.md), [observability.md](observability.md).
