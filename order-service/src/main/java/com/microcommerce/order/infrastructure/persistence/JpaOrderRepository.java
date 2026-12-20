package com.microcommerce.order.infrastructure.persistence;

import com.microcommerce.order.domain.Order;
import com.microcommerce.order.domain.OrderRepository;
import jakarta.persistence.EntityManager;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Repository;

/**
 * {@link OrderRepository} sobre JPA. O id é gerado pelo domínio, então incluir é {@code persist} (o
 * {@code save} do Spring Data faria um {@code merge}, com um SELECT antes do INSERT).
 */
@Repository
class JpaOrderRepository implements OrderRepository {

    private final EntityManager entityManager;

    JpaOrderRepository(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    @Override
    public Optional<Order> findById(UUID id) {
        return entityManager.createQuery("select o from Order o left join fetch o.items where o.id = :id", Order.class)
                .setParameter("id", id)
                .getResultStream()
                .findFirst();
    }

    /** Os itens não entram no JOIN (paginaria linhas, não pedidos): vêm em lote, por @BatchSize. */
    @Override
    public List<Order> list(int offset, int limit) {
        return entityManager.createQuery("select o from Order o order by o.createdAt desc, o.id", Order.class)
                .setFirstResult(offset)
                .setMaxResults(limit)
                .getResultList();
    }

    @Override
    public void add(Order order) {
        entityManager.persist(order);
    }
}
