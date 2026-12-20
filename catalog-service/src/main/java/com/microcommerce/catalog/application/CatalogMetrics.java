package com.microcommerce.catalog.application;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

/** Métricas de negócio do Catalog. Sem labels com IDs de produto. */
@Component
public class CatalogMetrics {

    private final Counter productsCreated;

    // "registered", e não "created": o Prometheus trata o sufixo _created como reservado (OpenMetrics) e
    // exporia microcommerce_products_total.
    public CatalogMetrics(MeterRegistry registry) {
        this.productsCreated = Counter.builder("microcommerce.products.registered")
                .description("Produtos cadastrados.")
                .register(registry);
    }

    public void productCreated() {
        productsCreated.increment();
    }
}
