package com.microcommerce.catalog.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

/**
 * Produto do catálogo. Protege as próprias regras (nome, descrição, preço e estoque) e lança
 * {@link DomainException} quando uma é violada.
 *
 * <p>O mapeamento JPA fica na própria entidade: separar um modelo de persistência só para manter as
 * anotações fora do domínio seria uma camada de cópia sem ganho num serviço deste tamanho. Os nomes
 * de coluna são os do schema compartilhado com o MicroCommerce .NET.
 */
@Entity
@Table(name = "products")
public class Product {

    public static final int NAME_MAX_LENGTH = 200;
    public static final int DESCRIPTION_MAX_LENGTH = 1000;

    @Id
    @Column(name = "id")
    private UUID id;

    @Column(name = "name", nullable = false, length = NAME_MAX_LENGTH)
    private String name;

    @Column(name = "description", length = DESCRIPTION_MAX_LENGTH)
    private String description;

    @Column(name = "price", nullable = false, precision = 18, scale = 2)
    private BigDecimal price;

    @Column(name = "stock_quantity", nullable = false)
    private int stockQuantity;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at")
    private Instant updatedAt;

    /** Usado pelo Hibernate. */
    protected Product() {
    }

    public static Product create(String name, String description, BigDecimal price, int stockQuantity) {
        var product = new Product();
        product.id = UUID.randomUUID();
        product.createdAt = now();
        product.setDetails(name, description, price);
        product.setStock(stockQuantity);
        return product;
    }

    public void update(String name, String description, BigDecimal price) {
        setDetails(name, description, price);
        updatedAt = now();
    }

    public void updateStock(int quantity) {
        setStock(quantity);
        updatedAt = now();
    }

    public boolean hasStock(int requestedQuantity) {
        if (requestedQuantity <= 0) {
            throw new DomainException("A quantidade solicitada deve ser maior que zero.");
        }
        return stockQuantity >= requestedQuantity;
    }

    private void setDetails(String name, String description, BigDecimal price) {
        if (name == null || name.isBlank()) {
            throw new DomainException("O nome do produto é obrigatório.");
        }
        if (name.length() > NAME_MAX_LENGTH) {
            throw new DomainException(
                    "O nome do produto deve ter no máximo " + NAME_MAX_LENGTH + " caracteres.");
        }
        if (description != null && description.length() > DESCRIPTION_MAX_LENGTH) {
            throw new DomainException(
                    "A descrição deve ter no máximo " + DESCRIPTION_MAX_LENGTH + " caracteres.");
        }
        if (price == null || price.signum() <= 0) {
            throw new DomainException("O preço deve ser maior que zero.");
        }

        this.name = name.trim();
        this.description = description == null || description.isBlank() ? null : description.trim();
        this.price = price;
    }

    private void setStock(int quantity) {
        if (quantity < 0) {
            throw new DomainException("O estoque não pode ser negativo.");
        }
        this.stockQuantity = quantity;
    }

    /** Microssegundos: a precisão do timestamptz. A resposta logo após gravar bate com a lida depois. */
    private static Instant now() {
        return Instant.now().truncatedTo(ChronoUnit.MICROS);
    }

    public UUID getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public String getDescription() {
        return description;
    }

    public BigDecimal getPrice() {
        return price;
    }

    public int getStockQuantity() {
        return stockQuantity;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
