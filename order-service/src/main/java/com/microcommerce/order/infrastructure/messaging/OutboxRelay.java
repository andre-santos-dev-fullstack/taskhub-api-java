package com.microcommerce.order.infrastructure.messaging;

import com.microcommerce.order.infrastructure.outbox.OutboxMessage;
import jakarta.persistence.EntityManager;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Date;
import java.util.List;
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
 */
@Component
@ConditionalOnProperty(name = "outbox.relay.enabled", havingValue = "true", matchIfMissing = true)
class OutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);

    private final EntityManager entityManager;
    private final TransactionTemplate transaction;
    private final RabbitTemplate rabbitTemplate;
    private final int batchSize;
    private final Duration confirmTimeout;

    /** Para registrar a queda e a volta do broker uma vez, e não a cada segundo. */
    private volatile boolean deliveryFailing;

    OutboxRelay(EntityManager entityManager, TransactionTemplate transaction, RabbitTemplate rabbitTemplate,
            @Value("${outbox.batch-size:50}") int batchSize,
            @Value("${outbox.confirm-timeout:5s}") Duration confirmTimeout) {
        this.entityManager = entityManager;
        this.transaction = transaction;
        this.rabbitTemplate = rabbitTemplate;
        this.batchSize = batchSize;
        this.confirmTimeout = confirmTimeout;
    }

    @Scheduled(fixedDelayString = "${outbox.poll-interval:1s}")
    void publishPending() {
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
                if (!publish(message, routingKey.get())) {
                    return;
                }
                entityManager.remove(message);
                log.info("Evento {} ({}) publicado em {}", message.getId(), message.getEventType(), routingKey.get());
            }
        });
    }

    private boolean publish(OutboxMessage outboxMessage, String routingKey) {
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
                return failed("o broker recusou o evento " + outboxMessage.getId() + ": " + confirm.getReason());
            }
            if (correlation.getReturned() != null) {
                return failed("nenhuma fila recebeu o evento " + outboxMessage.getId() + " (routing key " + routingKey + ")");
            }
        } catch (AmqpException e) {
            return failed("RabbitMQ indisponível: " + e.getMessage());
        } catch (TimeoutException e) {
            return failed("sem confirmação do broker em " + confirmTimeout.toMillis() + " ms");
        } catch (ExecutionException e) {
            return failed(e.getCause().getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }

        if (deliveryFailing) {
            deliveryFailing = false;
            log.info("Entrega de eventos ao RabbitMQ restabelecida");
        }
        return true;
    }

    private boolean failed(String reason) {
        if (!deliveryFailing) {
            deliveryFailing = true;
            log.warn("Eventos do outbox não entregues; nova tentativa a cada rodada: {}", reason);
        }
        return false;
    }
}
