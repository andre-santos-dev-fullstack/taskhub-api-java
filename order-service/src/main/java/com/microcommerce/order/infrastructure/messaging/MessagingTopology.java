package com.microcommerce.order.infrastructure.messaging;

import java.util.Map;
import java.util.Optional;
import org.springframework.amqp.core.ExchangeBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Topologia do lado de quem publica: só o exchange. Filas são de quem consome; o Order não sabe quem
 * escuta os eventos dele. Ver docs/messaging.md.
 */
@Configuration(proxyBeanMethods = false)
public class MessagingTopology {

    /** Exchange dos eventos de pedidos. Topic: cada consumidor escolhe os eventos pela routing key. */
    public static final String ORDERS_EXCHANGE = "microcommerce.orders";

    public static final String ORDER_CREATED_ROUTING_KEY = "order.created";

    /** Tipo do evento no outbox (nome do contrato) → routing key no exchange de pedidos. */
    private static final Map<String, String> ROUTING_KEYS = Map.of("OrderCreated", ORDER_CREATED_ROUTING_KEY);

    static Optional<String> routingKeyFor(String eventType) {
        return Optional.ofNullable(ROUTING_KEYS.get(eventType));
    }

    /** Declarado pelo RabbitAdmin na primeira conexão; durável, sobrevive a um restart do broker. */
    @Bean
    TopicExchange ordersExchange() {
        return ExchangeBuilder.topicExchange(ORDERS_EXCHANGE).durable(true).build();
    }
}
