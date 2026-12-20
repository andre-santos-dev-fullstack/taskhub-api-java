package com.microcommerce.order.infrastructure.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.microcommerce.order.TestcontainersConfiguration;
import com.microcommerce.order.application.catalog.CatalogClient;
import com.microcommerce.order.application.catalog.CatalogClient.CatalogAvailability;
import com.microcommerce.order.application.catalog.CatalogClient.CatalogProduct;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;

/**
 * RabbitMQ indisponível (porta fechada): com o outbox, o Order continua aceitando pedidos. O evento
 * espera na tabela, o {@code /health} geral fica Degraded e a readiness continua Healthy, porque o
 * serviço cumpre sua função. É o comportamento validado na versão .NET.
 */
@SpringBootTest(properties = {
        "spring.rabbitmq.host=127.0.0.1",
        "spring.rabbitmq.port=1",
        "outbox.poll-interval=200ms",
        "outbox.max-delivery-delay=1s"
})
@AutoConfigureMockMvc
@Import(BrokerDownIntegrationTest.PostgresOnly.class)
class BrokerDownIntegrationTest {

    @TestConfiguration(proxyBeanMethods = false)
    static class PostgresOnly {

        @Bean
        @ServiceConnection
        PostgreSQLContainer<?> postgres() {
            return new PostgreSQLContainer<>(TestcontainersConfiguration.POSTGRES_IMAGE);
        }
    }

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @MockitoBean
    private CatalogClient catalog;

    @Test
    void ordersAreAcceptedAndEventsWaitWhileTheBrokerIsDown() throws Exception {
        var productId = UUID.randomUUID();
        when(catalog.getProduct(productId))
                .thenReturn(Optional.of(new CatalogProduct(productId, "Teclado", new BigDecimal("10.00"))));
        when(catalog.checkAvailability(eq(productId), anyInt()))
                .thenReturn(Optional.of(new CatalogAvailability(productId, 1, 10, true)));

        mvc.perform(post("/api/orders")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"customerEmail":"ana@exemplo.com","items":[{"productId":"%s","quantity":1}]}
                                """.formatted(productId)))
                .andExpect(status().isCreated());

        // O publicador tenta a cada 200 ms e falha; o evento continua na tabela.
        await().during(Duration.ofSeconds(2)).atMost(Duration.ofSeconds(4)).until(() ->
                jdbc.queryForObject("select count(*) from outbox_messages", Integer.class) == 1);

        assertThat(body("/health")).isEqualTo("Degraded");
        assertThat(body("/health/ready")).isEqualTo("Healthy");
        mvc.perform(get("/health")).andExpect(status().isOk());
        mvc.perform(get("/actuator/health/readiness")).andExpect(status().isOk());
    }

    private String body(String path) throws Exception {
        return mvc.perform(get(path)).andReturn().getResponse().getContentAsString();
    }
}
