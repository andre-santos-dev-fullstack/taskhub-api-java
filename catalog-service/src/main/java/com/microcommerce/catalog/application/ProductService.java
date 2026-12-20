package com.microcommerce.catalog.application;

import com.microcommerce.catalog.application.ProductDtos.CreateProductRequest;
import com.microcommerce.catalog.application.ProductDtos.ProductResponse;
import com.microcommerce.catalog.application.ProductDtos.StockAvailabilityResponse;
import com.microcommerce.catalog.application.ProductDtos.UpdateProductRequest;
import com.microcommerce.catalog.application.ProductDtos.UpdateStockRequest;
import com.microcommerce.catalog.domain.Product;
import com.microcommerce.catalog.domain.ProductRepository;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Casos de uso do catálogo. Orquestra domínio e persistência; as regras de negócio ficam em
 * {@link Product}. Produto inexistente vira {@link Optional#empty()} (ou {@code false}), e a API
 * responde 404.
 */
@Service
public class ProductService {

    public static final int MAX_PAGE_SIZE = 100;

    private static final Logger log = LoggerFactory.getLogger(ProductService.class);

    private final ProductRepository repository;
    private final CatalogMetrics metrics;

    public ProductService(ProductRepository repository, CatalogMetrics metrics) {
        this.repository = repository;
        this.metrics = metrics;
    }

    @Transactional
    public ProductResponse create(CreateProductRequest request) {
        var product = Product.create(request.name(), request.description(), request.price(), request.stockQuantity());
        repository.add(product);
        metrics.productCreated();

        log.info("Produto {} cadastrado: {}", product.getId(), product.getName());
        return ProductResponse.from(product);
    }

    @Transactional(readOnly = true)
    public List<ProductResponse> list(int page, int pageSize) {
        page = Math.max(page, 1);
        pageSize = Math.clamp(pageSize, 1, MAX_PAGE_SIZE);

        return repository.list((page - 1) * pageSize, pageSize).stream()
                .map(ProductResponse::from)
                .toList();
    }

    @Transactional(readOnly = true)
    public Optional<ProductResponse> getById(UUID id) {
        return repository.findById(id).map(ProductResponse::from);
    }

    @Transactional
    public Optional<ProductResponse> update(UUID id, UpdateProductRequest request) {
        return repository.findById(id).map(product -> {
            product.update(request.name(), request.description(), request.price());
            log.info("Produto {} atualizado", product.getId());
            return ProductResponse.from(product);
        });
    }

    @Transactional
    public boolean delete(UUID id) {
        var product = repository.findById(id);
        product.ifPresent(found -> {
            repository.remove(found);
            log.info("Produto {} excluído", id);
        });
        return product.isPresent();
    }

    @Transactional(readOnly = true)
    public Optional<StockAvailabilityResponse> checkAvailability(UUID id, int quantity) {
        return repository.findById(id).map(product -> new StockAvailabilityResponse(
                product.getId(), quantity, product.getStockQuantity(), product.hasStock(quantity)));
    }

    @Transactional
    public Optional<ProductResponse> updateStock(UUID id, UpdateStockRequest request) {
        return repository.findById(id).map(product -> {
            var previous = product.getStockQuantity();
            product.updateStock(request.quantity());
            log.info("Estoque do produto {} alterado de {} para {}", product.getId(), previous, product.getStockQuantity());
            return ProductResponse.from(product);
        });
    }
}
