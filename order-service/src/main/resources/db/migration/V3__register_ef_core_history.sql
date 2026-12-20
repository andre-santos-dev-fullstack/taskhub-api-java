-- Compatibilidade com o MicroCommerce .NET, que usa este mesmo banco.
--
-- O EF Core aplica migrations na inicialização e decide o que falta pela tabela __EFMigrationsHistory.
-- Aqui as duas migrations dele são registradas como aplicadas: a V1 criou o que InitialCreate cria, e
-- a V2 o que AddMessagingOutbox cria.
--
-- Uma migration nova no projeto .NET exige a migration Flyway equivalente e a linha correspondente
-- nesta tabela (em uma nova versão, nunca editando esta).

CREATE TABLE IF NOT EXISTS "__EFMigrationsHistory" (
    "MigrationId"    varchar(150) NOT NULL,
    "ProductVersion" varchar(32)  NOT NULL,
    CONSTRAINT "PK___EFMigrationsHistory" PRIMARY KEY ("MigrationId")
);

INSERT INTO "__EFMigrationsHistory" ("MigrationId", "ProductVersion")
VALUES ('20261219011159_InitialCreate', '10.0.16'),
       ('20261219092803_AddMessagingOutbox', '10.0.16')
ON CONFLICT ("MigrationId") DO NOTHING;
