-- Banco do catálogo como o MicroCommerce .NET o deixa: DDL extraído com pg_dump --schema-only de um
-- banco criado pelas migrations do EF Core 10 (migration 20261219010600_InitialCreate).
-- Usado em SchemaCompatibilityTest para provar que o Flyway sobe por cima dele sem mudar nada, e que
-- um banco criado pelo Flyway fica idêntico a este.

CREATE TABLE public."__EFMigrationsHistory" (
    "MigrationId" character varying(150) NOT NULL,
    "ProductVersion" character varying(32) NOT NULL
);

CREATE TABLE public.products (
    id uuid NOT NULL,
    name character varying(200) NOT NULL,
    description character varying(1000),
    price numeric(18,2) NOT NULL,
    stock_quantity integer NOT NULL,
    created_at timestamp with time zone NOT NULL,
    updated_at timestamp with time zone,
    CONSTRAINT ck_products_price_positive CHECK ((price > (0)::numeric)),
    CONSTRAINT ck_products_stock_non_negative CHECK ((stock_quantity >= 0))
);

ALTER TABLE ONLY public."__EFMigrationsHistory"
    ADD CONSTRAINT "PK___EFMigrationsHistory" PRIMARY KEY ("MigrationId");

ALTER TABLE ONLY public.products
    ADD CONSTRAINT pk_products PRIMARY KEY (id);

CREATE INDEX ix_products_name ON public.products USING btree (name);

INSERT INTO public."__EFMigrationsHistory" ("MigrationId", "ProductVersion")
VALUES ('20261219010600_InitialCreate', '10.0.16');
