-- Schema de pedidos, idêntico ao criado pela migration InitialCreate do EF Core no MicroCommerce .NET:
-- mesmos nomes de tabela, coluna, tipo, constraint e índice.
--
-- Idempotente (IF NOT EXISTS): num banco criado pelo .NET, o Flyway faz o baseline na versão 0 e
-- aplica esta migration, que não muda nada porque tudo já existe.

CREATE TABLE IF NOT EXISTS orders (
    id             uuid                     NOT NULL,
    customer_email varchar(254)             NOT NULL,
    -- Texto, como o EF grava o enum: 'Created' ou 'Cancelled'.
    status         varchar(20)              NOT NULL,
    total_amount   numeric(18, 2)           NOT NULL,
    created_at     timestamp with time zone NOT NULL,
    cancelled_at   timestamp with time zone,
    CONSTRAINT pk_orders PRIMARY KEY (id)
);

-- product_id sem chave estrangeira: o produto vive no banco do Catalog. Nome e preço são um snapshot
-- do momento da compra.
CREATE TABLE IF NOT EXISTS order_items (
    id           uuid           NOT NULL,
    order_id     uuid           NOT NULL,
    product_id   uuid           NOT NULL,
    product_name varchar(200)   NOT NULL,
    unit_price   numeric(18, 2) NOT NULL,
    quantity     integer        NOT NULL,
    CONSTRAINT pk_order_items PRIMARY KEY (id),
    CONSTRAINT fk_order_items_orders FOREIGN KEY (order_id) REFERENCES orders (id) ON DELETE CASCADE
);

CREATE INDEX IF NOT EXISTS ix_order_items_order_id ON order_items (order_id);

-- Listagem do mais recente para o mais antigo.
CREATE INDEX IF NOT EXISTS ix_orders_created_at ON orders (created_at);
