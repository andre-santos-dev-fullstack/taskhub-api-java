package com.microcommerce.notification.infrastructure.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.microcommerce.notification.TestcontainersConfiguration;
import com.microcommerce.notification.application.EmailSender;
import com.microcommerce.notification.application.NotificationStore;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Consumo real pelo RabbitMQ, com a mensagem no formato que o Order publica (JSON do contrato):
 * notificação registrada, idempotência, retry e DLQ.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class OrderCreatedConsumptionIntegrationTest {

    private static final String FAILING_RECIPIENT = "falha@exemplo.com";

    @Autowired
    private RabbitTemplate rabbitTemplate;

    @Autowired
    private NotificationStore store;

    @Autowired
    private MockMvc mvc;

    @MockitoSpyBean
    private EmailSender emailSender;

    @BeforeEach
    void failForOneRecipient() {
        doThrow(new IllegalStateException("SMTP fora")).when(emailSender)
                .send(argThat(email -> email != null && FAILING_RECIPIENT.equals(email.to())));
    }

    private static String event(UUID eventId, UUID orderId, String email) {
        return """
                {"eventId":"%s","orderId":"%s","customerEmail":"%s","orderDate":"2026-12-19T13:05:42.123456Z",
                 "totalAmount":699.80,"correlationId":"%s","version":1}
                """.formatted(eventId, orderId, email, UUID.randomUUID());
    }

    private void publish(String json) {
        var properties = new MessageProperties();
        properties.setContentType(MessageProperties.CONTENT_TYPE_JSON);
        properties.setType("OrderCreated");
        rabbitTemplate.send(MessagingTopology.ORDERS_EXCHANGE, MessagingTopology.ORDER_CREATED_ROUTING_KEY,
                new Message(json.getBytes(StandardCharsets.UTF_8), properties));
    }

    private long notificationsFor(UUID orderId) {
        return store.getRecent(100).stream().filter(record -> record.orderId().equals(orderId)).count();
    }

    @Test
    void consumedEventBecomesAVisibleNotification() throws Exception {
        var orderId = UUID.randomUUID();

        publish(event(UUID.randomUUID(), orderId, "ana@exemplo.com"));

        await().atMost(Duration.ofSeconds(10)).until(() -> notificationsFor(orderId) == 1);
        mvc.perform(get("/api/notifications").param("count", "100"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.orderId == '%s')].recipient".formatted(orderId)).value("ana@exemplo.com"))
                .andExpect(jsonPath("$[?(@.orderId == '%s')].totalAmount".formatted(orderId)).value(699.80));
    }

    @Test
    void sameEventDeliveredTwiceSendsOneEmail() {
        var eventId = UUID.randomUUID();
        var orderId = UUID.randomUUID();
        var json = event(eventId, orderId, "duplicado@exemplo.com");

        publish(json);
        publish(json);

        await().atMost(Duration.ofSeconds(10)).until(() -> notificationsFor(orderId) == 1);
        await().during(Duration.ofSeconds(1)).atMost(Duration.ofSeconds(3)).until(() -> notificationsFor(orderId) == 1);
        verify(emailSender, times(1)).send(argThat(email -> "duplicado@exemplo.com".equals(email.to())));
    }

    @Test
    void failingEventIsRetriedThenMovedToTheDeadLetterQueue() {
        var orderId = UUID.randomUUID();

        publish(event(UUID.randomUUID(), orderId, FAILING_RECIPIENT));

        // 1 entrega + 3 novas tentativas (500 ms, 1 s, 2 s), depois a DLQ.
        var deadLetter = rabbitTemplate.receive(MessagingTopology.ORDER_CREATED_DLQ, 15_000);
        assertThat(deadLetter).isNotNull();
        assertThat(new String(deadLetter.getBody(), StandardCharsets.UTF_8)).contains(orderId.toString());
        verify(emailSender, times(4)).send(argThat(email -> FAILING_RECIPIENT.equals(email.to())));
        assertThat(notificationsFor(orderId)).isZero();
    }

    @Test
    void malformedMessageEndsInTheDeadLetterQueue() {
        publish("{ isto não é json");

        var deadLetter = rabbitTemplate.receive(MessagingTopology.ORDER_CREATED_DLQ, 15_000);
        assertThat(deadLetter).isNotNull();
        assertThat(new String(deadLetter.getBody(), StandardCharsets.UTF_8)).contains("isto não é json");
    }
}
