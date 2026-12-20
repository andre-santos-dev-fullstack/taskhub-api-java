package com.microcommerce.order.application;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.DistributionSummary;
import io.micrometer.core.instrument.MeterRegistry;
import java.math.BigDecimal;
import org.springframework.stereotype.Component;

/**
 * Métricas de negócio do Order. Labels só com valores de um conjunto fixo e pequeno: nunca IDs de
 * pedido, produto ou cliente.
 */
@Component
public class OrderMetrics {

    /** Valores possíveis do label {@code reason} de pedidos recusados. */
    public static final class RejectionReasons {

        public static final String PRODUCT_NOT_FOUND = "product_not_found";
        public static final String INSUFFICIENT_STOCK = "insufficient_stock";
        public static final String CATALOG_UNAVAILABLE = "catalog_unavailable";

        private RejectionReasons() {
        }
    }

    private final MeterRegistry registry;
    private final Counter created;
    private final Counter cancelled;
    private final DistributionSummary amount;

    public OrderMetrics(MeterRegistry registry) {
        this.registry = registry;
        // "placed", e não "created": o Prometheus trata o sufixo _created como reservado (OpenMetrics) e
        // exporia microcommerce_orders_total.
        this.created = Counter.builder("microcommerce.orders.placed")
                .description("Pedidos registrados.")
                .register(registry);
        this.cancelled = Counter.builder("microcommerce.orders.cancelled")
                .description("Pedidos cancelados.")
                .register(registry);
        // Soma e contagem: no Prometheus, _sum dá o valor total dos pedidos e _count, a quantidade.
        this.amount = DistributionSummary.builder("microcommerce.orders.amount")
                .description("Valor dos pedidos registrados, em reais.")
                .register(registry);
    }

    public void orderCreated(BigDecimal totalAmount) {
        created.increment();
        amount.record(totalAmount.doubleValue());
    }

    public void orderCancelled() {
        cancelled.increment();
    }

    public void orderRejected(String reason) {
        Counter.builder("microcommerce.orders.rejected")
                .description("Pedidos recusados, por motivo.")
                .tag("reason", reason)
                .register(registry)
                .increment();
    }
}
