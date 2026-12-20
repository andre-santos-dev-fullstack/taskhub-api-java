package com.microcommerce.order.infrastructure.outbox;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.microcommerce.order.application.EventOutbox;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import jakarta.persistence.EntityManager;
import java.util.HashMap;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Grava o evento em {@code outbox_messages}, na transação de quem chama (MANDATORY: sem transação,
 * falha em vez de gravar sozinho, o que desfaria a garantia do outbox). O payload é o JSON do contrato.
 *
 * <p>Guarda também o contexto de trace corrente (W3C {@code traceparent}): o publicador roda depois,
 * em segundo plano, e o usa para que a publicação e o consumo continuem o trace do pedido.
 */
@Component
class JpaEventOutbox implements EventOutbox {

    private static final String TRACEPARENT = "traceparent";

    private final EntityManager entityManager;
    private final ObjectMapper objectMapper;
    private final Tracer tracer;
    private final Propagator propagator;

    JpaEventOutbox(EntityManager entityManager, ObjectMapper objectMapper, Tracer tracer, Propagator propagator) {
        this.entityManager = entityManager;
        this.objectMapper = objectMapper;
        this.tracer = tracer;
        this.propagator = propagator;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void add(Object integrationEvent) {
        try {
            var payload = objectMapper.writeValueAsString(integrationEvent);
            entityManager.persist(new OutboxMessage(integrationEvent.getClass().getSimpleName(), payload, currentTraceParent()));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Evento não serializável: " + integrationEvent.getClass().getName(), e);
        }
    }

    private String currentTraceParent() {
        var span = tracer.currentSpan();
        if (span == null) {
            return null;
        }
        var carrier = new HashMap<String, String>();
        propagator.inject(span.context(), carrier, HashMap::put);
        return carrier.get(TRACEPARENT);
    }
}
