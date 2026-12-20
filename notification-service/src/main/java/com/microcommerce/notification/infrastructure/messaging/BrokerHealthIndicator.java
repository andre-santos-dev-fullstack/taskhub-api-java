package com.microcommerce.notification.infrastructure.messaging;

import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.boot.actuate.health.Status;
import org.springframework.stereotype.Component;

/**
 * Conexão com o RabbitMQ, no lugar do indicador padrão do Spring Boot (desligado no application.yml).
 * Broker fora vira {@code DEGRADED}, como o check do MassTransit na versão .NET. Consumir eventos é a
 * única função do Notification, então o broker está na readiness, e lá Degraded conta como não
 * pronto (503).
 */
@Component("rabbit")
class BrokerHealthIndicator implements HealthIndicator {

    static final Status DEGRADED = new Status("DEGRADED");

    private final RabbitTemplate rabbitTemplate;

    BrokerHealthIndicator(RabbitTemplate rabbitTemplate) {
        this.rabbitTemplate = rabbitTemplate;
    }

    @Override
    public Health health() {
        try {
            var version = rabbitTemplate.execute(channel ->
                    String.valueOf(channel.getConnection().getServerProperties().get("version")));
            return Health.up().withDetail("version", version).build();
        } catch (RuntimeException e) {
            return Health.status(DEGRADED).withException(e).build();
        }
    }
}
