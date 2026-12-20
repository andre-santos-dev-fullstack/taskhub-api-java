-- Contexto de trace (W3C traceparent) da requisição que criou o evento. O publicador do outbox roda em
-- segundo plano, fora da requisição; com este valor, a publicação no RabbitMQ e o consumo no
-- Notification continuam o mesmo trace do pedido, em vez de começar um trace novo.
-- Nulo quando o evento foi gravado sem trace ativo.

ALTER TABLE outbox_messages ADD COLUMN IF NOT EXISTS trace_parent varchar(55);
