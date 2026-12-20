-- Compatibilidade com o MicroCommerce .NET, que usa este mesmo banco.
--
-- O EF Core aplica migrations na inicialização e decide o que falta pela tabela __EFMigrationsHistory.
-- Num banco criado por esta implementação, ela não existiria, e o .NET tentaria criar a tabela
-- products de novo. Aqui a migration InitialCreate dele é registrada como aplicada, porque a V1
-- criou exatamente o que ela cria.
--
-- Uma migration nova no projeto .NET exige a migration Flyway equivalente e a linha correspondente
-- nesta tabela (em uma nova versão, nunca editando esta).

CREATE TABLE IF NOT EXISTS "__EFMigrationsHistory" (
    "MigrationId"    varchar(150) NOT NULL,
    "ProductVersion" varchar(32)  NOT NULL,
    CONSTRAINT "PK___EFMigrationsHistory" PRIMARY KEY ("MigrationId")
);

INSERT INTO "__EFMigrationsHistory" ("MigrationId", "ProductVersion")
VALUES ('20261219010600_InitialCreate', '10.0.16')
ON CONFLICT ("MigrationId") DO NOTHING;
