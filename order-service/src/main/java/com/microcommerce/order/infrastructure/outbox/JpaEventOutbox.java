package com.microcommerce.order.infrastructure.outbox;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.microcommerce.order.application.EventOutbox;
import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Grava o evento em {@code outbox_messages}, na transação de quem chama (MANDATORY: sem transação,
 * falha em vez de gravar sozinho, o que desfaria a garantia do outbox). O payload é o JSON do contrato.
 */
@Component
class JpaEventOutbox implements EventOutbox {

    private final EntityManager entityManager;
    private final ObjectMapper objectMapper;

    JpaEventOutbox(EntityManager entityManager, ObjectMapper objectMapper) {
        this.entityManager = entityManager;
        this.objectMapper = objectMapper;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void add(Object integrationEvent) {
        try {
            var payload = objectMapper.writeValueAsString(integrationEvent);
            entityManager.persist(new OutboxMessage(integrationEvent.getClass().getSimpleName(), payload));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Evento não serializável: " + integrationEvent.getClass().getName(), e);
        }
    }
}
