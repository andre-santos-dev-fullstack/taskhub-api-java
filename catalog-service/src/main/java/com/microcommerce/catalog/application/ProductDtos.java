package com.microcommerce.catalog.application;

import com.microcommerce.catalog.domain.Product;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Contratos da API do catálogo. Os mesmos campos e as mesmas regras de formato da versão .NET; as
 * mensagens repetem as do ASP.NET (DataAnnotations), que o front exibe como chegam.
 */
public final class ProductDtos {

    private ProductDtos() {
    }

    public record CreateProductRequest(
            @NotBlank(message = "The Name field is required.")
            @Size(max = Product.NAME_MAX_LENGTH,
                    message = "The field Name must be a string with a maximum length of 200.")
            String name,

            @Size(max = Product.DESCRIPTION_MAX_LENGTH,
                    message = "The field Description must be a string with a maximum length of 1000.")
            String description,

            @NotNull(message = "The Price field is required.")
            @DecimalMin(value = "0.01", message = "The field Price must be between 0.01 and 1000000000.")
            @DecimalMax(value = "1000000000", message = "The field Price must be between 0.01 and 1000000000.")
            BigDecimal price,

            // int, e não Integer: como no .NET, um campo ausente vale 0.
            @Min(value = 0, message = "The field StockQuantity must be between 0 and 2147483647.")
            int stockQuantity) {
    }

    public record UpdateProductRequest(
            @NotBlank(message = "The Name field is required.")
            @Size(max = Product.NAME_MAX_LENGTH,
                    message = "The field Name must be a string with a maximum length of 200.")
            String name,

            @Size(max = Product.DESCRIPTION_MAX_LENGTH,
                    message = "The field Description must be a string with a maximum length of 1000.")
            String description,

            @NotNull(message = "The Price field is required.")
            @DecimalMin(value = "0.01", message = "The field Price must be between 0.01 and 1000000000.")
            @DecimalMax(value = "1000000000", message = "The field Price must be between 0.01 and 1000000000.")
            BigDecimal price) {
    }

    public record UpdateStockRequest(
            @Min(value = 0, message = "The field Quantity must be between 0 and 2147483647.")
            int quantity) {
    }

    public record ProductResponse(
            UUID id,
            String name,
            String description,
            BigDecimal price,
            int stockQuantity,
            Instant createdAt,
            Instant updatedAt) {

        public static ProductResponse from(Product product) {
            return new ProductResponse(
                    product.getId(),
                    product.getName(),
                    product.getDescription(),
                    product.getPrice(),
                    product.getStockQuantity(),
                    product.getCreatedAt(),
                    product.getUpdatedAt());
        }
    }

    public record StockAvailabilityResponse(
            UUID productId,
            int requestedQuantity,
            int availableQuantity,
            boolean isAvailable) {
    }
}
