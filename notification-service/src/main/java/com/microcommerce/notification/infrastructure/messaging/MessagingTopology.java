package com.microcommerce.notification.infrastructure.messaging;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.ExchangeBuilder;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Topologia do lado de quem consome, declarada pelo RabbitAdmin na conexão (idempotente):
 * <pre>
 *   microcommerce.orders (topic) --order.created--> notification.order-created
 *                                                        | rejeitada depois das novas tentativas
 *                                                        v
 *   microcommerce.orders.dlx (direct) --notification.order-created--> notification.order-created.dlq
 * </pre>
 * O exchange de pedidos é do Order; declará-lo aqui também (com os mesmos argumentos) permite que o
 * Notification suba primeiro. Ver docs/messaging.md.
 */
@Configuration(proxyBeanMethods = false)
public class MessagingTopology {

    public static final String ORDERS_EXCHANGE = "microcommerce.orders";
    public static final String ORDER_CREATED_ROUTING_KEY = "order.created";

    public static final String ORDER_CREATED_QUEUE = "notification.order-created";

    public static final String DEAD_LETTER_EXCHANGE = "microcommerce.orders.dlx";
    public static final String ORDER_CREATED_DLQ = "notification.order-created.dlq";

    @Bean
    TopicExchange ordersExchange() {
        return ExchangeBuilder.topicExchange(ORDERS_EXCHANGE).durable(true).build();
    }

    @Bean
    DirectExchange deadLetterExchange() {
        return ExchangeBuilder.directExchange(DEAD_LETTER_EXCHANGE).durable(true).build();
    }

    /** Mensagem rejeitada (sem reenfileirar) vai para a DLX, com a routing key da própria fila. */
    @Bean
    Queue orderCreatedQueue() {
        return QueueBuilder.durable(ORDER_CREATED_QUEUE)
                .deadLetterExchange(DEAD_LETTER_EXCHANGE)
                .deadLetterRoutingKey(ORDER_CREATED_QUEUE)
                .build();
    }

    /** Onde ficam as mensagens que esgotaram as tentativas, para inspeção e reprocessamento. */
    @Bean
    Queue orderCreatedDeadLetterQueue() {
        return QueueBuilder.durable(ORDER_CREATED_DLQ).build();
    }

    @Bean
    Binding orderCreatedBinding(Queue orderCreatedQueue, TopicExchange ordersExchange) {
        return BindingBuilder.bind(orderCreatedQueue).to(ordersExchange).with(ORDER_CREATED_ROUTING_KEY);
    }

    @Bean
    Binding orderCreatedDeadLetterBinding(Queue orderCreatedDeadLetterQueue, DirectExchange deadLetterExchange) {
        return BindingBuilder.bind(orderCreatedDeadLetterQueue).to(deadLetterExchange).with(ORDER_CREATED_QUEUE);
    }

    /**
     * JSON do contrato. O tipo vem do parâmetro do listener, não de um header com nome de classe Java:
     * a mensagem continua sendo só o contrato.
     */
    @Bean
    MessageConverter messageConverter(ObjectMapper objectMapper) {
        var converter = new Jackson2JsonMessageConverter(objectMapper);
        converter.setAlwaysConvertToInferredType(true);
        return converter;
    }
}
