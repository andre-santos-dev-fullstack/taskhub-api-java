package com.microcommerce.catalog.domain;

/** Violação de uma regra de negócio do catálogo. A API a traduz em 400. */
public class DomainException extends RuntimeException {

    public DomainException(String message) {
        super(message);
    }
}
