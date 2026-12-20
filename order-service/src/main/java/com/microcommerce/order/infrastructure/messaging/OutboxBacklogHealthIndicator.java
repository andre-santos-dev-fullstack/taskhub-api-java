package com.microcommerce.order.infrastructure.messaging;

import java.time.Duration;
import java.time.Instant;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.boot.actuate.health.Status;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Sinaliza eventos represados no outbox: gravados há mais de {@code outbox.max-delivery-delay} e ainda
 * não entregues ao broker (os entregues são apagados da tabela).
 *
 * <p>É o sinal de entrega do Order: detecta qualquer falha de entrega, não só a queda do RabbitMQ.
 * Responde {@code DEGRADED} e fica fora da readiness: com eventos represados, o Order continua
 * aceitando pedidos. Aparece no {@code /health} geral, que o front consulta para acompanhar o pedido.
 */
@Component("orderOutbox")
class OutboxBacklogHealthIndicator implements HealthIndicator {

    static final Status DEGRADED = new Status("DEGRADED");

    private final JdbcTemplate jdbc;
    private final Duration maxDeliveryDelay;

    OutboxBacklogHealthIndicator(JdbcTemplate jdbc, @Value("${outbox.max-delivery-delay:30s}") Duration maxDeliveryDelay) {
        this.jdbc = jdbc;
        this.maxDeliveryDelay = maxDeliveryDelay;
    }

    @Override
    public Health health() {
        var limit = java.sql.Timestamp.from(Instant.now().minus(maxDeliveryDelay));
        var pending = jdbc.queryForObject("select count(*) from outbox_messages where created_at < ?", Long.class, limit);

        return pending == null || pending == 0
                ? Health.up().build()
                : Health.status(DEGRADED)
                        .withDetail("pendingEvents", pending)
                        .withDetail("olderThanSeconds", maxDeliveryDelay.toSeconds())
                        .build();
    }
}
