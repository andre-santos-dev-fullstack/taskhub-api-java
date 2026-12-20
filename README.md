# MicroCommerce Java

Laboratório de **arquitetura de microsserviços com Java 21 e Spring Boot**: três serviços independentes
atrás de um API Gateway, comunicação síncrona (HTTP) e assíncrona (RabbitMQ), cada serviço dono dos
seus dados, e observabilidade com OpenTelemetry, Prometheus, Grafana, Loki e Tempo.

É a versão Java do MicroCommerce .NET, com o mesmo domínio, os mesmos contratos e as mesmas regras de
negócio. As duas implementações são **intercambiáveis**: usam o mesmo banco e atendem o mesmo front.
Desligar uma e ligar a outra mantém os dados.

> Projeto educacional, feito para estudar e demonstrar conceitos em entrevistas técnicas.

## Objetivo

Mostrar, num escopo pequeno e executável localmente:

- Decomposição em serviços com responsabilidades e bancos próprios (*database per service*).
- Comunicação síncrona (HTTP com timeout, retry e circuit breaker) e assíncrona (eventos no RabbitMQ).
- Publicação confiável de eventos com **Transactional Outbox** e consumo **idempotente**, com retry e DLQ.
- API Gateway como ponto único de entrada, sem regra de negócio.
- **Observabilidade completa**: um pedido é um único trace distribuído, do gateway ao e-mail, ligado aos
  logs e às métricas no Grafana.
- Testes automatizados (unitários e de integração com Testcontainers) e cenários de falha conferidos no
  ambiente completo.

Esta implementação substitui a versão .NET sem migração: o mesmo banco, os mesmos contratos de API e o
mesmo front, nos dois sentidos.

## Arquitetura

```mermaid
flowchart LR
    client([Cliente HTTP / front])
    gw[API Gateway]
    cat[Catalog Service]
    ord[Order Service]
    noti[Notification Service]
    catdb[(microcommerce_catalog)]
    orddb[(microcommerce_order)]
    mq{{RabbitMQ}}

    client --> gw
    gw -->|/api/products/**| cat
    gw -->|/api/orders/**| ord
    cat --> catdb
    ord --> orddb
    ord -->|HTTP| cat
    ord -->|OrderCreated| mq
    mq --> noti
```

Detalhes e decisões em [docs/architecture.md](docs/architecture.md); banco e compatibilidade com o
.NET em [docs/database.md](docs/database.md).

## Tecnologias

| Área | Tecnologia |
|---|---|
| Plataforma | Java 21, Spring Boot 3.5, Spring Cloud 2025.0 |
| Persistência | Spring Data JPA (Hibernate), PostgreSQL 17, Flyway |
| Mensageria | RabbitMQ 4.1, Spring AMQP |
| HTTP entre serviços | `RestClient` + Resilience4j (retry e circuit breaker) |
| Gateway | Spring Cloud Gateway |
| Instrumentação | Micrometer, Micrometer Tracing + OpenTelemetry (OTLP), Logback JSON |
| Observabilidade | OpenTelemetry Collector, Prometheus, Grafana Loki, Grafana Tempo, Grafana |
| Build | Maven (multi-módulo) |
| Testes | JUnit 5, Mockito, Testcontainers |
| Infraestrutura | Docker, Docker Compose |

## Como executar

Pré-requisito: Docker com Docker Compose v2. Se o MicroCommerce .NET estiver no ar, desligue-o antes
(`docker compose down` na pasta dele): os dois usam as mesmas portas.

```bash
docker compose up -d --build
```

| Endereço | O que é |
|---|---|
| http://localhost:5000 | API Gateway: ponto de entrada |
| http://localhost:5001/swagger | Swagger do Catalog Service |
| http://localhost:5002/swagger | Swagger do Order Service |
| http://localhost:5003/api/notifications | Notificações processadas (demonstração) |
| http://localhost:3000 | **Grafana** (usuário `admin`, senha `microcommerce`) |
| http://localhost:9090 | Prometheus |
| http://localhost:15672 | Painel do RabbitMQ (usuário e senha `microcommerce`) |
| `localhost:5433` | PostgreSQL (usuário e senha `microcommerce`) |

Cada serviço expõe `/actuator/health/liveness` e `/actuator/health/readiness`, e também `/health`,
`/health/ready` e `/health/live` em texto puro, no formato que o front lê. O gateway roteia
`/api/products/**` e `/api/orders/**`, preserva o Host, garante o `X-Correlation-Id` e centraliza o
CORS. Rotas e contratos em [docs/api-endpoints.md](docs/api-endpoints.md); outbox, filas, retry e DLQ em
[docs/messaging.md](docs/messaging.md); comportamento em cada cenário de falha em
[docs/resilience.md](docs/resilience.md); containers, portas, volumes e redes em
[docs/docker.md](docs/docker.md).

```bash
docker compose ps          # estado e saúde dos containers
docker compose down        # remove os containers e mantém os dados (volumes)
```

Sem `.env`, valem os padrões do [`docker-compose.yml`](docker-compose.yml), que são os mesmos do
projeto .NET. Para mudar portas ou credenciais, copie [`.env.example`](.env.example) para `.env`.

## Observabilidade

O Grafana abre no dashboard **MicroCommerce Overview**; os outros três estão na pasta MicroCommerce:
**Services Performance**, **RabbitMQ** e **Distributed Tracing**.

**Ver o trace de um pedido:**

1. Crie um pedido pelo gateway (ou pelo front):

   ```bash
   curl -X POST http://localhost:5000/api/orders -H "Content-Type: application/json" \
     -d '{"customerEmail":"ana@exemplo.com","items":[{"productId":"<id-do-produto>","quantity":1}]}'
   ```

2. No Grafana, abra o dashboard **MicroCommerce Distributed Tracing** e clique no trace em
   **Traces recentes de pedidos**, ou use *Explore → Tempo* e busque por `correlation.id`.
3. O trace mostra o caminho inteiro: gateway, Order, chamadas ao Catalog, consultas ao banco, outbox,
   publicação no RabbitMQ e o processamento no Notification.
4. Em qualquer span, **Logs for this span** abre os logs do mesmo trace no Loki; num log, o `trace_id`
   leva de volta ao trace. Nos gráficos de latência, os pontos (exemplars) também abrem o trace.

Os logs também saem em JSON no console (`docker compose logs`), com `trace_id`, `span_id` e
`correlation_id`. Detalhes em [docs/observability.md](docs/observability.md),
[docs/tracing.md](docs/tracing.md), [docs/metrics.md](docs/metrics.md) e
[docs/logging.md](docs/logging.md).

## Build e testes

Com JDK 21 instalado:

```bash
./mvnw verify
```

Sem JDK, só com Docker: o script roda o mesmo build num container Maven.

```bash
scripts/mvn.sh verify
```

São 152 testes: unitários (JUnit 5, Mockito) e de integração com Testcontainers (PostgreSQL e RabbitMQ
reais), que precisam de Docker. O que cada um cobre, incluindo a prova de compatibilidade de banco com
o .NET, está em [docs/testing.md](docs/testing.md).

**Cenários de falha no ambiente completo.** Com o Compose no ar, o script abaixo para, congela e
religa containers (Catalog, RabbitMQ, Notification) e confere o comportamento nas respostas, métricas,
traces e logs: timeout, Catalog fora com circuit breaker, broker fora com outbox, DLQ, idempotência.
Ele cria dados de teste: rode num ambiente de teste.

```bash
scripts/resilience-scenarios.sh
```

## Limitações conhecidas

Escolhas deliberadas para manter o escopo pequeno, as mesmas da versão .NET:

- **Sem reserva de estoque.** O Order consulta a disponibilidade, mas não baixa o estoque: dois pedidos
  simultâneos podem usar a mesma unidade. Resolver exige reserva com compensação (Saga).
- **Idempotência em memória** no Notification: vale por instância e se perde num restart. Com réplicas,
  precisaria de um armazenamento compartilhado.
- Fora do escopo por definição: autenticação, Kubernetes, Redis, Saga, Event Sourcing, frontend e
  pagamentos reais.

## Documentação

| Documento | Conteúdo |
|---|---|
| [docs/demo.md](docs/demo.md) | **Roteiro de demonstração**: pedido de ponta a ponta, recusa, broker e Catalog fora do ar, DLQ, troca com a versão .NET |
| [docs/architecture.md](docs/architecture.md) | Visão geral, comunicação síncrona e assíncrona, compatibilidade com o .NET, decisões |
| [docs/services.md](docs/services.md) | Cada serviço: responsabilidades, dependências, classes principais |
| [docs/api-endpoints.md](docs/api-endpoints.md) | Rotas, contratos, erros e health checks |
| [docs/database.md](docs/database.md) | Schema, migrations e a convivência do Flyway com o EF Core |
| [docs/messaging.md](docs/messaging.md) | Topologia, contrato `OrderCreated`, outbox, idempotência, retry e DLQ |
| [docs/resilience.md](docs/resilience.md) | Comportamento em cada cenário de falha e a validação no ambiente completo |
| [docs/observability.md](docs/observability.md) | Stack, correlação entre os pilares, dashboards |
| [docs/tracing.md](docs/tracing.md) · [docs/metrics.md](docs/metrics.md) · [docs/logging.md](docs/logging.md) | Cada pilar em detalhe |
| [docs/testing.md](docs/testing.md) | Como executar e o que cada teste cobre |
| [docs/docker.md](docs/docker.md) | Containers, portas, redes, volumes e imagens |

## Estrutura

```text
microservices-microcommerce-java/
├── contracts/                     # contratos de eventos (OrderCreated)
├── observability/                 # telemetria comum: traces, métricas, logs JSON
├── catalog-service/               # domain · application · infrastructure · presentation
├── order-service/
├── notification-service/
├── api-gateway/
├── infrastructure/
│   ├── postgres/                  # init-databases.sh: cria o banco do Order
│   └── observability/
│       ├── otel-collector/        # recepção OTLP, métricas dos spans, envio a Tempo e Loki
│       ├── prometheus/            # alvos de coleta
│       ├── loki/
│       ├── tempo/
│       └── grafana/               # datasources, correlações e os 4 dashboards
├── docs/
├── scripts/                       # mvn.sh (build num container Maven), resilience-scenarios.sh
├── .github/workflows/ci.yml       # build, testes e imagens a cada push
├── docker-compose.yml
├── .env.example
└── pom.xml                        # parent: versões e plugins
```
