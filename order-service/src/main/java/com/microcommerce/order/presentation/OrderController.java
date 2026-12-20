package com.microcommerce.order.presentation;

import com.microcommerce.order.application.OrderDtos.CreateOrderRequest;
import com.microcommerce.order.application.OrderDtos.OrderResponse;
import com.microcommerce.order.application.OrderService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

@RestController
// Sem "produces": os ProblemDetails precisam sair como application/problem+json.
@RequestMapping("/api/orders")
class OrderController {

    private final OrderService orderService;

    OrderController(OrderService orderService) {
        this.orderService = orderService;
    }

    @Operation(summary = "Cria um pedido, validando produtos, preços e estoque no Catalog Service.",
            description = "O preço vem sempre do catálogo. Itens do mesmo produto são somados.")
    @ApiResponse(responseCode = "201", description = "Pedido registrado; Location aponta para ele.")
    @ApiResponse(responseCode = "400", description = "Payload inválido.",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "422", description = "Recusado: produto inexistente ou estoque insuficiente (motivos em errors).",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "503", description = "Catalog Service indisponível.",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @PostMapping
    ResponseEntity<OrderResponse> create(@Valid @RequestBody CreateOrderRequest request) {
        var order = orderService.create(request);
        var location = ServletUriComponentsBuilder.fromCurrentRequestUri()
                .path("/{id}")
                .buildAndExpand(order.id())
                .toUri();
        return ResponseEntity.created(location).body(order);
    }

    @Operation(summary = "Lista pedidos com paginação, do mais recente para o mais antigo.",
            description = "page começa em 1; pageSize vai de 1 a 100. A resposta é só o array, sem total.")
    @GetMapping
    List<OrderResponse> list(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int pageSize) {
        return orderService.list(page, pageSize);
    }

    @Operation(summary = "Consulta um pedido pelo ID.")
    @ApiResponse(responseCode = "404", description = "Pedido inexistente.",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @GetMapping("/{id}")
    ResponseEntity<?> getById(@PathVariable UUID id) {
        return okOrNotFound(orderService.getById(id));
    }

    @Operation(summary = "Cancela um pedido.", description = "400 se já estiver cancelado.")
    @PostMapping("/{id}/cancel")
    ResponseEntity<?> cancel(@PathVariable UUID id) {
        return okOrNotFound(orderService.cancel(id));
    }

    private static ResponseEntity<?> okOrNotFound(Optional<?> body) {
        return body.<ResponseEntity<?>>map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.status(HttpStatus.NOT_FOUND).body(ApiProblems.notFound()));
    }
}
