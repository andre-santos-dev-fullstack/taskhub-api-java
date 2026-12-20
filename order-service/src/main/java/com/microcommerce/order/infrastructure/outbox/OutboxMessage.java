package com.microcommerce.order.infrastructure.outbox;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** Evento ainda não entregue ao broker. A linha é apagada quando a entrega é confirmada. */
@Entity
@Table(name = "outbox_messages")
public class OutboxMessage {

    @Id
    @Column(name = "id")
    private UUID id;

    @Column(name = "event_type", nullable = false, length = 200)
    private String eventType;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "payload", nullable = false, columnDefinition = "jsonb")
    private String payload;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    /** W3C traceparent da requisição que gravou o evento; nulo sem trace ativo. */
    @Column(name = "trace_parent", length = 55)
    private String traceParent;

    /** Usado pelo Hibernate. */
    protected OutboxMessage() {
    }

    OutboxMessage(String eventType, String payload, String traceParent) {
        this.id = UUID.randomUUID();
        this.eventType = eventType;
        this.payload = payload;
        this.traceParent = traceParent;
        this.createdAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
    }

    public UUID getId() {
        return id;
    }

    public String getEventType() {
        return eventType;
    }

    public String getPayload() {
        return payload;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public String getTraceParent() {
        return traceParent;
    }
}
