package com.microcommerce.order.infrastructure.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import com.jayway.jsonpath.JsonPath;
import com.microcommerce.order.TestcontainersConfiguration;
import com.microcommerce.order.application.OrderDtos.CreateOrderItemRequest;
import com.microcommerce.order.application.OrderDtos.CreateOrderRequest;
import com.microcommerce.order.application.OrderService;
import com.microcommerce.order.application.catalog.CatalogClient;
import com.microcommerce.order.application.catalog.CatalogClient.CatalogAvailability;
import com.microcommerce.order.application.catalog.CatalogClient.CatalogProduct;
import io.micrometer.tracing.Tracer;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** Outbox → RabbitMQ real: o evento sai com confirmação do broker e só então deixa a tabela. */
// Métricas e tracing ligados: nos testes, o Spring Boot os desliga por padrão.
@AutoConfigureObservability
@SpringBootTest(properties = "outbox.poll-interval=200ms")
@Import(TestcontainersConfiguration.class)
class OutboxRelayIntegrationTest {

    private static final String TEST_QUEUE = "test.order-created";

    @Autowired
    private OrderService orderService;

    @Autowired
    private RabbitTemplate rabbitTemplate;

    @Autowired
    private AmqpAdmin amqpAdmin;

    @Autowired
    private TopicExchange ordersExchange;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private Tracer tracer;

    @MockitoBean
    private CatalogClient catalog;

    private UUID productId;

    @BeforeEach
    void setUp() {
        jdbc.update("delete from outbox_messages");
        productId = UUID.randomUUID();
        when(catalog.getProduct(productId))
                .thenReturn(Optional.of(new CatalogProduct(productId, "Teclado", new BigDecimal("349.90"))));
        when(catalog.checkAvailability(eq(productId), anyInt()))
                .thenReturn(Optional.of(new CatalogAvailability(productId, 1, 10, true)));
    }

    @AfterEach
    void removeTestQueue() {
        amqpAdmin.deleteQueue(TEST_QUEUE);
    }

    private void bindTestQueue() {
        var queue = new Queue(TEST_QUEUE, false, false, false);
        amqpAdmin.declareQueue(queue);
        amqpAdmin.declareBinding(BindingBuilder.bind(queue).to(ordersExchange).with(MessagingTopology.ORDER_CREATED_ROUTING_KEY));
    }

    private UUID createOrder() {
        return orderService.create(new CreateOrderRequest("ana@exemplo.com",
                List.of(new CreateOrderItemRequest(productId, 2)))).id();
    }

    private int outboxCount() {
        return jdbc.queryForObject("select count(*) from outbox_messages", Integer.class);
    }

    @Test
    void eventIsPublishedAsJsonAndRemovedFromOutbox() {
        bindTestQueue();

        var orderId = createOrder();

        var message = rabbitTemplate.receive(TEST_QUEUE, 10_000);
        assertThat(message).isNotNull();
        assertThat(message.getMessageProperties().getContentType()).isEqualTo("application/json");
        assertThat(message.getMessageProperties().getType()).isEqualTo("OrderCreated");
        assertThat(message.getMessageProperties().getMessageId()).isNotBlank();
        assertThat(message.getMessageProperties().getReceivedRoutingKey()).isEqualTo("order.created");

        var body = new String(message.getBody(), StandardCharsets.UTF_8);
        assertThat((String) JsonPath.read(body, "$.orderId")).isEqualTo(orderId.toString());
        assertThat((String) JsonPath.read(body, "$.eventId")).isNotBlank();
        assertThat((String) JsonPath.read(body, "$.customerEmail")).isEqualTo("ana@exemplo.com");
        assertThat((Double) JsonPath.read(body, "$.totalAmount")).isEqualTo(699.80);
        assertThat((Integer) JsonPath.read(body, "$.version")).isEqualTo(1);

        await().atMost(Duration.ofSeconds(5)).until(() -> outboxCount() == 0);
    }

    /**
     * O publicador roda fora da requisição, mas a mensagem continua o trace de quem criou o pedido: o
     * traceparent é gravado no outbox e restaurado na publicação (header W3C da mensagem).
     */
    @Test
    void publishedMessageContinuesTheTraceThatCreatedTheOrder() {
        bindTestQueue();

        var requestSpan = tracer.nextSpan().name("requisição de teste").start();
        try (var ignored = tracer.withSpan(requestSpan)) {
            createOrder();
        } finally {
            requestSpan.end();
        }
        var traceId = requestSpan.context().traceId();

        var stored = jdbc.queryForObject("select trace_parent from outbox_messages", String.class);
        assertThat(stored).startsWith("00-" + traceId + "-");

        var message = rabbitTemplate.receive(TEST_QUEUE, 10_000);
        assertThat(message).isNotNull();
        var traceparent = (String) message.getMessageProperties().getHeaders().get("traceparent");
        assertThat(traceparent).as("traceparent da mensagem").startsWith("00-" + traceId + "-");
        // O span pai na mensagem é o do publicador (outbox.relay → publicação), não o da requisição.
        assertThat(traceparent).doesNotContain(requestSpan.context().spanId());
    }

    /** mandatory: sem fila de destino o broker devolve a mensagem, e o evento espera no outbox. */
    @Test
    void eventWithoutDestinationQueueStaysInOutboxUntilOneExists() {
        createOrder();

        await().during(Duration.ofMillis(1500)).atMost(Duration.ofSeconds(3)).until(() -> outboxCount() == 1);

        bindTestQueue();

        assertThat(rabbitTemplate.receive(TEST_QUEUE, 10_000)).isNotNull();
        await().atMost(Duration.ofSeconds(5)).until(() -> outboxCount() == 0);
    }

    /** Declarado pelo próprio Order: quem publica é dono do exchange. */
    @Test
    void ordersExchangeIsDurableTopic() {
        assertThat(ordersExchange.getName()).isEqualTo("microcommerce.orders");
        assertThat(ordersExchange.getType()).isEqualTo("topic");
        assertThat(ordersExchange.isDurable()).isTrue();
    }
}
