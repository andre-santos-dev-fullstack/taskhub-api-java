package com.microcommerce.order.application;

import java.util.List;

/**
 * O pedido é válido no formato, mas não pode ser aceito (produto inexistente, estoque insuficiente).
 * A API traduz para 422, com todos os problemas encontrados de uma vez.
 */
public class OrderRejectedException extends RuntimeException {

    private final List<String> errors;

    public OrderRejectedException(List<String> errors) {
        super("O pedido não pode ser registrado.");
        this.errors = List.copyOf(errors);
    }

    public List<String> getErrors() {
        return errors;
    }
}
