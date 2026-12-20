package com.microcommerce.order.presentation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.endsWith;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.nullValue;
import static org.hamcrest.Matchers.startsWith;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.microcommerce.order.TestcontainersConfiguration;
import com.microcommerce.order.application.catalog.CatalogClient;
import com.microcommerce.order.application.catalog.CatalogClient.CatalogAvailability;
import com.microcommerce.order.application.catalog.CatalogClient.CatalogProduct;
import com.microcommerce.order.application.catalog.CatalogUnavailableException;
import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/**
 * API real sobre PostgreSQL, com o Catalog substituído por um mock (o cliente HTTP tem o próprio teste,
 * contra um servidor real): rotas, validação, 422, 503, cancelamento, outbox e correlação.
 */
// Publicador do outbox desligado: aqui o que se verifica é o evento gravado junto com o pedido. A
// entrega tem o próprio teste (OutboxRelayIntegrationTest).
@SpringBootTest(properties = "outbox.relay.enabled=false")
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class OrdersApiIntegrationTest {

    private static final String PROBLEM_JSON = "application/problem+json";
    private static final String UUID_PATTERN = "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @MockitoBean
    private CatalogClient catalog;

    @BeforeEach
    void cleanDatabase() {
        jdbc.update("delete from outbox_messages");
        jdbc.update("delete from orders");
    }

    private UUID productInCatalog(String name, String price, int stock) {
        var id = UUID.randomUUID();
        when(catalog.getProduct(id)).thenReturn(Optional.of(new CatalogProduct(id, name, new BigDecimal(price))));
        when(catalog.checkAvailability(org.mockito.ArgumentMatchers.eq(id), anyInt())).thenAnswer(invocation -> {
            int quantity = invocation.getArgument(1);
            return Optional.of(new CatalogAvailability(id, quantity, stock, stock >= quantity));
        });
        return id;
    }

    private static String orderJson(UUID productId, int quantity) {
        return """
                {"customerEmail":"ana@exemplo.com","items":[{"productId":"%s","quantity":%d}]}
                """.formatted(productId, quantity);
    }

    @Test
    void createReturns201AndWritesOrderAndEventTogether() throws Exception {
        var productId = productInCatalog("Teclado mecânico", "349.90", 10);
        var correlationId = UUID.randomUUID().toString();

        var body = mvc.perform(post("/api/orders")
                        .header("X-Correlation-Id", correlationId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(orderJson(productId, 2)))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", startsWith("http://localhost/api/orders/")))
                .andExpect(header().string("X-Correlation-Id", correlationId))
                .andExpect(jsonPath("$.customerEmail").value("ana@exemplo.com"))
                .andExpect(jsonPath("$.status").value("Created"))
                .andExpect(jsonPath("$.totalAmount").value(699.80))
                .andExpect(jsonPath("$.createdAt", endsWith("Z")))
                .andExpect(jsonPath("$.cancelledAt").value(nullValue()))
                .andExpect(jsonPath("$.items", hasSize(1)))
                .andExpect(jsonPath("$.items[0].productId").value(productId.toString()))
                .andExpect(jsonPath("$.items[0].productName").value("Teclado mecânico"))
                .andExpect(jsonPath("$.items[0].unitPrice").value(349.90))
                .andExpect(jsonPath("$.items[0].quantity").value(2))
                .andExpect(jsonPath("$.items[0].subtotal").value(699.80))
                .andReturn().getResponse().getContentAsString();
        String orderId = JsonPath.read(body, "$.id");

        // Texto, como o EF grava o enum: o .NET lê o mesmo pedido.
        assertThat(jdbc.queryForObject("select status from orders where id = ?::uuid", String.class, orderId))
                .isEqualTo("Created");

        var payload = jdbc.queryForObject(
                "select payload::text from outbox_messages where event_type = 'OrderCreated'", String.class);
        assertThat((String) JsonPath.read(payload, "$.orderId")).isEqualTo(orderId);
        assertThat((String) JsonPath.read(payload, "$.correlationId")).isEqualTo(correlationId);
        assertThat((String) JsonPath.read(payload, "$.customerEmail")).isEqualTo("ana@exemplo.com");
        assertThat((Integer) JsonPath.read(payload, "$.version")).isEqualTo(1);

        mvc.perform(get("/api/orders/{id}", orderId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].subtotal").value(699.80));
    }

    @Test
    void correlationIdIsGeneratedWhenMissingOrInvalid() throws Exception {
        mvc.perform(get("/api/orders").header("X-Correlation-Id", "não-é-uuid"))
                .andExpect(header().string("X-Correlation-Id", matchesPattern(UUID_PATTERN)));
        mvc.perform(get("/api/orders"))
                .andExpect(header().string("X-Correlation-Id", matchesPattern(UUID_PATTERN)));
    }

    @Test
    void invalidPayloadReturnsValidationProblem() throws Exception {
        mvc.perform(post("/api/orders")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"customerEmail":"sem-arroba","items":[{"productId":"%s","quantity":0}]}
                                """.formatted(UUID.randomUUID())))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(PROBLEM_JSON))
                .andExpect(jsonPath("$.title").value("One or more validation errors occurred."))
                .andExpect(jsonPath("$.errors.CustomerEmail[0]").value("The CustomerEmail field is not a valid e-mail address."))
                .andExpect(jsonPath("$.errors['Items[0].Quantity'][0]").value("The field Quantity must be between 1 and 1000."));

        mvc.perform(post("/api/orders")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"customerEmail\":\"ana@exemplo.com\",\"items\":[]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.Items[0]")
                        .value("The field Items must be a string or array type with a minimum length of '1'."));
    }

    @Test
    void rejectedOrderReturns422WithReasonsAndPersistsNothing() throws Exception {
        var missing = UUID.randomUUID();
        when(catalog.getProduct(missing)).thenReturn(Optional.empty());
        var scarce = productInCatalog("Teclado", "10.00", 1);

        mvc.perform(post("/api/orders")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"customerEmail":"ana@exemplo.com","items":[
                                  {"productId":"%s","quantity":1},{"productId":"%s","quantity":5}]}
                                """.formatted(missing, scarce)))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(content().contentTypeCompatibleWith(PROBLEM_JSON))
                .andExpect(jsonPath("$.title").value("Pedido recusado."))
                .andExpect(jsonPath("$.detail").value("O pedido não pode ser registrado."))
                .andExpect(jsonPath("$.errors", hasSize(2)))
                .andExpect(jsonPath("$.errors[0]").value("Produto " + missing + " não encontrado no catálogo."))
                .andExpect(jsonPath("$.errors[1]").value("Estoque insuficiente para 'Teclado': solicitado 5, disponível 1."));

        assertThat(jdbc.queryForObject("select count(*) from orders", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from outbox_messages", Integer.class)).isZero();
    }

    @Test
    void catalogUnavailableReturns503() throws Exception {
        when(catalog.getProduct(any())).thenThrow(new CatalogUnavailableException("fora do ar"));

        mvc.perform(post("/api/orders")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(orderJson(UUID.randomUUID(), 1)))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.title").value("Catálogo indisponível."))
                .andExpect(jsonPath("$.detail")
                        .value("Não foi possível validar os produtos no momento. Tente novamente em instantes."));

        assertThat(jdbc.queryForObject("select count(*) from orders", Integer.class)).isZero();
    }

    @Test
    void listIsNewestFirstWithItems() throws Exception {
        var productId = productInCatalog("Teclado", "10.00", 100);
        var first = createOrder(productId);
        var second = createOrder(productId);

        mvc.perform(get("/api/orders"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[0].id").value(second))
                .andExpect(jsonPath("$[1].id").value(first))
                .andExpect(jsonPath("$[0].items", hasSize(1)));

        mvc.perform(get("/api/orders").param("page", "2").param("pageSize", "1"))
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].id").value(first));
    }

    @Test
    void cancelOnlyOnce() throws Exception {
        var orderId = createOrder(productInCatalog("Teclado", "10.00", 10));

        mvc.perform(post("/api/orders/{id}/cancel", orderId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("Cancelled"))
                .andExpect(jsonPath("$.cancelledAt", endsWith("Z")));

        mvc.perform(post("/api/orders/{id}/cancel", orderId))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.title").value("Regra de negócio violada."))
                .andExpect(jsonPath("$.detail").value("O pedido já está cancelado."));

        assertThat(jdbc.queryForObject("select status from orders where id = ?::uuid", String.class, orderId))
                .isEqualTo("Cancelled");
    }

    @Test
    void unknownOrderReturns404() throws Exception {
        mvc.perform(get("/api/orders/{id}", UUID.randomUUID()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.title").value("Not Found"));
        mvc.perform(post("/api/orders/{id}/cancel", UUID.randomUUID())).andExpect(status().isNotFound());
        mvc.perform(get("/api/orders/abc")).andExpect(status().isNotFound());
    }

    private String createOrder(UUID productId) throws Exception {
        var body = mvc.perform(post("/api/orders")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(orderJson(productId, 1)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.id");
    }
}
