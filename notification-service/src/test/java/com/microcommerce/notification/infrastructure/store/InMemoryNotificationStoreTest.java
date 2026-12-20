package com.microcommerce.notification.infrastructure.store;

import static org.assertj.core.api.Assertions.assertThat;

import com.microcommerce.notification.domain.NotificationRecord;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class InMemoryNotificationStoreTest {

    private final InMemoryNotificationStore store = new InMemoryNotificationStore();

    private static NotificationRecord sent(UUID eventId, Instant sentAt) {
        return new NotificationRecord(eventId, UUID.randomUUID(), "ana@exemplo.com", "Pedido confirmado",
                BigDecimal.TEN, UUID.randomUUID(), sentAt);
    }

    @Test
    void eventIsProcessedOnlyOnce() {
        var eventId = UUID.randomUUID();

        assertThat(store.tryBeginProcessing(eventId)).isTrue();
        assertThat(store.tryBeginProcessing(eventId)).as("em processamento").isFalse();

        store.markAsSent(sent(eventId, Instant.now()));
        assertThat(store.tryBeginProcessing(eventId)).as("já enviado").isFalse();
    }

    @Test
    void releasedEventCanBeProcessedAgain() {
        var eventId = UUID.randomUUID();
        store.tryBeginProcessing(eventId);

        store.releaseProcessing(eventId);

        assertThat(store.tryBeginProcessing(eventId)).isTrue();
    }

    @Test
    void releaseDoesNotUndoASentNotification() {
        var eventId = UUID.randomUUID();
        store.tryBeginProcessing(eventId);
        store.markAsSent(sent(eventId, Instant.now()));

        store.releaseProcessing(eventId);

        assertThat(store.tryBeginProcessing(eventId)).isFalse();
        assertThat(store.getRecent(10)).hasSize(1);
    }

    @Test
    void recentListsOnlySentNotificationsNewestFirst() {
        var older = sent(UUID.randomUUID(), Instant.parse("2026-12-19T10:00:00Z"));
        var newer = sent(UUID.randomUUID(), Instant.parse("2026-12-19T11:00:00Z"));
        store.tryBeginProcessing(UUID.randomUUID()); // em processamento: não aparece
        store.markAsSent(older);
        store.markAsSent(newer);

        assertThat(store.getRecent(10)).containsExactly(newer, older);
        assertThat(store.getRecent(1)).containsExactly(newer);
    }
}
