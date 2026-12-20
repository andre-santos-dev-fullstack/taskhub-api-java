package com.microcommerce.catalog.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.microcommerce.catalog.application.ProductDtos.CreateProductRequest;
import com.microcommerce.catalog.application.ProductDtos.UpdateStockRequest;
import com.microcommerce.catalog.domain.DomainException;
import com.microcommerce.catalog.domain.Product;
import com.microcommerce.catalog.domain.ProductRepository;
import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class ProductServiceTest {

    @Mock
    private ProductRepository repository;

    @Spy
    private CatalogMetrics metrics = new CatalogMetrics(new SimpleMeterRegistry());

    @InjectMocks
    private ProductService service;

    @Test
    void createAddsProductAndReturnsIt() {
        var response = service.create(new CreateProductRequest("Teclado", null, new BigDecimal("349.90"), 10));

        verify(repository).add(any(Product.class));
        verify(metrics).productCreated();
        assertThat(response.id()).isNotNull();
        assertThat(response.name()).isEqualTo("Teclado");
        assertThat(response.stockQuantity()).isEqualTo(10);
    }

    @Test
    void createRejectsInvalidProductWithoutPersisting() {
        assertThatThrownBy(() -> service.create(new CreateProductRequest("Teclado", null, BigDecimal.ZERO, 1)))
                .isInstanceOf(DomainException.class);
        verify(repository, never()).add(any());
    }

    @ParameterizedTest(name = "page={0}, pageSize={1} → offset {2}, limit {3}")
    @CsvSource({
            "1, 20, 0, 20",
            "3, 10, 20, 10",
            "0, 20, 0, 20",     // página mínima é 1
            "1, 0, 0, 1",       // pageSize mínimo é 1
            "2, 500, 100, 100", // pageSize máximo é 100
    })
    void listNormalizesPagination(int page, int pageSize, int offset, int limit) {
        when(repository.list(offset, limit)).thenReturn(List.of());

        assertThat(service.list(page, pageSize)).isEmpty();
        verify(repository).list(offset, limit);
    }

    @Test
    void missingProductIsEmptyOrFalse() {
        var id = UUID.randomUUID();
        when(repository.findById(id)).thenReturn(Optional.empty());

        assertThat(service.getById(id)).isEmpty();
        assertThat(service.checkAvailability(id, 1)).isEmpty();
        assertThat(service.updateStock(id, new UpdateStockRequest(5))).isEmpty();
        assertThat(service.delete(id)).isFalse();
        verify(repository, never()).remove(any());
    }

    @Test
    void deleteRemovesExistingProduct() {
        var product = Product.create("Teclado", null, BigDecimal.TEN, 1);
        when(repository.findById(product.getId())).thenReturn(Optional.of(product));

        assertThat(service.delete(product.getId())).isTrue();
        verify(repository).remove(product);
    }

    @Test
    void availabilityReportsStockAndRequestedQuantity() {
        var product = Product.create("Teclado", null, BigDecimal.TEN, 3);
        when(repository.findById(product.getId())).thenReturn(Optional.of(product));

        var availability = service.checkAvailability(product.getId(), 5).orElseThrow();

        assertThat(availability.productId()).isEqualTo(product.getId());
        assertThat(availability.requestedQuantity()).isEqualTo(5);
        assertThat(availability.availableQuantity()).isEqualTo(3);
        assertThat(availability.isAvailable()).isFalse();
    }

    @Test
    void updateStockSetsQuantity() {
        var product = Product.create("Teclado", null, BigDecimal.TEN, 3);
        when(repository.findById(product.getId())).thenReturn(Optional.of(product));

        var response = service.updateStock(product.getId(), new UpdateStockRequest(8)).orElseThrow();

        assertThat(response.stockQuantity()).isEqualTo(8);
        assertThat(response.updatedAt()).isNotNull();
    }
}
