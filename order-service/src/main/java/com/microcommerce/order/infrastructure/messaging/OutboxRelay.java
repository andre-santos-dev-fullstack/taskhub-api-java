package com.microcommerce.order.infrastructure.messaging;

import com.microcommerce.order.infrastructure.outbox.OutboxMessage;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import jakarta.persistence.EntityManager;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Entrega os eventos do outbox ao RabbitMQ, em segundo plano e em ordem de criação.
 *
 * <p>Uma linha só é apagada depois que o broker <b>confirma</b> a mensagem (publisher confirms) e a
 * encaminha a pelo menos uma fila ({@code mandatory}): mensagem sem fila de destino volta para o
 * Order e continua no outbox, em vez de se perder. No primeiro erro o lote para, e a próxima rodada
 * tenta de novo. Com o RabbitMQ fora do ar, os pedidos continuam sendo aceitos e os eventos esperam
 * aqui; o {@link OutboxBacklogHealthIndicator} sinaliza a demora.
 *
 * <p>A garantia é <b>pelo menos uma vez</b>: se o processo cair entre a confirmação e o commit, o
 * evento sai de novo. O consumidor é idempotente pelo {@code eventId}.
 *
 * <p>{@code FOR UPDATE SKIP LOCKED}: com mais de uma instância do Order, cada uma pega linhas
 * diferentes, sem entregar o mesmo evento duas vezes ao mesmo tempo.
 *
 * <p><b>Trace.</b> Cada entrega abre o span {@code outbox.relay} como filho do {@code traceparent}
 * gravado com o evento; a publicação (instrumentada pelo Spring AMQP) fica dentro dele e leva o
 * contexto ao Notification. O trace do pedido segue inteiro, do gateway ao e-mail.
 *
 * <p><b>Falhas seguidas</b> espaçam as tentativas (1 s, 2 s, 4 s... até 30 s): sem isso, uma queda de
 * 10 minutos do broker penduraria 600 spans de falha no trace do primeiro pedido parado.
 */
@Component
@ConditionalOnProperty(name = "outbox.relay.enabled", havingValue = "true", matchIfMissing = true)
class OutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);
    private static final Duration MAX_BACKOFF = Duration.ofSeconds(30);

    private final EntityManager entityManager;
    private final TransactionTemplate transaction;
    private final RabbitTemplate rabbitTemplate;
    private final Tracer tracer;
    private final Propagator propagator;
    private final MeterRegistry meters;
    private final int batchSize;
    private final Duration confirmTimeout;
    private final Duration pollInterval;

    /** Para registrar a queda e a volta do broker uma vez, e não a cada rodada. */
    private volatile boolean deliveryFailing;
    private volatile Duration backoff = Duration.ZERO;
    private volatile Instant nextAttemptAt = Instant.MIN;

    OutboxRelay(EntityManager entityManager, TransactionTemplate transaction, RabbitTemplate rabbitTemplate,
            Tracer tracer, Propagator propagator, MeterRegistry meters, JdbcTemplate jdbc,
            @Value("${outbox.batch-size:50}") int batchSize,
            @Value("${outbox.confirm-timeout:5s}") Duration confirmTimeout,
            @Value("${outbox.poll-interval:1s}") Duration pollInterval) {
        this.entityManager = entityManager;
        this.transaction = transaction;
        this.rabbitTemplate = rabbitTemplate;
        this.tracer = tracer;
        this.propagator = propagator;
        this.meters = meters;
        this.batchSize = batchSize;
        this.confirmTimeout = confirmTimeout;
        this.pollInterval = pollInterval;

        Gauge.builder("microcommerce.outbox.pending",
                        () -> jdbc.queryForObject("select count(*) from outbox_messages", Long.class))
                .description("Eventos no outbox ainda não entregues ao broker.")
                .register(meters);
    }

    @Scheduled(fixedDelayString = "${outbox.poll-interval:1s}")
    void publishPending() {
        if (Instant.now().isBefore(nextAttemptAt)) {
            return;
        }
        transaction.executeWithoutResult(status -> {
            @SuppressWarnings("unchecked")
            var batch = (List<OutboxMessage>) entityManager.createNativeQuery("""
                            select * from outbox_messages
                            order by created_at, id
                            limit :batchSize
                            for update skip locked
                            """, OutboxMessage.class)
                    .setParameter("batchSize", batchSize)
                    .getResultList();

            for (var message : batch) {
                var routingKey = MessagingTopology.routingKeyFor(message.getEventType());
                if (routingKey.isEmpty()) {
                    log.error("Evento {} de tipo desconhecido no outbox: {}", message.getId(), message.getEventType());
                    continue;
                }
                if (!publishInTrace(message, routingKey.get())) {
                    return;
                }
                entityManager.remove(message);
            }
        });
    }

    /** A entrega dentro de um span filho do trace que criou o evento. */
    private boolean publishInTrace(OutboxMessage message, String routingKey) {
        var builder = message.getTraceParent() == null
                ? tracer.spanBuilder()
                : propagator.extract(Map.of("traceparent", message.getTraceParent()), Map::get);
        var span = builder.name("outbox.relay")
                .tag("messaging.message.id", message.getId().toString())
                .tag("event.type", message.getEventType())
                .start();
        try (var ignored = tracer.withSpan(span)) {
            var delivered = publish(message, routingKey, span);
            if (delivered) {
                counter("microcommerce.events.published", "Eventos entregues ao broker.", message).increment();
                log.info("Evento {} ({}) publicado em {}", message.getId(), message.getEventType(), routingKey);
            } else {
                counter("microcommerce.events.publish.failures", "Tentativas de entrega que falharam.", message).increment();
            }
            return delivered;
        } finally {
            span.end();
        }
    }

    private boolean publish(OutboxMessage outboxMessage, String routingKey, Span span) {
        var properties = new MessageProperties();
        properties.setContentType(MessageProperties.CONTENT_TYPE_JSON);
        properties.setContentEncoding(StandardCharsets.UTF_8.name());
        properties.setMessageId(outboxMessage.getId().toString());
        properties.setType(outboxMessage.getEventType());
        properties.setTimestamp(Date.from(outboxMessage.getCreatedAt()));
        properties.setDeliveryMode(MessageDeliveryMode.PERSISTENT);
        var message = new Message(outboxMessage.getPayload().getBytes(StandardCharsets.UTF_8), properties);

        var correlation = new CorrelationData(outboxMessage.getId().toString());
        try {
            rabbitTemplate.send(MessagingTopology.ORDERS_EXCHANGE, routingKey, message, correlation);
            var confirm = correlation.getFuture().get(confirmTimeout.toMillis(), TimeUnit.MILLISECONDS);

            if (!confirm.isAck()) {
                return failed(span, "o broker recusou o evento " + outboxMessage.getId() + ": " + confirm.getReason());
            }
            if (correlation.getReturned() != null) {
                return failed(span, "nenhuma fila recebeu o evento " + outboxMessage.getId() + " (routing key " + routingKey + ")");
            }
        } catch (AmqpException e) {
            return failed(span, "RabbitMQ indisponível: " + e.getMessage());
        } catch (TimeoutException e) {
            return failed(span, "sem confirmação do broker em " + confirmTimeout.toMillis() + " ms");
        } catch (ExecutionException e) {
            return failed(span, e.getCause().getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }

        if (deliveryFailing) {
            deliveryFailing = false;
            log.info("Entrega de eventos ao RabbitMQ restabelecida");
        }
        backoff = Duration.ZERO;
        nextAttemptAt = Instant.MIN;
        return true;
    }

    private boolean failed(Span span, String reason) {
        span.error(new IllegalStateException(reason));
        if (!deliveryFailing) {
            deliveryFailing = true;
            log.warn("Eventos do outbox não entregues; novas tentativas com intervalo crescente: {}", reason);
        }
        backoff = backoff.isZero() ? pollInterval : min(backoff.multipliedBy(2), MAX_BACKOFF);
        nextAttemptAt = Instant.now().plus(backoff);
        return false;
    }

    private Counter counter(String name, String description, OutboxMessage message) {
        return Counter.builder(name)
                .description(description)
                .tag("event", message.getEventType())
                .register(meters);
    }

    private static Duration min(Duration a, Duration b) {
        return a.compareTo(b) <= 0 ? a : b;
    }
}
