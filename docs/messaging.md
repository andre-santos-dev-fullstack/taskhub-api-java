# Mensageria

O Order publica `OrderCreated` quando um pedido é registrado; o Notification consome e simula o e-mail
de confirmação ao cliente. RabbitMQ 4.1 com Spring AMQP.

## Fluxo

```mermaid
sequenceDiagram
    participant C as Cliente
    participant O as Order Service
    participant DB as microcommerce_order
    participant R as OutboxRelay (Order)
    participant MQ as RabbitMQ
    participant N as Notification Service

    C->>O: POST /api/orders
    O->>DB: grava pedido + OrderCreated em outbox_messages (uma transação)
    O-->>C: 201 Created
    loop a cada 1 s
        R->>DB: lê eventos pendentes (FOR UPDATE SKIP LOCKED)
        R->>MQ: publica em microcommerce.orders / order.created
        MQ-->>R: confirmação (publisher confirm) e roteamento (mandatory)
        R->>DB: apaga o evento
    end
    MQ->>N: notification.order-created
    N->>N: eventId já processado? ignora
    N->>N: simula o e-mail e registra a notificação
```

## Topologia

```mermaid
flowchart LR
    order[Order Service] -->|order.created| ex{{microcommerce.orders<br/>topic}}
    ex -->|order.created| q[notification.order-created]
    q --> noti[Notification Service]
    q -.->|rejeitada depois de 4 tentativas| dlx{{microcommerce.orders.dlx<br/>direct}}
    dlx -->|notification.order-created| dlq[notification.order-created.dlq]
```

| Elemento | Tipo | Declarado por | Observação |
|---|---|---|---|
| `microcommerce.orders` | exchange topic, durável | Order e Notification | Do Order; o Notification declara o mesmo para poder subir primeiro |
| `notification.order-created` | fila durável | Notification | Ligada a `order.created`; `x-dead-letter-exchange` aponta para a DLX |
| `microcommerce.orders.dlx` | exchange direct, durável | Notification | Recebe as mensagens rejeitadas |
| `notification.order-created.dlq` | fila durável | Notification | Mensagens que esgotaram as tentativas, para inspeção e reprocessamento |

Quem publica não conhece as filas de quem consome: um novo interessado em pedidos cria a própria fila e
a liga ao exchange, sem mudar o Order.

**Convivência com a versão .NET.** O MassTransit usa outros nomes (exchange
`MicroCommerce.Contracts.Orders:OrderCreated`, fila `notification-order-created`). As duas topologias
convivem no mesmo broker (mesmo volume) sem interferir: cada implementação só publica e consome nas suas.

## Contrato `OrderCreated`

Módulo `contracts`, record sem dependências. Mensagem JSON (`content-type: application/json`):

```json
{
  "eventId": "edfa1f7f-...", "orderId": "066a85a4-...", "customerEmail": "ana@exemplo.com",
  "orderDate": "2026-12-20T04:23:21.123456Z", "totalAmount": 399.90,
  "correlationId": "11111111-...", "version": 1
}
```

| Campo | Uso |
|---|---|
| `eventId` | Identidade do evento; chave da idempotência no consumidor |
| `orderId`, `customerEmail`, `orderDate`, `totalAmount` | Conteúdo da notificação |
| `correlationId` | O `X-Correlation-Id` da requisição original, nos logs do consumidor |
| `version` | Versão do contrato (1). Mudanças compatíveis só acrescentam campos opcionais; incompatíveis viram um contrato novo publicado em paralelo |

Propriedades AMQP: `message_id` (id da linha do outbox), `type` (`OrderCreated`), `timestamp` e
entrega persistente. O consumidor converte pelo tipo do parâmetro do listener, sem header com nome de
classe Java: a mensagem é só o contrato.

## Publicação: Transactional Outbox

Gravar o pedido e publicar no RabbitMQ são operações em sistemas diferentes (*dual write*). Publicar
depois do commit perde o evento se o broker falhar; publicar antes emite evento de um pedido que pode
não ser gravado. Por isso o evento vai para `outbox_messages` **na mesma transação** do pedido, e o
`OutboxRelay` o entrega depois:

- **Confirmação antes de apagar.** A linha só sai da tabela depois do *publisher confirm* do broker.
- **Sem perda por falta de fila.** A publicação é `mandatory`: se nenhuma fila receber a mensagem (o
  Notification nunca subiu, por exemplo), o broker a devolve e o evento continua no outbox até existir
  uma fila.
- **Ordem.** Eventos saem em ordem de criação; no primeiro erro o lote para e a próxima rodada tenta de
  novo.
- **Várias instâncias.** `FOR UPDATE SKIP LOCKED`: cada instância do Order pega linhas diferentes.
- **Pelo menos uma vez.** Se o processo cair entre a confirmação e o commit, o evento sai de novo; o
  consumidor é idempotente.

## Consumo: idempotência, retry e DLQ

- **Idempotência.** O Notification reserva o `eventId` antes de processar e ignora repetições. Numa
  falha, libera a reserva para a próxima tentativa.
- **Retry.** 1 entrega e 3 novas tentativas, com 500 ms, 1 s e 2 s de intervalo (as mesmas da versão
  .NET), dentro do listener.
- **DLQ.** Esgotadas as tentativas, a mensagem é rejeitada sem voltar para a fila, e o broker a move
  para `notification.order-created.dlq`. Mensagem que não é JSON válido também termina lá.
- **Limitação:** o registro de eventos é em memória, como na versão .NET. Vale por instância e se perde
  num restart; com réplicas, precisaria de um armazenamento compartilhado.

## Logs

| Serviço | Momento | Exemplo |
|---|---|---|
| Order | Evento publicado | `Evento 3f2c... (OrderCreated) publicado em order.created` |
| Order | Broker fora / de volta (uma vez cada) | `Eventos do outbox não entregues; nova tentativa a cada rodada: ...` / `Entrega de eventos ao RabbitMQ restabelecida` |
| Notification | Recebido | `[correlationId] [eventId] OrderCreated v1 recebido (tentativa 1)` |
| Notification | Enviado | `E-mail simulado enviado para a***@exemplo.com: Pedido 186676af confirmado` |
| Notification | Repetido | `Evento ... já processado; ignorado para não duplicar a notificação` |
| Notification | Falha | `Falha ao notificar o pedido ... (tentativa 2)` |

O e-mail do cliente sai mascarado nos logs.

## Health checks

| Serviço | Sinal | Efeito |
|---|---|---|
| Order | Evento no outbox há mais de 30 s | `/health` Degraded (200); a readiness não muda: pedidos continuam sendo aceitos |
| Notification | Broker fora | `/health/ready` Degraded (503) e `/health` Degraded: sem broker, o serviço não cumpre sua função |

Comportamento validado com o RabbitMQ parado, igual ao da versão .NET:

| | Order | Notification |
|---|---|---|
| `/health/ready` | Healthy (200); pedidos continuam sendo aceitos | Degraded (503) |
| `/health` | Healthy, e Degraded depois de 30 s (evento represado) | Degraded |
| Container | `healthy` | `unhealthy` |
| Broker de volta | evento entregue e notificado; Healthy | reconecta, consome e volta a Healthy |
