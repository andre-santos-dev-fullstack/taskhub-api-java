package com.microcommerce.order.application.catalog;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;

/**
 * Porta de acesso ao Catalog Service. A aplicação depende desta abstração; a implementação HTTP, com
 * timeout, retry e circuit breaker, fica na infraestrutura.
 */
public interface CatalogClient {

    /**
     * O produto, ou vazio se ele não existir no catálogo.
     *
     * @throws CatalogUnavailableException Catalog fora do ar ou respondendo com erro
     */
    Optional<CatalogProduct> getProduct(UUID productId);

    /**
     * A disponibilidade, ou vazio se o produto não existir no catálogo.
     *
     * @throws CatalogUnavailableException Catalog fora do ar ou respondendo com erro
     */
    Optional<CatalogAvailability> checkAvailability(UUID productId, int quantity);

    /** Visão do Order sobre um produto: só os campos de que ele precisa. */
    record CatalogProduct(UUID id, String name, BigDecimal price) {
    }

    record CatalogAvailability(UUID productId, int requestedQuantity, int availableQuantity, boolean isAvailable) {
    }
}
