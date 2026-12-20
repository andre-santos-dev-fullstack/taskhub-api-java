package com.microcommerce.order.application.catalog;

/** O Catalog Service não respondeu de forma utilizável. A API traduz para 503. */
public class CatalogUnavailableException extends RuntimeException {

    public CatalogUnavailableException(String message) {
        super(message);
    }

    public CatalogUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
