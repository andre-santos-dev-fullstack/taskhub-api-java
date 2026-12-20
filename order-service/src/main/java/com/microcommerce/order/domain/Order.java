package com.microcommerce.order.domain;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import org.hibernate.annotations.BatchSize;

/**
 * Pedido. Protege as próprias regras (e-mail válido, ao menos um item, produto sem repetição,
 * cancelamento único) e lança {@link DomainException} quando uma é violada.
 *
 * <p>Mapeamento JPA na própria entidade, nas colunas do schema compartilhado com o MicroCommerce .NET.
 */
@Entity
@Table(name = "orders")
public class Order {

    public static final int CUSTOMER_EMAIL_MAX_LENGTH = 254;

    /** Um "@" que não está nas pontas e nenhum espaço: a mesma tolerância do .NET. */
    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+$");

    @Id
    @Column(name = "id")
    private UUID id;

    @Column(name = "customer_email", nullable = false, length = CUSTOMER_EMAIL_MAX_LENGTH)
    private String customerEmail;

    @Convert(converter = OrderStatus.JpaConverter.class)
    @Column(name = "status", nullable = false, length = 20)
    private OrderStatus status;

    @Column(name = "total_amount", nullable = false, precision = 18, scale = 2)
    private BigDecimal totalAmount;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "cancelled_at")
    private Instant cancelledAt;

    // Na listagem, os itens de uma página inteira de pedidos são carregados em uma consulta só.
    @OneToMany(mappedBy = "order", cascade = CascadeType.ALL, orphanRemoval = true)
    @BatchSize(size = 100)
    private List<OrderItem> items = new ArrayList<>();

    /** Usado pelo Hibernate. */
    protected Order() {
    }

    public static Order create(String customerEmail, List<OrderLine> lines) {
        if (customerEmail == null || customerEmail.isBlank()
                || customerEmail.length() > CUSTOMER_EMAIL_MAX_LENGTH
                || !EMAIL.matcher(customerEmail.trim()).matches()) {
            throw new DomainException("O e-mail do cliente é inválido.");
        }
        if (lines == null || lines.isEmpty()) {
            throw new DomainException("O pedido deve ter pelo menos um item.");
        }
        var productIds = new HashSet<UUID>();
        if (!lines.stream().allMatch(line -> productIds.add(line.productId()))) {
            throw new DomainException("O pedido não pode repetir o mesmo produto em itens diferentes.");
        }

        var order = new Order();
        order.id = UUID.randomUUID();
        order.customerEmail = customerEmail.trim();
        order.status = OrderStatus.CREATED;
        order.createdAt = now();
        for (var line : lines) {
            order.items.add(new OrderItem(order, line.productId(), line.productName(), line.unitPrice(), line.quantity()));
        }
        order.totalAmount = order.items.stream()
                .map(OrderItem::getSubtotal)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        return order;
    }

    public void cancel() {
        if (status == OrderStatus.CANCELLED) {
            throw new DomainException("O pedido já está cancelado.");
        }
        status = OrderStatus.CANCELLED;
        cancelledAt = now();
    }

    /** Microssegundos: a precisão do timestamptz. A resposta logo após gravar bate com a lida depois. */
    private static Instant now() {
        return Instant.now().truncatedTo(ChronoUnit.MICROS);
    }

    public UUID getId() {
        return id;
    }

    public String getCustomerEmail() {
        return customerEmail;
    }

    public OrderStatus getStatus() {
        return status;
    }

    public BigDecimal getTotalAmount() {
        return totalAmount;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getCancelledAt() {
        return cancelledAt;
    }

    public List<OrderItem> getItems() {
        return Collections.unmodifiableList(items);
    }
}
