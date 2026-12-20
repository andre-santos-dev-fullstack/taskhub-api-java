package com.microcommerce.order.domain;

import java.math.BigDecimal;
import java.util.UUID;

/** Linha já validada contra o catálogo, usada para montar o pedido. Nome e preço vêm do Catalog. */
public record OrderLine(UUID productId, String productName, BigDecimal unitPrice, int quantity) {
}
