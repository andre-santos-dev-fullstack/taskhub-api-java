# Observabilidade

Os três pilares, nos quatro serviços, com a stack completa no Docker Compose:

| Pilar | Instrumentação | Armazenamento | Detalhes |
|---|---|---|---|
| Traces | Micrometer Tracing + OpenTelemetry, W3C Trace Context, OTLP | Grafana Tempo | [tracing.md](tracing.md) |
| Métricas | Micrometer + Prometheus (`/actuator/prometheus`) | Prometheus | [metrics.md](metrics.md) |
| Logs | Logback em JSON no console e por OTLP | Grafana Loki | [logging.md](logging.md) |

```mermaid
flowchart LR
    subgraph services[Serviços]
        gw[api-gateway]
        cat[catalog-service]
        ord[order-service]
        noti[notification-service]
    end

    otel[OpenTelemetry Collector]
    tempo[(Tempo)]
    loki[(Loki)]
    prom[(Prometheus)]
    rabbit[RabbitMQ]
    grafana[Grafana]

    services -->|OTLP: traces e logs| otel
    otel -->|traces| tempo
    otel -->|logs| loki
    prom -->|coleta /actuator/prometheus| services
    prom -->|coleta métricas dos spans| otel
    prom -->|coleta rabbitmq_prometheus| rabbit
    grafana --> prom
    grafana --> loki
    grafana --> tempo
```

## Acesso

| Endereço | O que é |
|---|---|
| http://localhost:3000 | **Grafana** (usuário `admin`, senha `microcommerce`, do `.env.example`). Abre na visão geral |
| http://localhost:9090 | Prometheus (consultas e alvos em *Status → Targets*) |
| `localhost:4317` / `4318` | Collector (OTLP gRPC e HTTP), só no localhost: para serviços rodando fora do Docker |

Loki, Tempo e o Collector não ficam expostos no host: o Grafana os consulta pela rede interna.

## Componentes

| Componente | Imagem | Configuração | Papel |
|---|---|---|---|
| OpenTelemetry Collector | `otel/opentelemetry-collector-contrib:0.166.0` | `infrastructure/observability/otel-collector/config.yaml` | Recebe traces e logs por OTLP; encaminha traces ao Tempo e logs ao Loki; calcula métricas dos spans (`spanmetrics`) e o grafo de serviços (`servicegraph`) |
| Prometheus | `prom/prometheus:v3.16.0` | `infrastructure/observability/prometheus/prometheus.yml` | Coleta os quatro serviços, o RabbitMQ, as métricas dos spans e a própria stack; exemplars ligados |
| Loki | `grafana/loki:3.7.11` | `infrastructure/observability/loki/config.yaml` | Recebe logs por OTLP nativo; `service_name` vira label, `trace_id` e atributos viram structured metadata |
| Tempo | `grafana/tempo:3.1.1` | `infrastructure/observability/tempo/config.yaml` | Armazena os traces (modo monolítico, armazenamento local) |
| Grafana | `grafana/grafana:13.3.2` | `infrastructure/observability/grafana/` | Datasources, correlações e dashboards provisionados |

Mesmas imagens e versões da stack da versão .NET. Retenção de dois dias para logs e traces e de sete
para métricas, nos volumes `microcommerce-java-*-data`.

**Métricas dos spans no Collector.** O mapa de dependências e as durações por operação vêm dos conectores
`spanmetrics` e `servicegraph` do Collector (`traces_span_metrics_*`, `traces_service_graph_*`), e não do
gerador de métricas do Tempo: funcionam igual com qualquer backend de traces e ficam visíveis no próprio
Prometheus. O grafo inclui os bancos como nós (`microcommerce_catalog`, `microcommerce_order`).

## Correlação entre logs, métricas e traces

| De | Para | Como |
|---|---|---|
| Log no Loki | Trace no Tempo | Link "Ver trace" no `trace_id` do log (derived field sobre a structured metadata) |
| Trace ou span no Tempo | Logs no Loki | "Logs for this trace/span": todos os logs do trace, de qualquer serviço (`trace_id="..."`) |
| Span no Tempo | Métricas no Prometheus | Taxa de chamadas e latência p95 da operação; mapa de serviços |
| Gráfico de latência no Prometheus | Trace no Tempo | Exemplars: os pontos dos gráficos de p95/p99 levam o `trace_id` da requisição |

Configuração em `infrastructure/observability/grafana/provisioning/datasources/datasources.yaml`, com UIDs
fixos (`prometheus`, `loki`, `tempo`).

## Dashboards

Pasta **MicroCommerce** no Grafana, provisionados de `infrastructure/observability/grafana/dashboards/`:

| Dashboard | Conteúdo |
|---|---|
| **MicroCommerce Overview** (página inicial) | Estado dos quatro serviços e do RabbitMQ; requisições por minuto; latência média, p95 e p99 (com exemplars); taxa de erros 4xx e 5xx; CPU e memória; pedidos criados, cancelados e recusados por motivo; valor dos pedidos; eventos no outbox |
| **MicroCommerce Services Performance** | Por serviço (filtro): requisições por rota e status, latência p50/p95/p99 e por rota, erros, rotas do gateway, chamadas do Order ao Catalog, CPU, heap, GC, threads da JVM e do Tomcat, pool de conexões e consultas ao banco |
| **MicroCommerce RabbitMQ** | Broker no ar, consumidores, conexões, canais, mensagens na DLQ; mensagens disponíveis e não confirmadas por fila; consumidores por fila; taxas de publicação, consumo e falhas; do lado das aplicações, eventos publicados, outbox, notificações e tempos de processamento |
| **MicroCommerce Distributed Tracing** | Mapa de serviços; requisições entre serviços; duração p95 por operação e das operações de negócio; operações mais lentas; erros por operação; traces recentes, com erro e lentos (TraceQL); logs de aviso e erro com link para o trace |

O filtro de fila do dashboard do RabbitMQ mostra só as filas desta implementação
(`notification.order-created*`): o broker é compartilhado com a versão .NET, cujas filas também existem.

Os arquivos JSON são a fonte dos dashboards: alterações feitas pela interface não são salvas
(`allowUiUpdates: false`).

## Módulo `observability`

Equivalente ao `BuildingBlocks/Observability` da versão .NET: o que é igual nos quatro serviços fica num
módulo só, e cada serviço depende dele.

| Peça | Papel |
|---|---|
| Dependências | Micrometer Tracing (bridge OpenTelemetry), exportador OTLP, registro Prometheus, appender de logs do OpenTelemetry |
| `microcommerce-observability.properties` | Padrões: amostragem, propagação W3C, endpoint Prometheus, histogramas, logs JSON, observação do RabbitMQ. Prioridade mínima: cada serviço pode sobrescrever |
| `JsonLogFormatter` | Formato JSON dos logs (`trace_id`, `span_id`, `correlation_id`...) |
| `ObservabilityAutoConfiguration` | O que não vira trace nem métrica (health checks, polling do outbox, consultas sem span ativo) e a ligação do Logback com o OpenTelemetry |

A instrumentação em si é a do Spring Boot (Micrometer Observation): HTTP de entrada e saída, RabbitMQ,
JDBC (datasource-micrometer) e o Spring Cloud Gateway. O código do projeto só acrescenta o que ela não
enxerga: os spans de negócio, o contexto de trace através do outbox e as métricas de negócio.

## Exportação

| Sinal | Para onde | Configuração |
|---|---|---|
| Traces | Collector (OTLP/HTTP) | `MANAGEMENT_OTLP_TRACING_ENDPOINT` |
| Logs | Collector (OTLP/HTTP) | `MANAGEMENT_OTLP_LOGGING_ENDPOINT` |
| Métricas | Prometheus coleta de cada serviço | `/actuator/prometheus` |

No Compose, os endpoints OTLP apontam para o Collector. Sem eles, nada é exportado: os testes e a
execução local sem o Collector não tentam enviar.

## Validação

- **Instrumentação**, com um Collector real numa pilha isolada: um pedido criado pelo gateway gerou um
  trace com 18 spans nos 4 serviços; os logs dele saíram com o mesmo `trace_id`; nenhuma consulta de
  polling ou de inicialização virou trace próprio.
- **Stack**, no Compose: os 11 alvos do Prometheus no ar; métricas dos spans e grafo de serviços
  (`user → api-gateway → order-service → catalog-service`, mais os bancos); exemplars com `trace_id`;
  logs dos 4 serviços no Loki com `trace_id` e `correlationId`; busca de traces no Tempo pelo
  `correlation.id`; datasources saudáveis e os 4 dashboards com dados.
- **Cenários de falha**: `scripts/resilience-scenarios.sh` confere, no ambiente completo, o trace de um
  pedido no Tempo (4 serviços), os logs dele no Loki e as métricas de cada falha
  ([resilience.md](resilience.md#validação-no-ambiente-completo)).

## Solução de problemas

**Dashboards sem dados nos últimos minutos (ou "No data" logo depois de subir).** O relógio da máquina
onde roda o navegador e o dos containers estão diferentes. O Prometheus grava as amostras no horário
dos containers, e o Grafana consulta até o "agora" do navegador: a diferença some do gráfico. Compare
os dois com uma referência externa (por exemplo, o header `Date` de `curl -sI https://www.google.com`)
e acerte o que estiver errado:

- **Windows atrasado** (o caso encontrado neste projeto: `w32tm /query /status` mostrava
  `Free-running System Clock`, sem sincronização): *Configurações → Hora e idioma → Data e hora →
  Sincronizar agora*, ou `w32tm /resync` como administrador.
- **WSL desajustado**: `sudo hwclock -s` dentro dele, ou `wsl --shutdown` (derruba todos os containers).

Enquanto isso, estender o fim do intervalo do Grafana para o futuro (`now+10m`) mostra os dados.

**Um serviço não aparece no Tempo ou no Loki.** Confira se `MANAGEMENT_OTLP_TRACING_ENDPOINT` e
`MANAGEMENT_OTLP_LOGGING_ENDPOINT` estão definidos para ele e se o Collector está no ar (alvo
`otel-collector` em *Status → Targets* do Prometheus).
