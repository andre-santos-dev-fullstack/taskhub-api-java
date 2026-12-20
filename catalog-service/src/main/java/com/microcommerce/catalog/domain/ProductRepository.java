package com.microcommerce.catalog.domain;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Persistência de produtos, do ponto de vista do domínio. A implementação fica na infraestrutura.
 * Alterações em produtos carregados são gravadas no fim da transação (dirty checking do JPA).
 */
public interface ProductRepository {

    Optional<Product> findById(UUID id);

    /** Ordenados por nome e, no empate, por id: a paginação fica estável. */
    List<Product> list(int offset, int limit);

    void add(Product product);

    void remove(Product product);
}
