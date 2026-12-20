package com.microcommerce.notification.application;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Duration;
import org.springframework.stereotype.Component;

/**
 * Métricas de negócio do Notification. O consumo no nível do broker (mensagens recebidas, tempo do
 * listener) vem da instrumentação do Spring AMQP; aqui fica o resultado do processamento. Sem labels
 * com IDs.
 */
@Component
public class NotificationMetrics {

    private final Counter consumed;
    private final Counter sent;
    private final Counter failed;
    private final Counter duplicatesIgnored;
    private final Timer sentDuration;
    private final Timer failedDuration;

    public NotificationMetrics(MeterRegistry registry) {
        this.consumed = Counter.builder("microcommerce.events.consumed")
                .description("Eventos recebidos pelo consumidor (cada nova tentativa conta).")
                .tag("event", "OrderCreated")
                .register(registry);
        this.sent = Counter.builder("microcommerce.notifications.sent")
                .description("Notificações enviadas.")
                .register(registry);
        this.failed = Counter.builder("microcommerce.notifications.failed")
                .description("Tentativas de notificação que falharam (cada nova tentativa conta).")
                .register(registry);
        this.duplicatesIgnored = Counter.builder("microcommerce.notifications.duplicates_ignored")
                .description("Eventos repetidos ignorados pela idempotência.")
                .register(registry);
        this.sentDuration = processingTimer(registry, "sent");
        this.failedDuration = processingTimer(registry, "failed");
    }

    private static Timer processingTimer(MeterRegistry registry, String outcome) {
        return Timer.builder("microcommerce.notifications.processing")
                .description("Tempo de processamento de um evento OrderCreated.")
                .tag("outcome", outcome)
                .publishPercentileHistogram()
                .register(registry);
    }

    public void eventConsumed() {
        consumed.increment();
    }

    public void notificationSent(Duration duration) {
        sent.increment();
        sentDuration.record(duration);
    }

    public void notificationFailed(Duration duration) {
        failed.increment();
        failedDuration.record(duration);
    }

    public void duplicateIgnored() {
        duplicatesIgnored.increment();
    }
}
