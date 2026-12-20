package com.microcommerce.contracts.orders;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Evento de integração publicado pelo Order Service quando um pedido é registrado.
 *
 * <p>Contrato público entre serviços: evolua apenas adicionando campos opcionais. Mudanças
 * incompatíveis exigem um novo contrato (ou nova versão) publicado em paralelo até os consumidores
 * migrarem.
 *
 * @param eventId       identificador único do evento; usado pelos consumidores para idempotência
 * @param orderId       pedido que originou o evento
 * @param customerEmail e-mail do cliente para notificação
 * @param orderDate     data de criação do pedido (UTC)
 * @param totalAmount   valor total do pedido
 * @param correlationId identificador que acompanha a requisição original entre os serviços
 * @param version       versão do contrato
 */
public record OrderCreated(
        UUID eventId,
        UUID orderId,
        String customerEmail,
        Instant orderDate,
        BigDecimal totalAmount,
        UUID correlationId,
        int version) {

    public static final int CURRENT_VERSION = 1;

    public OrderCreated(UUID eventId, UUID orderId, String customerEmail, Instant orderDate,
            BigDecimal totalAmount, UUID correlationId) {
        this(eventId, orderId, customerEmail, orderDate, totalAmount, correlationId, CURRENT_VERSION);
    }
}
