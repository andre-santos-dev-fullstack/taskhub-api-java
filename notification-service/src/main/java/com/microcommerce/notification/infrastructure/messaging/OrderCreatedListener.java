package com.microcommerce.notification.infrastructure.messaging;

import com.microcommerce.contracts.orders.OrderCreated;
import com.microcommerce.notification.application.OrderCreatedProcessor;
import org.slf4j.MDC;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.retry.support.RetrySynchronizationManager;
import org.springframework.stereotype.Component;

/**
 * Consome {@link OrderCreated} da fila {@code notification.order-created}.
 *
 * <p>Política de erro (application.yml, {@code spring.rabbitmq.listener.simple.retry}): 3 novas
 * tentativas com intervalos de 500 ms, 1 s e 2 s, como na versão .NET. Esgotadas, a mensagem é
 * rejeitada sem voltar para a fila e o broker a move para a DLQ, de onde pode ser inspecionada e
 * reprocessada; nada se perde.
 */
@Component
class OrderCreatedListener {

    private final OrderCreatedProcessor processor;

    OrderCreatedListener(OrderCreatedProcessor processor) {
        this.processor = processor;
    }

    @RabbitListener(queues = MessagingTopology.ORDER_CREATED_QUEUE)
    void onOrderCreated(OrderCreated event) {
        // Os identificadores do evento em todas as linhas de log do processamento.
        try (var ignored = MDC.putCloseable("correlationId", String.valueOf(event.correlationId()));
                var ignoredEvent = MDC.putCloseable("eventId", String.valueOf(event.eventId()));
                var ignoredOrder = MDC.putCloseable("orderId", String.valueOf(event.orderId()))) {
            processor.process(event, currentAttempt());
        }
    }

    /** 1 na primeira entrega; o contexto de retry é o do interceptor do listener. */
    private static int currentAttempt() {
        var context = RetrySynchronizationManager.getContext();
        return context == null ? 1 : context.getRetryCount() + 1;
    }
}
