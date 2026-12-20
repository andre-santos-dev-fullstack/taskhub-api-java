# Arquitetura

Implementação em Java 21 + Spring Boot do MicroCommerce, equivalente à versão .NET (MicroCommerce Lite):
mesmo domínio, mesmos contratos de API e de evento, mesmas regras de negócio. O código é Java idiomático,
não uma conversão do C#.

## Visão geral

```mermaid
flowchart LR
    client([Cliente HTTP / front])

    gw[API Gateway<br/>Spring Cloud Gateway]

    subgraph catalog[Catalog Service]
        cat[catalog-service]
        catdb[(microcommerce_catalog)]
    end

    subgraph order[Order Service]
        ord[order-service]
        orddb[(microcommerce_order<br/>+ outbox)]
    end

    subgraph notification[Notification Service]
        noti[notification-service]
    end

    mq{{RabbitMQ}}

    client --> gw
    gw -->|/api/products/**| cat
    gw -->|/api/orders/**| ord
    cat --> catdb
    ord --> orddb
    ord -->|HTTP: produto, preço, estoque| cat
    ord -->|publica OrderCreated| mq
    mq -->|consome OrderCreated| noti
```

| Serviço | Responsabilidade | Dados |
|---|---|---|
| **API Gateway** | Ponto único de entrada. Roteia para Catalog e Order, centraliza CORS e garante um `X-Correlation-Id`. Sem regra de negócio. | — |
| **Catalog Service** | CRUD de produtos, consulta de disponibilidade e atualização de estoque. | `microcommerce_catalog` |
| **Order Service** | Cria, consulta e cancela pedidos. Valida produtos, preços e estoque no Catalog via HTTP e publica `OrderCreated`. | `microcommerce_order` |
| **Notification Service** | Consome `OrderCreated` de forma idempotente, simula o envio de e-mail e registra a notificação. | Sem banco nesta versão |

Cada serviço em detalhe: [services.md](services.md).

## Comunicação síncrona: criação de pedido

```mermaid
sequenceDiagram
    participant C as Cliente
    participant G as API Gateway
    participant O as Order Service
    participant K as Catalog Service
    participant DB as microcommerce_order

    C->>G: POST /api/orders
    G->>O: encaminha (+ X-Correlation-Id, traceparent, Host)
    loop para cada produto do pedido
        O->>K: GET /api/products/{id}
        K-->>O: 200 (nome, preço) ou 404
        O->>K: GET /api/products/{id}/availability?quantity=n
        K-->>O: 200 (isAvailable)
    end
    alt todos os itens válidos
        O->>DB: grava pedido + OrderCreated no outbox (uma transação)
        O-->>C: 201 Created (Location pública)
    else produto inexistente ou estoque insuficiente
        O-->>C: 422 com todos os motivos
    else Catalog fora do ar, lento ou com o circuito aberto
        O-->>C: 503
    end
```

As chamadas ao Catalog têm timeout por tentativa, retry só em falhas transitórias e circuit breaker
([resilience.md](resilience.md)), e acontecem fora da transação do banco.

## Comunicação assíncrona: notificação

```mermaid
sequenceDiagram
    participant DB as microcommerce_order
    participant R as OutboxRelay (Order)
    participant MQ as RabbitMQ
    participant N as Notification Service

    loop a cada 1 s
        R->>DB: eventos pendentes (FOR UPDATE SKIP LOCKED)
        R->>MQ: publica OrderCreated (microcommerce.orders / order.created)
        MQ-->>R: confirmação e roteamento
        R->>DB: apaga o evento
    end
    MQ->>N: notification.order-created
    alt eventId já processado
        N->>N: ignora (idempotência)
    else primeira entrega
        N->>N: simula o e-mail e registra a notificação
    else falha
        N->>N: 3 novas tentativas (500 ms, 1 s, 2 s)
        N-->>MQ: rejeita: a mensagem vai para a DLQ
    end
```

Detalhes da topologia, do contrato e das garantias em [messaging.md](messaging.md); o fluxo de
observabilidade em [observability.md](observability.md).

## Substituto direto do projeto .NET

As duas implementações são intercambiáveis: desligar a .NET e ligar a Java (ou o contrário) mantém os
dados e o mesmo front funciona. Isso fixa, para a versão Java:

| Aspecto | Valor compartilhado |
|---|---|
| Bancos | `microcommerce_catalog` e `microcommerce_order`, mesmo schema (ver [database.md](database.md)) |
| Volumes Docker | `microcommerce-postgres-data` e `microcommerce-rabbitmq-data` |
| Portas no host | Gateway 5000, Catalog 5001, Order 5002, Notification 5003, PostgreSQL 5433, RabbitMQ 5672/15672 |
| Rotas | `/api/products/**` e `/api/orders/**` no gateway; `/api/notifications` direto no Notification |
| JSON | camelCase; datas ISO 8601 em UTC; status do pedido `Created`/`Cancelled` |
| Erros | ProblemDetails (RFC 9457): 400 de validação com `errors` por campo, 422 com a lista de motivos |
| Health checks | `/health`, `/health/ready`, `/health/live` com corpo `Healthy`/`Degraded`/`Unhealthy`, além do `/actuator/health/*` |
| CORS do gateway | Origens `http://localhost:3000` e `http://localhost:5173`; expõe `X-Correlation-Id` e `Location` |

## Organização de cada serviço

Um módulo Maven por serviço, com pacotes por camada e dependências apontando para o domínio:

| Pacote | Conteúdo |
|---|---|
| `domain` | Entidades com invariantes, exceções de domínio, interfaces de repositório |
| `application` | Casos de uso, DTOs (records), portas para serviços externos |
| `infrastructure` | JPA, Flyway, cliente HTTP, RabbitMQ, outbox |
| `presentation` | Controllers REST, tratamento de exceções, health checks em texto |

O módulo `contracts` contém só o record `OrderCreated`, sem dependências; só Order e Notification o
referenciam. O módulo `observability` reúne a telemetria comum aos quatro serviços (dependências,
padrões de configuração, formato JSON dos logs, filtros de traces e métricas), como o
`BuildingBlocks/Observability` da versão .NET; ver [observability.md](observability.md).

## Decisões

| # | Decisão | Por quê |
|---|---|---|
| 1 | Rotas `/api/products` (não `/api/catalog`) | Contrato do .NET e do front. |
| 2 | Exclusão física de produto; sem `active`/`deleted_at` | Schema compartilhado com o .NET. |
| 3 | Pedido sem `customer_name`; estados `Created` e `Cancelled` | Schema e front compartilhados; no .NET não existe fluxo que leve um pedido a `CONFIRMED`. |
| 4 | Transactional Outbox próprio (tabela `outbox_messages` + publicador agendado com *publisher confirms*) | Gravar o pedido e publicar no RabbitMQ são sistemas diferentes (*dual write*). O .NET usa o outbox do MassTransit; o Spring não tem um pronto. |
| 5 | Health pelo Actuator (grupos `liveness` e `readiness`) e também `/health*` em texto | O enunciado pede o Actuator; o front lê o formato do ASP.NET. |
| 6 | Sem Spring Security | Autenticação está fora do escopo no .NET; sem ela, o Security só acrescentaria configuração para liberar tudo. |
| 7 | `GET /api/notifications` no Notification | Existe no .NET e o front usa. |
| 8 | `RestClient` + Resilience4j no Order → Catalog | Cliente síncrono nativo do Spring 6.1, sem dependência extra (o OpenFeign seria uma), testável com `MockRestServiceServer`. Retry só em GET, que é idempotente. |
| 9 | Spring Cloud Gateway sobre WebFlux | Implementação principal do Spring Cloud Gateway. |
| 10 | Métricas coletadas pelo Prometheus em `/actuator/prometheus` | Pedido do enunciado. No .NET as métricas passam pelo Collector via OTLP; os nomes das métricas diferem entre as implementações. |
| 11 | Spring Boot 3.5 e Spring Cloud 2025.0 | O enunciado pede Spring Boot 3.x; mesma linha do outro projeto Java do autor. |

## Mapeamento .NET → Java

| .NET | Java |
|---|---|
| ASP.NET Core Web API | Spring Web (MVC) |
| EF Core + migrations | Spring Data JPA/Hibernate + Flyway |
| DataAnnotations e `ValidationProblemDetails` | Bean Validation e `ProblemDetail` no `@RestControllerAdvice` |
| `IHttpClientFactory` + resiliência (Polly) | `RestClient` + Resilience4j |
| MassTransit + outbox do EF | Spring AMQP + outbox próprio |
| YARP | Spring Cloud Gateway |
| Health checks com tags | Actuator com grupos `liveness` e `readiness` |
| `ActivitySource` / `Meter` | Micrometer Observation / `MeterRegistry` |
| OpenTelemetry SDK + OTLP | Micrometer Tracing + bridge OpenTelemetry + exportador OTLP |
| xUnit, SQLite, MassTransit Test Harness | JUnit 5, Mockito, Testcontainers (PostgreSQL e RabbitMQ reais) |
| Swashbuckle | springdoc-openapi |

## Limitações conhecidas (as mesmas do .NET)

- **Sem reserva de estoque.** O Order consulta a disponibilidade, mas não baixa o estoque: dois pedidos
  simultâneos podem usar a mesma unidade. Resolver exige reserva com compensação (Saga), fora do escopo.
- **Idempotência em memória** no Notification: vale por instância e se perde num restart.
- Fora do escopo: autenticação, Kubernetes, Redis, Saga, Event Sourcing, frontend e pagamentos.
