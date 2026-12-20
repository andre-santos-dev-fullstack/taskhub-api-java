# Testes

## Como executar

Com JDK 21 instalado:

```bash
./mvnw verify                          # todos os módulos
./mvnw -pl catalog-service -am verify  # um serviço
```

Sem JDK, só com Docker (o mesmo build num container Maven):

```bash
scripts/mvn.sh verify
scripts/mvn.sh -pl catalog-service -am verify
```

Os testes de integração usam **Testcontainers** e precisam de Docker: sobem um PostgreSQL 17 real
(a mesma versão do Compose). O `scripts/mvn.sh` monta o socket do Docker no container do build para isso.

## O que cada nível cobre

### Catalog Service

| Classe | Tipo | O que garante |
|---|---|---|
| `domain.ProductTest` | Unitário | Invariantes de `Product`: nome, descrição, preço, estoque, disponibilidade |
| `application.ProductServiceTest` | Unitário (Mockito) | Casos de uso: paginação normalizada, produto inexistente, exclusão, estoque |
| `presentation.ProductsApiIntegrationTest` | Integração (PostgreSQL) | API real: rotas, `Location`, validação, ProblemDetails no formato do ASP.NET, ordenação, 404 |
| `HealthProbesTest` | Integração (PostgreSQL) | `/actuator/health/*` e `/health*` em texto puro |
| `infrastructure.persistence.SchemaCompatibilityTest` | Integração (PostgreSQL) | Compatibilidade de banco com o .NET nos dois sentidos (abaixo) |

## Compatibilidade de banco com o .NET

`SchemaCompatibilityTest` usa como referência o DDL extraído com `pg_dump` de um banco real criado pelo
EF Core (`src/test/resources/ef-core/catalog-schema.sql`) e prova que:

1. num banco criado pelo EF, o Flyway faz o baseline e aplica as migrations sem alterar schema nem dados;
2. um banco criado pelo Flyway é idêntico ao do EF (colunas, tipos, nulidade, constraints, índices) e
   registra a migration do .NET em `__EFMigrationsHistory`;
3. reiniciar o serviço não muda nada (migrations idempotentes).

**Validação com as duas implementações reais.** Além do teste automatizado, a troca foi validada com as
imagens do Catalog .NET e Java, numa cópia do volume de dados real:

| Cenário | Resultado |
|---|---|
| Banco criado pelo .NET → Catalog Java | Pronto; os 8 produtos existentes listados; Flyway com baseline 0, V1 e V2 |
| O mesmo banco → Catalog .NET de novo | Pronto; os mesmos 8 produtos |
| Banco vazio → Catalog Java cria o schema e grava um produto | Pronto |
| O mesmo banco → Catalog .NET | Pronto, sem erro de migration; lê o produto do Java (JSON idêntico ao do Java) e grava outro |
