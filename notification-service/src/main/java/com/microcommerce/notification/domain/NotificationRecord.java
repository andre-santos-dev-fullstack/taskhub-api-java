package com.microcommerce.notification.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** Notificação enviada. Exposta em {@code GET /api/notifications}, no mesmo formato da versão .NET. */
public record NotificationRecord(
        UUID eventId,
        UUID orderId,
        String recipient,
        String subject,
        BigDecimal totalAmount,
        UUID correlationId,
        Instant sentAt) {
}
