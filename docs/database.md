# Banco de dados

## Um banco por serviço, o mesmo banco do projeto .NET

| Serviço | Banco | Tabelas |
|---|---|---|
| Catalog | `microcommerce_catalog` | `products` |
| Order | `microcommerce_order` | `orders`, `order_items` e o outbox |
| Notification | — | Sem banco nesta versão |

Um único container PostgreSQL 17 com dois bancos. Cada serviço recebe só a própria connection string;
nenhum consulta o banco de outro. `order_items.product_id` não tem chave estrangeira: o produto vive em
outro banco, e a integridade é garantida pela validação via HTTP no momento do pedido.

**Requisito de compatibilidade.** Esta implementação substitui a .NET sem migração de dados: desligar
uma e ligar a outra mantém os mesmos bancos, no mesmo volume Docker (`microcommerce-postgres-data`).
Daí as regras:

- Mesmos nomes de banco, tabela, coluna, tipo, constraint e índice que o EF Core gera no projeto .NET.
- Mesma versão major do PostgreSQL (17): o volume guarda o diretório de dados, que não muda de versão
  major sem `pg_upgrade`.
- O Hibernate só **valida** o schema (`ddl-auto: validate`); quem cria e altera é o Flyway.

## Schema

### `microcommerce_catalog.products`

| Coluna | Tipo | Regra |
|---|---|---|
| `id` | `uuid` | PK `pk_products` |
| `name` | `varchar(200)` | obrigatório, índice `ix_products_name` |
| `description` | `varchar(1000)` | opcional |
| `price` | `numeric(18,2)` | `ck_products_price_positive`: `price > 0` |
| `stock_quantity` | `integer` | `ck_products_stock_non_negative`: `stock_quantity >= 0` |
| `created_at` | `timestamptz` | obrigatório |
| `updated_at` | `timestamptz` | opcional |

### `microcommerce_order.orders` e `order_items`

| Tabela | Coluna | Tipo | Regra |
|---|---|---|---|
| `orders` | `id` | `uuid` | PK `pk_orders` |
| | `customer_email` | `varchar(254)` | obrigatório |
| | `status` | `varchar(20)` | texto: `Created` ou `Cancelled` |
| | `total_amount` | `numeric(18,2)` | |
| | `created_at` | `timestamptz` | índice `ix_orders_created_at` |
| | `cancelled_at` | `timestamptz` | opcional |
| `order_items` | `id` | `uuid` | PK `pk_order_items` |
| | `order_id` | `uuid` | FK `fk_order_items_orders` (cascade), índice `ix_order_items_order_id` |
| | `product_id` | `uuid` | sem FK (outro serviço) |
| | `product_name` | `varchar(200)` | snapshot do nome |
| | `unit_price` | `numeric(18,2)` | snapshot do preço |
| | `quantity` | `integer` | |

O subtotal do item não é coluna: é `unit_price * quantity`, calculado.

### Diferenças em relação ao enunciado original

O enunciado pedia `active` e `deleted_at` no produto, `customer_name` e `updated_at` no pedido e os
estados `PENDING`/`CONFIRMED`/`CANCELLED`. Nada disso existe no projeto .NET, e o requisito de usar o
mesmo banco e o mesmo front prevalece: o schema e os estados são os do .NET (exclusão física de produto,
estados `Created` e `Cancelled`).

## Migrations: Flyway convivendo com o EF Core

O banco pode ter sido criado por qualquer uma das implementações, e a outra precisa subir nele sem erro.

| Situação | O que precisa acontecer |
|---|---|
| Banco criado pelo .NET, Java sobe | O Flyway não pode recriar tabelas que já existem. |
| Banco criado pelo Java, .NET sobe | O EF Core não pode tentar aplicar migrations já aplicadas. |

Estratégia:

1. **Migrations idempotentes.** O schema do domínio é criado com `CREATE TABLE IF NOT EXISTS` e
   `CREATE INDEX IF NOT EXISTS`, idêntico ao gerado pelo EF.
2. **`baseline-on-migrate` com versão 0.** Num banco que já tem tabelas mas não tem
   `flyway_schema_history` (criado pelo .NET), o Flyway registra a linha de base e aplica as migrations
   a partir da V1, que não fazem nada porque tudo já existe.
3. **Histórico do EF preenchido pelo Flyway.** Uma migration de compatibilidade cria
   `__EFMigrationsHistory` (se não existir) e registra as migrations do .NET como aplicadas
   (`INSERT ... ON CONFLICT DO NOTHING`). No Order, isso inclui as tabelas do outbox do MassTransit
   (`InboxState`, `OutboxState`, `OutboxMessage`), que a migration `AddMessagingOutbox` do .NET cria:
   se o histórico diz que ela foi aplicada, as tabelas precisam existir.
4. **Tabelas próprias de cada implementação convivem.** O outbox do Java (`outbox_messages`) e a
   `flyway_schema_history` são ignorados pelo EF; as tabelas do MassTransit são ignoradas pelo Java.

| Serviço | Migration | Conteúdo |
|---|---|---|
| Catalog | `V1__create_products.sql` | Schema do domínio |
| Catalog | `V2__register_ef_core_history.sql` | Histórico do EF: `InitialCreate` |
| Order | `V1__create_orders.sql` | Schema do domínio |
| Order | `V2__create_dotnet_outbox_tables.sql` | Tabelas do outbox do MassTransit (`InboxState`, `OutboxState`, `OutboxMessage`), que o Java não usa |
| Order | `V3__register_ef_core_history.sql` | Histórico do EF: `InitialCreate` e `AddMessagingOutbox` |
| Order | `V4__create_outbox_messages.sql` | Outbox desta implementação |

A prova está em `SchemaCompatibilityTest` (um por serviço) e na validação com as duas implementações
reais, descritas em [testing.md](testing.md).

### Outbox do Order

`outbox_messages` guarda os eventos ainda não entregues ao RabbitMQ: o `OrderCreated` é gravado na mesma
transação do pedido (se a transação for desfeita, o evento também é), com o JSON do contrato em `payload`
(`jsonb`). O `OutboxRelay` entrega os eventos ao RabbitMQ e apaga cada linha depois da confirmação do
broker; uma linha na tabela é um evento ainda não entregue. Detalhes em [messaging.md](messaging.md).

**Consequência a conhecer:** eventos que ficarem no outbox de uma implementação no momento da troca só
são entregues quando ela voltar. Um `docker compose down` normal dá tempo de o outbox esvaziar (a
entrega leva cerca de 1 s).

**Mudanças de schema** precisam ser feitas nas duas implementações: uma migration nova no EF exige a
migration Flyway equivalente, e a linha correspondente no histórico do EF.
