package com.microcommerce.notification.infrastructure.store;

import com.microcommerce.notification.application.NotificationStore;
import com.microcommerce.notification.domain.NotificationRecord;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/**
 * Implementação em memória, suficiente para esta versão sem banco de dados, como na versão .NET.
 *
 * <p>Limitação conhecida: o registro é por instância e se perde ao reiniciar o serviço. Com várias
 * réplicas, a idempotência precisaria de um armazenamento compartilhado (um banco do próprio serviço).
 */
@Component
class InMemoryNotificationStore implements NotificationStore {

    /** Valor de um evento reservado, ainda em processamento. */
    private static final Object PROCESSING = new Object();

    /** eventId → PROCESSING ou o NotificationRecord enviado. */
    private final ConcurrentHashMap<UUID, Object> events = new ConcurrentHashMap<>();

    @Override
    public boolean tryBeginProcessing(UUID eventId) {
        return events.putIfAbsent(eventId, PROCESSING) == null;
    }

    @Override
    public void markAsSent(NotificationRecord record) {
        events.put(record.eventId(), record);
    }

    @Override
    public void releaseProcessing(UUID eventId) {
        events.remove(eventId, PROCESSING);
    }

    @Override
    public List<NotificationRecord> getRecent(int count) {
        return events.values().stream()
                .filter(NotificationRecord.class::isInstance)
                .map(NotificationRecord.class::cast)
                .sorted(Comparator.comparing(NotificationRecord::sentAt).reversed())
                .limit(count)
                .toList();
    }
}
