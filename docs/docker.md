# Docker e Docker Compose

Um comando sobe o ambiente completo: os quatro serviços, PostgreSQL, RabbitMQ e a stack de
observabilidade.

```bash
docker compose up -d --build            # sobe tudo
docker compose up -d --build --wait     # e só libera o terminal quando tudo estiver saudável
docker compose ps                       # estado e saúde dos containers
docker compose logs -f order-service    # logs JSON de um serviço
docker compose down                     # remove os containers e mantém os dados
docker compose down -v                  # remove também os volumes (cuidado: ver "Volumes")
```

## Containers e portas

| Serviço | Container | Porta no host | Porta interna | Exposto por quê |
|---|---|---|---|---|
| api-gateway | `microcommerce-java-gateway` | 5000 | 8080 | Ponto de entrada do front |
| catalog-service | `microcommerce-java-catalog` | 5001 | 8080 | Swagger; o front consulta o health check direto |
| order-service | `microcommerce-java-order` | 5002 | 8080 | Swagger; o front consulta o health check direto |
| notification-service | `microcommerce-java-notification` | 5003 | 8080 | O front consulta `/api/notifications` e o health check direto |
| postgres | `microcommerce-java-postgres` | 5433 | 5432 | Depuração local (5433 para não conflitar com um PostgreSQL instalado) |
| rabbitmq | `microcommerce-java-rabbitmq` | 5672, 15672 | 5672, 15672, 15692 | AMQP para rodar serviços fora do Docker; painel de administração. 15692 (métricas) só na rede interna |
| otel-collector | `microcommerce-java-otel-collector` | 127.0.0.1:4317, 4318 | 4317, 4318, 8888, 8889 | Só no localhost, para serviços rodando fora do Docker |
| prometheus | `microcommerce-java-prometheus` | 9090 | 9090 | Consultas e alvos |
| grafana | `microcommerce-java-grafana` | 3000 | 3000 | Dashboards |
| loki | `microcommerce-java-loki` | — | 3100 | Consultado só pelo Grafana |
| tempo | `microcommerce-java-tempo` | — | 3200, 4317 | Consultado só pelo Grafana |

As portas no host são as mesmas da versão .NET; todas podem ser mudadas no `.env` (veja
[`.env.example`](../.env.example)). Num ambiente real, só o gateway seria publicado.

## Ordem de inicialização

Cada container só sobe quando as dependências estão prontas:

```mermaid
flowchart LR
    pg[(postgres)] --> cat[catalog-service]
    pg --> ord[order-service]
    mq{{rabbitmq}} --> ord
    mq --> noti[notification-service]
    cat --> ord
    cat --> gw[api-gateway]
    ord --> gw
    otel[otel-collector] -.-> cat & ord & noti & gw
    loki[(loki)] -.-> otel
    tempo[(tempo)] -.-> otel
```

Linhas cheias: espera o health check (`service_healthy`). Pontilhadas: só espera o container iniciar.

| Container | Health check | Pronto quando |
|---|---|---|
| Serviços Java | `/actuator/health/readiness` | As dependências essenciais respondem (Catalog e Order: PostgreSQL; Notification: RabbitMQ; Gateway: nenhuma) |
| postgres | `psql` no banco do Order | O script de init terminou |
| rabbitmq | `rabbitmq-diagnostics check_port_connectivity` | O broker aceita conexões |
| prometheus, grafana | Endpoint de prontidão de cada um | — |
| otel-collector, loki, tempo | — (imagens sem shell nem curl) | O Prometheus coleta o `/metrics` de cada um: a métrica `up` mostra se estão no ar |

## Redes

| Rede | Quem está nela |
|---|---|
| `microcommerce-java-backend` | Serviços, PostgreSQL, RabbitMQ |
| `microcommerce-java-observability` | Serviços, RabbitMQ (métricas), Collector, Prometheus, Loki, Tempo, Grafana |

O PostgreSQL fica fora da rede de observabilidade; o Grafana e o Prometheus não alcançam o banco.

## Volumes

| Volume | Conteúdo | Compartilhado com a versão .NET |
|---|---|---|
| `microcommerce-postgres-data` | Bancos `microcommerce_catalog` e `microcommerce_order` | **Sim** |
| `microcommerce-rabbitmq-data` | Filas e mensagens duráveis | **Sim** |
| `microcommerce-java-prometheus-data` | Métricas (7 dias) | Não |
| `microcommerce-java-loki-data` | Logs (2 dias) | Não |
| `microcommerce-java-tempo-data` | Traces (2 dias) | Não |
| `microcommerce-java-grafana-data` | Estado do Grafana (usuários, preferências) | Não |

**`docker compose down -v` apaga também os dados da versão .NET**, porque os volumes do PostgreSQL e do
RabbitMQ são os mesmos. Use `docker compose down` (sem `-v`) no dia a dia.

Os volumes de observabilidade são próprios: os nomes das métricas e os dashboards diferem dos do .NET.

## Imagens dos serviços

Um Dockerfile por serviço (`<serviço>/Dockerfile`), em dois estágios, com a raiz do repositório como
contexto de build (o módulo herda do pom pai e usa `contracts` e `observability`):

1. **build:** JDK 21; resolve as dependências numa camada própria (só refeita quando um `pom.xml` muda),
   compila com o Maven Wrapper e extrai o jar em camadas.
2. **runtime:** só a JRE 21 (Alpine), usuário sem privilégios, camadas da que menos muda para a que mais
   muda, e `-XX:MaxRAMPercentage=75` para a JVM respeitar o limite de memória do container.

Os testes não rodam no build da imagem (os de integração precisam de Docker); rodam antes, com
`scripts/mvn.sh verify`.

## Configuração por ambiente

Os serviços leem tudo de variáveis de ambiente, com padrões de desenvolvimento local nos
`application.yml`. As imagens são as mesmas em qualquer ambiente.

| Variável | Serviços | Uso |
|---|---|---|
| `SPRING_DATASOURCE_URL`, `_USERNAME`, `_PASSWORD` | Catalog, Order | Banco de cada serviço |
| `SPRING_RABBITMQ_HOST`, `_USERNAME`, `_PASSWORD` | Order, Notification | Broker |
| `CATALOG_BASE_URL` | Order | Endereço do Catalog |
| `CATALOG_SERVICE_URL`, `ORDER_SERVICE_URL` | Gateway | Destinos das rotas |
| `CORS_ALLOWED_ORIGINS` | Gateway | Origens liberadas (padrão: `localhost:3000` e `5173`) |
| `MANAGEMENT_OTLP_TRACING_ENDPOINT`, `MANAGEMENT_OTLP_LOGGING_ENDPOINT` | Todos | Envio de traces e logs ao Collector |
| `SERVER_PORT` | Todos | 8080 no container |
