# Observabilidade

Os três pilares, nos quatro serviços:

| Pilar | Como | Detalhes |
|---|---|---|
| Traces | Micrometer Tracing + OpenTelemetry, W3C Trace Context, exportação OTLP | [tracing.md](tracing.md) |
| Métricas | Micrometer + Prometheus (`/actuator/prometheus`) | [metrics.md](metrics.md) |
| Logs | Logback em JSON no console e por OTLP | [logging.md](logging.md) |

```mermaid
flowchart LR
    subgraph services[Serviços]
        gw[api-gateway]
        cat[catalog-service]
        ord[order-service]
        noti[notification-service]
    end

    otel[OpenTelemetry Collector]
    prom[(Prometheus)]

    services -->|OTLP: traces e logs| otel
    prom -->|coleta /actuator/prometheus| services
```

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

Sem os endpoints OTLP, nada é exportado: os testes e a execução local sem o Collector não tentam enviar.

## Validação

Feita com um Collector real recebendo os dados por OTLP, numa pilha isolada (Etapa 6):

- Um pedido criado pelo gateway gerou **um trace com 18 spans nos 4 serviços**, do `http post` no
  gateway ao `notification.process`, passando pelas chamadas ao Catalog, pelas consultas ao banco, pelo
  outbox e pelo RabbitMQ.
- Os logs desse pedido saíram em JSON e por OTLP, com o mesmo `trace_id` e o `correlation_id`.
- Nenhuma consulta do polling do outbox nem da inicialização virou trace próprio.
- As métricas de negócio refletiram o pedido; a URI do cliente HTTP saiu em template e os health checks
  ficaram fora das métricas HTTP.
