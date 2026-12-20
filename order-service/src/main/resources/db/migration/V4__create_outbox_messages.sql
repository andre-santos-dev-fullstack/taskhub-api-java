-- Transactional Outbox desta implementação. O evento é gravado na mesma transação do pedido; um
-- publicador em segundo plano o entrega ao RabbitMQ e apaga a linha. Uma linha aqui é um evento ainda
-- não entregue.
--
-- Tabela própria, separada das do MassTransit (V2): o .NET a ignora, e esta implementação ignora as dele.

CREATE TABLE IF NOT EXISTS outbox_messages (
    id         uuid                     NOT NULL,
    -- Nome do contrato (ex.: OrderCreated): diz ao publicador para onde o evento vai.
    event_type varchar(200)             NOT NULL,
    payload    jsonb                    NOT NULL,
    created_at timestamp with time zone NOT NULL,
    CONSTRAINT pk_outbox_messages PRIMARY KEY (id)
);

-- Entrega em ordem de criação.
CREATE INDEX IF NOT EXISTS ix_outbox_messages_created_at ON outbox_messages (created_at);
