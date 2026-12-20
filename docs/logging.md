# Logs

SLF4J + Logback, com dois destinos para cada log:

| Destino | Formato | Para quê |
|---|---|---|
| Console (`docker compose logs`) | Uma linha JSON por evento | Leitura direta, sem depender da stack de observabilidade |
| OTLP → Collector → Loki | Registro OpenTelemetry, com trace e span | Busca centralizada no Grafana, ligada aos traces |

## Formato JSON

Log real do Notification, ao processar o evento de um pedido (validação da Etapa 6):

```json
{"timestamp":"2026-12-20T05:20:04.326488671Z","level":"INFO","service_name":"notification-service",
 "logger":"com.microcommerce.notification.infrastructure.email.SimulatedEmailSender",
 "thread":"org.springframework.amqp.rabbit.RabbitListenerEndpointContainer#0-1",
 "message":"E-mail simulado enviado para t***@exemplo.com: Pedido 4ab47b71 confirmado",
 "trace_id":"ea3dbd0a0af7d4b2e3380502ccbdce55","span_id":"e0ef47e38023eed2",
 "correlation_id":"44444444-4444-4444-4444-444444444444",
 "event_id":"69a9c958-fdd5-4f2c-909a-f20219e80994","order_id":"4ab47b71-a4d1-43dd-9730-bae772b187e5"}
```

| Campo | Origem | Quando aparece |
|---|---|---|
| `timestamp`, `level`, `service_name`, `logger`, `thread`, `message` | Evento de log e `spring.application.name` | Sempre |
| `trace_id`, `span_id` | MDC preenchido pelo Micrometer Tracing | Dentro de uma requisição, consumo ou entrega do outbox |
| `correlation_id` | MDC: `X-Correlation-Id` (Order) ou o do evento (Notification) | Quando há correlação |
| `event_id`, `order_id` | MDC do consumidor | No processamento de um `OrderCreated` |
| `exception` | Stack trace | Logs de erro |

Campos ausentes não aparecem (nada de `"trace_id": null`). O formato é a classe `JsonLogFormatter`, do
módulo `observability`, ligada pela API de logs estruturados do Spring Boot
(`logging.structured.format.console`).

**O mesmo `trace_id` em todos os serviços.** Na validação, o pedido criado pelo gateway gerou 4 linhas
no Order e 3 no Notification com o mesmo `trace_id` e o mesmo `correlation_id`: uma busca por qualquer
um dos dois encontra todos os logs do pedido.

## Envio por OTLP

O `OpenTelemetryAppender` (instrumentação oficial do OpenTelemetry para o Logback) é ligado ao logger
raiz pela `ObservabilityAutoConfiguration`. Cada log sai com o trace e o span correntes e, como
atributos, `correlationId`, `eventId` e `orderId`. O destino vem de
`MANAGEMENT_OTLP_LOGGING_ENDPOINT`; sem ele, nada é exportado.

## O que não vai para os logs

- **Dados pessoais desnecessários.** O e-mail do cliente sai mascarado (`a***@exemplo.com`) no log do
  envio simulado.
- **Senhas, tokens e connection strings.** Nenhum log do projeto os inclui.
- **Corpos de requisição e parâmetros de consulta.** Os spans JDBC levam o SQL, sem os valores.
