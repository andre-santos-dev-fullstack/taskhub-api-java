package com.microcommerce.order.domain;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;
import java.util.Arrays;

/**
 * Estados do pedido. Gravados e expostos como {@code Created} e {@code Cancelled}: é o texto que o EF
 * Core grava no banco compartilhado com o .NET e o que o front espera no JSON.
 */
public enum OrderStatus {

    CREATED("Created"),
    CANCELLED("Cancelled");

    private final String label;

    OrderStatus(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }

    static OrderStatus fromLabel(String label) {
        return Arrays.stream(values())
                .filter(status -> status.label.equals(label))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Status de pedido desconhecido: " + label));
    }

    /** Coluna {@code status} em texto, no formato do .NET. */
    @Converter(autoApply = true)
    static class JpaConverter implements AttributeConverter<OrderStatus, String> {

        @Override
        public String convertToDatabaseColumn(OrderStatus status) {
            return status == null ? null : status.label;
        }

        @Override
        public OrderStatus convertToEntityAttribute(String label) {
            return label == null ? null : fromLabel(label);
        }
    }
}
