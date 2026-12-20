package com.microcommerce.order.domain;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Persistência de pedidos, do ponto de vista do domínio. A implementação fica na infraestrutura.
 * Alterações em pedidos carregados são gravadas no fim da transação (dirty checking do JPA).
 */
public interface OrderRepository {

    /** O pedido com os itens. */
    Optional<Order> findById(UUID id);

    /** Do mais recente para o mais antigo e, no empate, por id: a paginação fica estável. */
    List<Order> list(int offset, int limit);

    void add(Order order);
}
