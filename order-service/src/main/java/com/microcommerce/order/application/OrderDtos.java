package com.microcommerce.order.application;

import com.microcommerce.order.domain.Order;
import com.microcommerce.order.domain.OrderItem;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Contratos da API de pedidos. Os mesmos campos e as mesmas regras de formato da versão .NET; as
 * mensagens repetem as do ASP.NET (DataAnnotations), que o front exibe como chegam.
 */
public final class OrderDtos {

    private OrderDtos() {
    }

    public record CreateOrderRequest(
            @NotBlank(message = "The CustomerEmail field is required.")
            @Email(message = "The CustomerEmail field is not a valid e-mail address.")
            @Size(max = Order.CUSTOMER_EMAIL_MAX_LENGTH,
                    message = "The field CustomerEmail must be a string with a maximum length of 254.")
            String customerEmail,

            @NotNull(message = "The Items field is required.")
            @Size(min = 1, message = "The field Items must be a string or array type with a minimum length of '1'.")
            List<@Valid CreateOrderItemRequest> items) {
    }

    /** Produto ausente não é erro de formato: vira um motivo de recusa (422), como no .NET. */
    public record CreateOrderItemRequest(
            UUID productId,

            @Min(value = 1, message = "The field Quantity must be between 1 and 1000.")
            @Max(value = 1000, message = "The field Quantity must be between 1 and 1000.")
            int quantity) {
    }

    public record OrderResponse(
            UUID id,
            String customerEmail,
            String status,
            BigDecimal totalAmount,
            Instant createdAt,
            Instant cancelledAt,
            List<OrderItemResponse> items) {

        public static OrderResponse from(Order order) {
            return new OrderResponse(
                    order.getId(),
                    order.getCustomerEmail(),
                    order.getStatus().label(),
                    order.getTotalAmount(),
                    order.getCreatedAt(),
                    order.getCancelledAt(),
                    order.getItems().stream().map(OrderItemResponse::from).toList());
        }
    }

    public record OrderItemResponse(
            UUID productId,
            String productName,
            BigDecimal unitPrice,
            int quantity,
            BigDecimal subtotal) {

        static OrderItemResponse from(OrderItem item) {
            return new OrderItemResponse(
                    item.getProductId(), item.getProductName(), item.getUnitPrice(), item.getQuantity(), item.getSubtotal());
        }
    }
}
