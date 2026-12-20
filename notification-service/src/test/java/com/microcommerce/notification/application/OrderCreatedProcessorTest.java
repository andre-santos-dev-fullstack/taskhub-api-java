package com.microcommerce.notification.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.microcommerce.contracts.orders.OrderCreated;
import com.microcommerce.notification.application.EmailSender.EmailMessage;
import com.microcommerce.notification.domain.NotificationRecord;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.observation.ObservationRegistry;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class OrderCreatedProcessorTest {

    private static final OrderCreated EVENT = new OrderCreated(
            UUID.fromString("aaaaaaaa-0000-0000-0000-000000000001"),
            UUID.fromString("186676af-1234-5678-9abc-def012345678"),
            "ana@exemplo.com",
            Instant.parse("2026-12-19T13:05:42.123456Z"),
            new BigDecimal("1234.56"),
            UUID.fromString("bfd9e746-0000-0000-0000-000000000001"));

    @Mock
    private NotificationStore store;

    @Mock
    private EmailSender emailSender;

    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();

    @Spy
    private NotificationMetrics metrics = new NotificationMetrics(meters);

    @Spy
    private ObservationRegistry observations = ObservationRegistry.create();

    @InjectMocks
    private OrderCreatedProcessor processor;

    @Test
    void sendsConfirmationAndRecordsNotification() {
        when(store.tryBeginProcessing(EVENT.eventId())).thenReturn(true);

        processor.process(EVENT, 1);

        var email = ArgumentCaptor.forClass(EmailMessage.class);
        verify(emailSender).send(email.capture());
        assertThat(email.getValue().to()).isEqualTo("ana@exemplo.com");
        assertThat(email.getValue().subject()).isEqualTo("Pedido 186676af confirmado");
        assertThat(email.getValue().body()).isEqualTo(
                "Recebemos seu pedido 186676af-1234-5678-9abc-def012345678 em 19/12/2026 13:05 (UTC), no valor de R$ 1.234,56.");

        var record = ArgumentCaptor.forClass(NotificationRecord.class);
        verify(store).markAsSent(record.capture());
        assertThat(record.getValue().eventId()).isEqualTo(EVENT.eventId());
        assertThat(record.getValue().orderId()).isEqualTo(EVENT.orderId());
        assertThat(record.getValue().recipient()).isEqualTo("ana@exemplo.com");
        assertThat(record.getValue().subject()).isEqualTo("Pedido 186676af confirmado");
        assertThat(record.getValue().totalAmount()).isEqualByComparingTo("1234.56");
        assertThat(record.getValue().correlationId()).isEqualTo(EVENT.correlationId());
        assertThat(record.getValue().sentAt()).isNotNull();
        assertThat(meters.get("microcommerce.notifications.sent").counter().count()).isEqualTo(1);
        assertThat(meters.get("microcommerce.notifications.processing").tag("outcome", "sent").timer().count()).isEqualTo(1);
        assertThat(meters.get("microcommerce.events.consumed").counter().count()).isEqualTo(1);
    }

    @Test
    void duplicateEventIsIgnored() {
        when(store.tryBeginProcessing(EVENT.eventId())).thenReturn(false);

        processor.process(EVENT, 2);

        verify(emailSender, never()).send(any());
        assertThat(meters.get("microcommerce.notifications.duplicates_ignored").counter().count()).isEqualTo(1);
        verify(store, never()).markAsSent(any());
    }

    @Test
    void failureReleasesTheEventAndRethrowsForRetry() {
        when(store.tryBeginProcessing(EVENT.eventId())).thenReturn(true);
        doThrow(new IllegalStateException("SMTP fora")).when(emailSender).send(any());

        assertThatThrownBy(() -> processor.process(EVENT, 1)).hasMessage("SMTP fora");

        verify(store).releaseProcessing(EVENT.eventId());
        verify(store, never()).markAsSent(any());
        assertThat(meters.get("microcommerce.notifications.failed").counter().count()).isEqualTo(1);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"0|R$ 0,00", "9.9|R$ 9,90", "1234.56|R$ 1.234,56", "1234567.8|R$ 1.234.567,80"})
    void formatsAmountsInReais(String amount, String expected) {
        assertThat(OrderCreatedProcessor.brl(new BigDecimal(amount))).isEqualTo(expected);
    }
}
