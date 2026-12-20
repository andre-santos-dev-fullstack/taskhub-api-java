package com.microcommerce.order.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.util.UUID;

/**
 * Item do pedido. Guarda um snapshot do nome e do preço no momento da compra: alterações posteriores
 * no catálogo não mudam pedidos já registrados. Só é criado pelo {@link Order}.
 */
@Entity
@Table(name = "order_items")
public class OrderItem {

    @Id
    @Column(name = "id")
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "order_id", nullable = false)
    private Order order;

    @Column(name = "product_id", nullable = false)
    private UUID productId;

    @Column(name = "product_name", nullable = false, length = 200)
    private String productName;

    @Column(name = "unit_price", nullable = false, precision = 18, scale = 2)
    private BigDecimal unitPrice;

    @Column(name = "quantity", nullable = false)
    private int quantity;

    /** Usado pelo Hibernate. */
    protected OrderItem() {
    }

    OrderItem(Order order, UUID productId, String productName, BigDecimal unitPrice, int quantity) {
        if (productId == null || productId.equals(new UUID(0, 0))) {
            throw new DomainException("O produto do item é obrigatório.");
        }
        if (productName == null || productName.isBlank()) {
            throw new DomainException("O nome do produto do item é obrigatório.");
        }
        if (unitPrice == null || unitPrice.signum() <= 0) {
            throw new DomainException("O preço unitário deve ser maior que zero.");
        }
        if (quantity <= 0) {
            throw new DomainException("A quantidade do item deve ser maior que zero.");
        }

        this.id = UUID.randomUUID();
        this.order = order;
        this.productId = productId;
        this.productName = productName;
        this.unitPrice = unitPrice;
        this.quantity = quantity;
    }

    /** Calculado, não gravado: preço unitário × quantidade. */
    public BigDecimal getSubtotal() {
        return unitPrice.multiply(BigDecimal.valueOf(quantity));
    }

    public UUID getId() {
        return id;
    }

    public UUID getProductId() {
        return productId;
    }

    public String getProductName() {
        return productName;
    }

    public BigDecimal getUnitPrice() {
        return unitPrice;
    }

    public int getQuantity() {
        return quantity;
    }
}
