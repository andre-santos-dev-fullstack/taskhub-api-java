package com.microcommerce.observability.logging;

import ch.qos.logback.classic.pattern.ThrowableProxyConverter;
import ch.qos.logback.classic.spi.ILoggingEvent;
import org.springframework.boot.json.JsonWriter;
import org.springframework.boot.logging.structured.StructuredLogFormatter;
import org.springframework.core.env.Environment;

/**
 * Uma linha JSON por log, no console de cada serviço:
 *
 * <pre>
 * {"timestamp":"...","level":"INFO","service_name":"order-service","logger":"...","thread":"...",
 *  "message":"Pedido ... registrado","trace_id":"...","span_id":"...","correlation_id":"..."}
 * </pre>
 *
 * <p>{@code trace_id} e {@code span_id} vêm do MDC que o Micrometer Tracing preenche;
 * {@code correlation_id}, {@code event_id} e {@code order_id}, do MDC dos próprios serviços. Campos
 * ausentes não aparecem. Ativado por {@code logging.structured.format.console} com o nome desta classe.
 */
public class JsonLogFormatter implements StructuredLogFormatter<ILoggingEvent> {

    private final JsonWriter<ILoggingEvent> writer;

    public JsonLogFormatter(Environment environment, ThrowableProxyConverter throwableProxyConverter) {
        var serviceName = environment.getProperty("spring.application.name", "unknown");

        this.writer = JsonWriter.<ILoggingEvent>of(members -> {
            members.add("timestamp", event -> event.getInstant().toString());
            members.add("level", event -> event.getLevel().toString());
            members.add("service_name", serviceName);
            members.add("logger", ILoggingEvent::getLoggerName);
            members.add("thread", ILoggingEvent::getThreadName);
            members.add("message", ILoggingEvent::getFormattedMessage);
            members.add("trace_id", event -> mdc(event, "traceId")).whenHasLength();
            members.add("span_id", event -> mdc(event, "spanId")).whenHasLength();
            members.add("correlation_id", event -> mdc(event, "correlationId")).whenHasLength();
            members.add("event_id", event -> mdc(event, "eventId")).whenHasLength();
            members.add("order_id", event -> mdc(event, "orderId")).whenHasLength();
            members.add("exception", event -> event.getThrowableProxy() == null
                    ? null
                    : throwableProxyConverter.convert(event)).whenHasLength();
        }).withNewLineAtEnd();
    }

    @Override
    public String format(ILoggingEvent event) {
        return writer.writeToString(event);
    }

    private static String mdc(ILoggingEvent event, String key) {
        return event.getMDCPropertyMap().get(key);
    }
}
