package com.microcommerce.order.application;

import java.util.UUID;

/** Identificador de correlação da requisição atual, propagado nos eventos publicados. */
public interface CorrelationContext {

    UUID correlationId();
}
