package com.microcommerce.order.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import com.microcommerce.order.TestcontainersConfiguration;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * As implementações Java e .NET usam o mesmo banco. Este teste prova os dois sentidos da troca:
 * <ul>
 *   <li>banco criado pelo EF Core: o Flyway sobe por cima sem alterar o schema do .NET nem os dados,
 *       acrescentando só o próprio outbox ({@code outbox_messages});</li>
 *   <li>banco criado pelo Flyway: schema do .NET idêntico ao do EF, incluindo as tabelas do outbox do
 *       MassTransit, e as duas migrations do .NET registradas como aplicadas.</li>
 * </ul>
 * O banco "do EF" é o DDL extraído de um banco real do projeto .NET (ef-core/order-schema.sql).
 */
@Testcontainers
class SchemaCompatibilityTest {

    /** Tabelas só desta implementação: o .NET não as tem nem as lê. */
    private static final String JAVA_ONLY_TABLES = "('flyway_schema_history', 'outbox_messages')";

    @Container
    private static final PostgreSQLContainer<?> POSTGRES =
            new PostgreSQLContainer<>(TestcontainersConfiguration.POSTGRES_IMAGE);

    @Test
    void flywayRunsOnTopOfEfCreatedDatabaseWithoutChangingIt() throws Exception {
        var url = createDatabase("from_ef");
        execute(url, efSchemaScript());
        execute(url, """
                INSERT INTO orders (id, customer_email, status, total_amount, created_at)
                VALUES ('186676af-0000-0000-0000-000000000001', 'ana@exemplo.com', 'Created', 699.80, now());
                INSERT INTO order_items (id, order_id, product_id, product_name, unit_price, quantity)
                VALUES ('186676af-0000-0000-0000-000000000002', '186676af-0000-0000-0000-000000000001',
                        '8eb7b39f-0000-0000-0000-000000000001', 'Teclado', 349.90, 2);
                """);
        var before = schemaSnapshot(url);

        migrate(url);

        assertThat(schemaSnapshot(url)).isEqualTo(before);
        assertThat(queryStrings(url, "select status || ' ' || total_amount from orders")).containsExactly("Created 699.80");
        assertThat(queryStrings(url, "select count(*)::text from order_items")).containsExactly("1");
        assertThat(queryStrings(url, "select count(*)::text from outbox_messages")).containsExactly("0");
        assertThat(queryStrings(url, "select version || ':' || success from flyway_schema_history order by installed_rank"))
                .containsExactly("0:true", "1:true", "2:true", "3:true", "4:true", "5:true");
    }

    @Test
    void flywayCreatedDatabaseIsIdenticalToEfOne() throws Exception {
        var efUrl = createDatabase("reference_ef");
        execute(efUrl, efSchemaScript());

        var flywayUrl = createDatabase("from_flyway");
        migrate(flywayUrl);

        assertThat(schemaSnapshot(flywayUrl)).isEqualTo(schemaSnapshot(efUrl));
        assertThat(queryStrings(flywayUrl,
                "select \"MigrationId\" || '|' || \"ProductVersion\" from \"__EFMigrationsHistory\" order by 1"))
                .containsExactly("20261219011159_InitialCreate|10.0.16", "20261219092803_AddMessagingOutbox|10.0.16");
    }

    @Test
    void migrationsAreIdempotentOnRestart() throws Exception {
        var url = createDatabase("restart");
        migrate(url);
        var before = schemaSnapshot(url);

        migrate(url);

        assertThat(schemaSnapshot(url)).isEqualTo(before);
    }

    /** Mesma configuração do application.yml. */
    private static void migrate(String url) {
        Flyway.configure()
                .dataSource(url, POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations("classpath:db/migration")
                .baselineOnMigrate(true)
                .baselineVersion("0")
                .load()
                .migrate();
    }

    /**
     * Colunas (tipo, tamanho, precisão, nulidade, identity), constraints, índices e sequências do schema
     * public, fora as tabelas só desta implementação.
     */
    private static List<String> schemaSnapshot(String url) throws SQLException {
        var snapshot = new ArrayList<String>();
        snapshot.addAll(queryStrings(url, """
                select table_name || '.' || column_name || ' ' || data_type
                       || ' len=' || coalesce(character_maximum_length::text, '-')
                       || ' prec=' || coalesce(numeric_precision::text, '-') || ',' || coalesce(numeric_scale::text, '-')
                       || ' null=' || is_nullable
                       || ' identity=' || is_identity || coalesce(identity_generation, '')
                from information_schema.columns
                where table_schema = 'public' and table_name not in %s
                order by 1
                """.formatted(JAVA_ONLY_TABLES)));
        snapshot.addAll(queryStrings(url, """
                select rel.relname || ' ' || con.conname || ' ' || pg_get_constraintdef(con.oid)
                from pg_constraint con
                join pg_class rel on rel.oid = con.conrelid
                join pg_namespace ns on ns.oid = rel.relnamespace
                where ns.nspname = 'public' and rel.relname not in %s
                order by 1
                """.formatted(JAVA_ONLY_TABLES)));
        snapshot.addAll(queryStrings(url, """
                select indexdef from pg_indexes
                where schemaname = 'public' and tablename not in %s
                order by 1
                """.formatted(JAVA_ONLY_TABLES)));
        snapshot.addAll(queryStrings(url, """
                select 'sequence ' || sequencename from pg_sequences where schemaname = 'public' order by 1
                """));
        return snapshot;
    }

    private static String createDatabase(String name) throws SQLException {
        execute(POSTGRES.getJdbcUrl(), "create database " + name);
        return "jdbc:postgresql://%s:%d/%s".formatted(
                POSTGRES.getHost(), POSTGRES.getMappedPort(PostgreSQLContainer.POSTGRESQL_PORT), name);
    }

    private static String efSchemaScript() throws IOException {
        return new ClassPathResource("ef-core/order-schema.sql").getContentAsString(StandardCharsets.UTF_8);
    }

    private static void execute(String url, String sql) throws SQLException {
        try (Connection connection = connect(url); var statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    private static List<String> queryStrings(String url, String sql) throws SQLException {
        try (Connection connection = connect(url);
                var statement = connection.createStatement();
                var rows = statement.executeQuery(sql)) {
            var values = new ArrayList<String>();
            while (rows.next()) {
                values.add(rows.getString(1));
            }
            return values;
        }
    }

    private static Connection connect(String url) throws SQLException {
        return DriverManager.getConnection(url, POSTGRES.getUsername(), POSTGRES.getPassword());
    }
}
