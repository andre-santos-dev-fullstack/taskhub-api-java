package com.microcommerce.observability.logging;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.pattern.ThrowableProxyConverter;
import ch.qos.logback.classic.spi.LoggingEvent;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

class JsonLogFormatterTest {

    private final ObjectMapper json = new ObjectMapper();
    private final JsonLogFormatter formatter;

    JsonLogFormatterTest() {
        var converter = new ThrowableProxyConverter();
        converter.start();
        formatter = new JsonLogFormatter(new MockEnvironment().withProperty("spring.application.name", "order-service"), converter);
    }

    private static LoggingEvent event(String message, Map<String, String> mdc, Throwable error) {
        var context = new LoggerContext();
        var event = new LoggingEvent("fqcn", context.getLogger("com.microcommerce.Test"), Level.INFO, message, error, null);
        event.setMDCPropertyMap(mdc);
        return event;
    }

    @Test
    void writesTheRequiredFieldsInSnakeCase() throws Exception {
        var line = formatter.format(event("Pedido registrado", Map.of(
                "traceId", "4bf92f3577b34da6a3ce929d0e0e4736",
                "spanId", "00f067aa0ba902b7",
                "correlationId", "11111111-1111-1111-1111-111111111111"), null));

        assertThat(line).endsWith("\n").doesNotContain("\n{");
        var fields = json.readTree(line);
        assertThat(fields.get("timestamp").asText()).endsWith("Z");
        assertThat(fields.get("level").asText()).isEqualTo("INFO");
        assertThat(fields.get("service_name").asText()).isEqualTo("order-service");
        assertThat(fields.get("logger").asText()).isEqualTo("com.microcommerce.Test");
        assertThat(fields.get("message").asText()).isEqualTo("Pedido registrado");
        assertThat(fields.get("trace_id").asText()).isEqualTo("4bf92f3577b34da6a3ce929d0e0e4736");
        assertThat(fields.get("span_id").asText()).isEqualTo("00f067aa0ba902b7");
        assertThat(fields.get("correlation_id").asText()).isEqualTo("11111111-1111-1111-1111-111111111111");
    }

    @Test
    void omitsMissingContextAndIncludesExceptions() throws Exception {
        var fields = json.readTree(formatter.format(event("Falha", Map.of(), new IllegalStateException("SMTP fora"))));

        assertThat(fields.has("trace_id")).isFalse();
        assertThat(fields.has("correlation_id")).isFalse();
        assertThat(fields.get("exception").asText()).contains("IllegalStateException: SMTP fora");
    }

    @Test
    void includesEventIdentifiersFromTheConsumer() throws Exception {
        var fields = json.readTree(formatter.format(event("OrderCreated recebido",
                Map.of("eventId", "e-1", "orderId", "o-1"), null)));

        assertThat(fields.get("event_id").asText()).isEqualTo("e-1");
        assertThat(fields.get("order_id").asText()).isEqualTo("o-1");
    }
}
