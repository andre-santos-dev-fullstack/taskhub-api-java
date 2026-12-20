-- Schema do catálogo, idêntico ao criado pela migration InitialCreate do EF Core no MicroCommerce .NET:
-- mesmos nomes de tabela, coluna, tipo, constraint e índice.
--
-- Idempotente (IF NOT EXISTS): num banco criado pelo .NET, o Flyway faz o baseline na versão 0 e
-- aplica esta migration, que não muda nada porque tudo já existe.

CREATE TABLE IF NOT EXISTS products (
    id             uuid                     NOT NULL,
    name           varchar(200)             NOT NULL,
    description    varchar(1000),
    price          numeric(18, 2)           NOT NULL,
    stock_quantity integer                  NOT NULL,
    created_at     timestamp with time zone NOT NULL,
    updated_at     timestamp with time zone,
    CONSTRAINT pk_products PRIMARY KEY (id),
    CONSTRAINT ck_products_price_positive CHECK (price > 0),
    CONSTRAINT ck_products_stock_non_negative CHECK (stock_quantity >= 0)
);

-- Listagem ordenada por nome.
CREATE INDEX IF NOT EXISTS ix_products_name ON products (name);
