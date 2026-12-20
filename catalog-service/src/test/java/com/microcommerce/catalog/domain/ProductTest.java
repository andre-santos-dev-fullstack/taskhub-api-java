package com.microcommerce.catalog.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class ProductTest {

    private static final BigDecimal PRICE = new BigDecimal("349.90");

    @Test
    void createTrimsTextAndStartsWithoutUpdate() {
        var product = Product.create("  Teclado  ", "  ABNT2  ", PRICE, 10);

        assertThat(product.getId()).isNotNull();
        assertThat(product.getName()).isEqualTo("Teclado");
        assertThat(product.getDescription()).isEqualTo("ABNT2");
        assertThat(product.getPrice()).isEqualByComparingTo(PRICE);
        assertThat(product.getStockQuantity()).isEqualTo(10);
        assertThat(product.getCreatedAt()).isNotNull();
        assertThat(product.getUpdatedAt()).isNull();
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = "   ")
    void blankDescriptionBecomesNull(String description) {
        assertThat(Product.create("Teclado", description, PRICE, 1).getDescription()).isNull();
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = "   ")
    void nameIsRequired(String name) {
        assertThatThrownBy(() -> Product.create(name, null, PRICE, 1))
                .isInstanceOf(DomainException.class)
                .hasMessage("O nome do produto é obrigatório.");
    }

    @Test
    void nameAndDescriptionHaveMaximumLength() {
        assertThatThrownBy(() -> Product.create("n".repeat(201), null, PRICE, 1))
                .isInstanceOf(DomainException.class)
                .hasMessage("O nome do produto deve ter no máximo 200 caracteres.");
        assertThatThrownBy(() -> Product.create("Teclado", "d".repeat(1001), PRICE, 1))
                .isInstanceOf(DomainException.class)
                .hasMessage("A descrição deve ter no máximo 1000 caracteres.");
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-0.01"})
    void priceMustBePositive(String price) {
        assertThatThrownBy(() -> Product.create("Teclado", null, new BigDecimal(price), 1))
                .isInstanceOf(DomainException.class)
                .hasMessage("O preço deve ser maior que zero.");
    }

    @Test
    void stockCannotBeNegative() {
        assertThatThrownBy(() -> Product.create("Teclado", null, PRICE, -1))
                .isInstanceOf(DomainException.class)
                .hasMessage("O estoque não pode ser negativo.");

        var product = Product.create("Teclado", null, PRICE, 5);
        assertThatThrownBy(() -> product.updateStock(-1)).isInstanceOf(DomainException.class);
        assertThat(product.getStockQuantity()).isEqualTo(5);
    }

    @Test
    void updateChangesDetailsAndStampsUpdatedAt() {
        var product = Product.create("Teclado", null, PRICE, 5);

        product.update("Teclado mecânico", "Switch azul", new BigDecimal("399.00"));

        assertThat(product.getName()).isEqualTo("Teclado mecânico");
        assertThat(product.getDescription()).isEqualTo("Switch azul");
        assertThat(product.getPrice()).isEqualByComparingTo("399.00");
        assertThat(product.getStockQuantity()).isEqualTo(5);
        assertThat(product.getUpdatedAt()).isNotNull();
    }

    @Test
    void updateStockReplacesQuantity() {
        var product = Product.create("Teclado", null, PRICE, 5);

        product.updateStock(12);

        assertThat(product.getStockQuantity()).isEqualTo(12);
        assertThat(product.getUpdatedAt()).isNotNull();
    }

    @Test
    void hasStockComparesWithRequestedQuantity() {
        var product = Product.create("Teclado", null, PRICE, 3);

        assertThat(product.hasStock(3)).isTrue();
        assertThat(product.hasStock(4)).isFalse();
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1})
    void requestedQuantityMustBePositive(int quantity) {
        var product = Product.create("Teclado", null, PRICE, 3);

        assertThatThrownBy(() -> product.hasStock(quantity))
                .isInstanceOf(DomainException.class)
                .hasMessage("A quantidade solicitada deve ser maior que zero.");
    }
}
