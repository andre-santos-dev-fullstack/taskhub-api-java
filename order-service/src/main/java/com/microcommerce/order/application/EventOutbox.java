package com.microcommerce.order.application;

/**
 * Transactional Outbox: registra um evento de integração na transação corrente. Ele só sai para o
 * broker depois do commit, entregue em segundo plano; se a transação for desfeita, o evento também é.
 * Assim, gravar o pedido e publicar o evento não viram duas escritas independentes (dual write).
 */
public interface EventOutbox {

    /** Exige uma transação ativa. */
    void add(Object integrationEvent);
}
