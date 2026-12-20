package com.microcommerce.notification.application;

import com.microcommerce.notification.domain.NotificationRecord;
import java.util.List;
import java.util.UUID;

/**
 * Registro das notificações processadas. Também garante a idempotência do consumidor: um mesmo
 * {@code eventId} só é processado uma vez.
 */
public interface NotificationStore {

    /** Reserva o evento para processamento. {@code false} se ele já foi (ou está sendo) processado. */
    boolean tryBeginProcessing(UUID eventId);

    /** Marca o evento como concluído, registrando a notificação enviada. */
    void markAsSent(NotificationRecord record);

    /** Libera a reserva após uma falha, para que uma nova tentativa possa processar o evento. */
    void releaseProcessing(UUID eventId);

    /** As mais recentes primeiro. */
    List<NotificationRecord> getRecent(int count);
}
