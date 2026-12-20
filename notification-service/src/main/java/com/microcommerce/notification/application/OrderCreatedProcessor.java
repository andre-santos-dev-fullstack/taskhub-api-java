package com.microcommerce.notification.application;

import com.microcommerce.contracts.orders.OrderCreated;
import com.microcommerce.notification.application.EmailSender.EmailMessage;
import com.microcommerce.notification.domain.NotificationRecord;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import java.math.BigDecimal;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Processa {@link OrderCreated}: envia a confirmação do pedido ao cliente e registra a notificação.
 *
 * <p>Idempotente: a entrega do broker é pelo menos uma vez, e o mesmo {@code eventId} entregue mais de
 * uma vez gera um único e-mail. Numa falha, a reserva do evento é liberada e a exceção segue para a
 * política de retry do listener.
 *
 * <p>Span próprio {@code notification.process}: o consumo da mensagem já é rastreado pelo Spring AMQP
 * (e continua o trace do pedido); este span fica dentro dele e isola o trabalho do serviço.
 */
@Service
public class OrderCreatedProcessor {

    private static final Logger log = LoggerFactory.getLogger(OrderCreatedProcessor.class);

    private static final DateTimeFormatter ORDER_DATE =
            DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm").withZone(ZoneOffset.UTC);

    private final NotificationStore store;
    private final EmailSender emailSender;
    private final NotificationMetrics metrics;
    private final ObservationRegistry observations;

    public OrderCreatedProcessor(NotificationStore store, EmailSender emailSender, NotificationMetrics metrics,
            ObservationRegistry observations) {
        this.store = store;
        this.emailSender = emailSender;
        this.metrics = metrics;
        this.observations = observations;
    }

    /** @param attempt tentativa atual (1 na primeira entrega), para os logs e o span */
    public void process(OrderCreated event, int attempt) {
        Observation.createNotStarted("notification.process", observations)
                .contextualName("notification.process")
                .highCardinalityKeyValue("messaging.message.id", String.valueOf(event.eventId()))
                .highCardinalityKeyValue("order.id", String.valueOf(event.orderId()))
                .highCardinalityKeyValue("correlation.id", String.valueOf(event.correlationId()))
                .highCardinalityKeyValue("notification.attempt", String.valueOf(attempt))
                .observe(() -> handle(event, attempt));
    }

    private void handle(OrderCreated event, int attempt) {
        var startedAt = System.nanoTime();
        metrics.eventConsumed();
        log.info("OrderCreated v{} recebido (tentativa {})", event.version(), attempt);

        if (!store.tryBeginProcessing(event.eventId())) {
            metrics.duplicateIgnored();
            log.info("Evento {} já processado; ignorado para não duplicar a notificação", event.eventId());
            return;
        }

        try {
            var email = buildEmail(event);
            emailSender.send(email);

            store.markAsSent(new NotificationRecord(
                    event.eventId(), event.orderId(), email.to(), email.subject(),
                    event.totalAmount(), event.correlationId(), Instant.now().truncatedTo(ChronoUnit.MICROS)));

            metrics.notificationSent(Duration.ofNanos(System.nanoTime() - startedAt));
            log.info("Notificação do pedido {} concluída", event.orderId());
        } catch (RuntimeException e) {
            store.releaseProcessing(event.eventId());
            metrics.notificationFailed(Duration.ofNanos(System.nanoTime() - startedAt));
            log.warn("Falha ao notificar o pedido {} (tentativa {})", event.orderId(), attempt, e);
            throw e;
        }
    }

    static EmailMessage buildEmail(OrderCreated event) {
        var shortId = event.orderId().toString().substring(0, 8);
        return new EmailMessage(
                event.customerEmail(),
                "Pedido " + shortId + " confirmado",
                "Recebemos seu pedido %s em %s (UTC), no valor de %s."
                        .formatted(event.orderId(), ORDER_DATE.format(event.orderDate()), brl(event.totalAmount())));
    }

    /**
     * "R$ 1.234,56", com espaço comum. O formato de moeda do Locale pt-BR do Java usa espaço não
     * separável, e o texto precisa ser o mesmo da versão .NET.
     */
    static String brl(BigDecimal amount) {
        var symbols = DecimalFormatSymbols.getInstance(Locale.ROOT);
        symbols.setGroupingSeparator('.');
        symbols.setDecimalSeparator(',');
        return "R$ " + new DecimalFormat("#,##0.00", symbols).format(amount);
    }
}
