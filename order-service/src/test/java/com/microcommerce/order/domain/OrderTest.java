package com.microcommerce.order.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class OrderTest {

    private static OrderLine line(String price, int quantity) {
        return new OrderLine(UUID.randomUUID(), "Teclado", new BigDecimal(price), quantity);
    }

    @Test
    void createCalculatesTotalFromSubtotals() {
        var order = Order.create("  ana@exemplo.com  ", List.of(line("349.90", 2), line("10.05", 3)));

        assertThat(order.getId()).isNotNull();
        assertThat(order.getCustomerEmail()).isEqualTo("ana@exemplo.com");
        assertThat(order.getStatus()).isEqualTo(OrderStatus.CREATED);
        assertThat(order.getCreatedAt()).isNotNull();
        assertThat(order.getCancelledAt()).isNull();
        assertThat(order.getItems()).hasSize(2);
        assertThat(order.getItems().get(0).getSubtotal()).isEqualByComparingTo("699.80");
        assertThat(order.getItems().get(1).getSubtotal()).isEqualByComparingTo("30.15");
        assertThat(order.getTotalAmount()).isEqualByComparingTo("729.95");
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   ", "ana", "ana@", "@exemplo.com", "ana @exemplo.com", "a@b@c"})
    void customerEmailMustBeValid(String email) {
        assertThatThrownBy(() -> Order.create(email, List.of(line("10", 1))))
                .isInstanceOf(DomainException.class)
                .hasMessage("O e-mail do cliente é inválido.");
    }

    @Test
    void customerEmailHasMaximumLength() {
        var email = "a".repeat(250) + "@b.co";
        assertThatThrownBy(() -> Order.create(email, List.of(line("10", 1))))
                .isInstanceOf(DomainException.class);
    }

    @Test
    void orderNeedsAtLeastOneItem() {
        assertThatThrownBy(() -> Order.create("ana@exemplo.com", List.of()))
                .isInstanceOf(DomainException.class)
                .hasMessage("O pedido deve ter pelo menos um item.");
    }

    @Test
    void sameProductCannotRepeatInDifferentLines() {
        var productId = UUID.randomUUID();
        var lines = List.of(
                new OrderLine(productId, "Teclado", BigDecimal.TEN, 1),
                new OrderLine(productId, "Teclado", BigDecimal.TEN, 2));

        assertThatThrownBy(() -> Order.create("ana@exemplo.com", lines))
                .isInstanceOf(DomainException.class)
                .hasMessage("O pedido não pode repetir o mesmo produto em itens diferentes.");
    }

    @Test
    void itemsValidateTheirOwnRules() {
        assertThatThrownBy(() -> Order.create("ana@exemplo.com", List.of(line("0", 1))))
                .isInstanceOf(DomainException.class)
                .hasMessage("O preço unitário deve ser maior que zero.");
        assertThatThrownBy(() -> Order.create("ana@exemplo.com", List.of(line("10", 0))))
                .isInstanceOf(DomainException.class)
                .hasMessage("A quantidade do item deve ser maior que zero.");
        assertThatThrownBy(() -> Order.create("ana@exemplo.com",
                List.of(new OrderLine(new UUID(0, 0), "Teclado", BigDecimal.TEN, 1))))
                .isInstanceOf(DomainException.class)
                .hasMessage("O produto do item é obrigatório.");
    }

    @Test
    void cancelOnlyOnce() {
        var order = Order.create("ana@exemplo.com", List.of(line("10", 1)));

        order.cancel();

        assertThat(order.getStatus()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(order.getCancelledAt()).isNotNull();
        assertThatThrownBy(order::cancel)
                .isInstanceOf(DomainException.class)
                .hasMessage("O pedido já está cancelado.");
    }

    @Test
    void statusLabelsMatchTheDotNetEnum() {
        assertThat(OrderStatus.CREATED.label()).isEqualTo("Created");
        assertThat(OrderStatus.CANCELLED.label()).isEqualTo("Cancelled");
    }
}
