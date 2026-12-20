package com.microcommerce.catalog.infrastructure.persistence;

import com.microcommerce.catalog.domain.Product;
import com.microcommerce.catalog.domain.ProductRepository;
import jakarta.persistence.EntityManager;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Repository;

/**
 * {@link ProductRepository} sobre JPA. Usa o {@link EntityManager} direto: são quatro operações, e o
 * id é gerado pelo domínio, então {@code persist} é o caminho certo para incluir (o {@code save} do
 * Spring Data faria um {@code merge}, com um SELECT antes de cada INSERT).
 */
@Repository
class JpaProductRepository implements ProductRepository {

    private final EntityManager entityManager;

    JpaProductRepository(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    @Override
    public Optional<Product> findById(UUID id) {
        return Optional.ofNullable(entityManager.find(Product.class, id));
    }

    @Override
    public List<Product> list(int offset, int limit) {
        return entityManager.createQuery("select p from Product p order by p.name, p.id", Product.class)
                .setFirstResult(offset)
                .setMaxResults(limit)
                .getResultList();
    }

    @Override
    public void add(Product product) {
        entityManager.persist(product);
    }

    @Override
    public void remove(Product product) {
        entityManager.remove(product);
    }
}
