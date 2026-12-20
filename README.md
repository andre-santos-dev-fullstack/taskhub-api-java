# MicroCommerce Java

Laboratório de **arquitetura de microsserviços com Java 21 e Spring Boot**: três serviços independentes
atrás de um API Gateway, comunicação síncrona (HTTP) e assíncrona (RabbitMQ), cada serviço dono dos
seus dados, e observabilidade com OpenTelemetry, Prometheus, Grafana, Loki e Tempo.

É a versão Java do MicroCommerce .NET, com o mesmo domínio, os mesmos contratos e as mesmas regras de
negócio. As duas implementações são **intercambiáveis**: usam o mesmo banco e atendem o mesmo front.
Desligar uma e ligar a outra mantém os dados.

> Projeto educacional, feito para estudar e demonstrar conceitos em entrevistas técnicas.

## Andamento

| Etapa | Conteúdo | Estado |
|---|---|---|
| 1 | Estrutura Maven, quatro serviços, Docker Compose com PostgreSQL e RabbitMQ | Concluída |
| 2 | Catalog Service | Concluída |
| 3 | Order Service | Concluída |
| 4 | RabbitMQ e Notification Service | Concluída |
| 5 | API Gateway | Concluída |
| 6 | Instrumentação: traces, métricas e logs | Concluída |
| 7 | Stack de observabilidade (Collector, Prometheus, Loki, Tempo, Grafana) | Próxima |
| 8–9 | Resiliência, testes finais e documentação | — |

Os quatro serviços estão completos e equivalentes aos da versão .NET: o front do MicroCommerce funciona
com esta implementação, nos mesmos bancos, sem nenhuma alteração. O pedido gera o evento `OrderCreated`,
que chega ao Notification pelo RabbitMQ. Os serviços já produzem traces, métricas e logs (um pedido é
um único trace, do gateway ao e-mail); a stack que os armazena e exibe chega na Etapa 7.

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
| Observabilidade | Micrometer, Micrometer Tracing + OpenTelemetry (OTLP), Prometheus, Logback JSON |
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
| http://localhost:15672 | Painel do RabbitMQ (usuário e senha `microcommerce`) |
| `localhost:5433` | PostgreSQL (usuário e senha `microcommerce`) |

Cada serviço expõe `/actuator/health/liveness` e `/actuator/health/readiness`, e também `/health`,
`/health/ready` e `/health/live` em texto puro, no formato que o front lê. O gateway roteia
`/api/products/**` e `/api/orders/**`, preserva o Host, garante o `X-Correlation-Id` e centraliza o CORS. Rotas e contratos em [docs/api-endpoints.md](docs/api-endpoints.md); outbox, filas, retry e
DLQ em [docs/messaging.md](docs/messaging.md); comportamento em cada cenário de falha em
[docs/resilience.md](docs/resilience.md). Cada serviço expõe métricas em `/actuator/prometheus` e escreve
logs JSON com `trace_id`, `span_id` e `correlation_id` (`docker compose logs`); detalhes em
[docs/observability.md](docs/observability.md).

```bash
docker compose ps          # estado e saúde dos containers
docker compose down        # remove os containers e mantém os dados (volumes)
```

Sem `.env`, valem os padrões do [`docker-compose.yml`](docker-compose.yml), que são os mesmos do
projeto .NET. Para mudar portas ou credenciais, copie [`.env.example`](.env.example) para `.env`.

## Build e testes

Com JDK 21 instalado:

```bash
./mvnw verify
```

Sem JDK, só com Docker: o script roda o mesmo build num container Maven.

```bash
scripts/mvn.sh verify
```

Os testes de integração usam Testcontainers (PostgreSQL real) e precisam de Docker. O que cada um
cobre, incluindo a prova de compatibilidade de banco com o .NET, está em [docs/testing.md](docs/testing.md).

## Estrutura

```text
microservices-microcommerce-java/
├── contracts/               # contratos de eventos (OrderCreated)
├── observability/           # telemetria comum: traces, métricas, logs JSON
├── catalog-service/         # domain · application · infrastructure · presentation
├── order-service/
├── notification-service/
├── api-gateway/
├── infrastructure/postgres/ # init-databases.sh: cria o banco do Order
├── docs/
├── scripts/                 # mvn.sh: build num container Maven
├── docker-compose.yml
├── .env.example
└── pom.xml                  # parent: versões e plugins
```
