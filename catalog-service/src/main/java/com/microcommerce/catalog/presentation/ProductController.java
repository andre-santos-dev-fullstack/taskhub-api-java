package com.microcommerce.catalog.presentation;

import com.microcommerce.catalog.application.ProductDtos.CreateProductRequest;
import com.microcommerce.catalog.application.ProductDtos.ProductResponse;
import com.microcommerce.catalog.application.ProductDtos.StockAvailabilityResponse;
import com.microcommerce.catalog.application.ProductDtos.UpdateProductRequest;
import com.microcommerce.catalog.application.ProductDtos.UpdateStockRequest;
import com.microcommerce.catalog.application.ProductService;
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
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

@RestController
// Sem "produces": os ProblemDetails dos 404 precisam sair como application/problem+json.
@RequestMapping("/api/products")
class ProductController {

    private final ProductService productService;

    ProductController(ProductService productService) {
        this.productService = productService;
    }

    @Operation(summary = "Cadastra um produto.")
    @ApiResponse(responseCode = "201", description = "Produto cadastrado; Location aponta para ele.")
    @ApiResponse(responseCode = "400", description = "Payload inválido ou regra de negócio violada.",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @PostMapping
    ResponseEntity<ProductResponse> create(@Valid @RequestBody CreateProductRequest request) {
        var product = productService.create(request);
        var location = ServletUriComponentsBuilder.fromCurrentRequestUri()
                .path("/{id}")
                .buildAndExpand(product.id())
                .toUri();
        return ResponseEntity.created(location).body(product);
    }

    @Operation(summary = "Lista produtos com paginação, ordenados por nome.",
            description = "page começa em 1; pageSize vai de 1 a 100. A resposta é só o array, sem total.")
    @GetMapping
    List<ProductResponse> list(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int pageSize) {
        return productService.list(page, pageSize);
    }

    @Operation(summary = "Consulta um produto pelo ID.")
    @ApiResponse(responseCode = "404", description = "Produto inexistente.",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @GetMapping("/{id}")
    ResponseEntity<?> getById(@PathVariable UUID id) {
        return okOrNotFound(productService.getById(id));
    }

    @Operation(summary = "Atualiza nome, descrição e preço de um produto.",
            description = "O estoque não muda aqui: para isso há PUT /api/products/{id}/stock.")
    @PutMapping("/{id}")
    ResponseEntity<?> update(@PathVariable UUID id, @Valid @RequestBody UpdateProductRequest request) {
        return okOrNotFound(productService.update(id, request));
    }

    @Operation(summary = "Exclui um produto.")
    @ApiResponse(responseCode = "204", description = "Produto excluído.")
    @DeleteMapping("/{id}")
    ResponseEntity<?> delete(@PathVariable UUID id) {
        return productService.delete(id)
                ? ResponseEntity.noContent().build()
                : notFound();
    }

    @Operation(summary = "Verifica se há estoque suficiente para a quantidade informada.",
            description = "quantity deve ser maior que zero (senão 400).")
    @GetMapping("/{id}/availability")
    ResponseEntity<?> checkAvailability(@PathVariable UUID id, @RequestParam(defaultValue = "1") int quantity) {
        Optional<StockAvailabilityResponse> availability = productService.checkAvailability(id, quantity);
        return okOrNotFound(availability);
    }

    @Operation(summary = "Define a quantidade em estoque de um produto.", description = "Define, não soma.")
    @PutMapping("/{id}/stock")
    ResponseEntity<?> updateStock(@PathVariable UUID id, @Valid @RequestBody UpdateStockRequest request) {
        return okOrNotFound(productService.updateStock(id, request));
    }

    private static ResponseEntity<?> okOrNotFound(Optional<?> body) {
        return body.<ResponseEntity<?>>map(ResponseEntity::ok).orElseGet(ProductController::notFound);
    }

    private static ResponseEntity<ProblemDetail> notFound() {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(ApiProblems.notFound());
    }
}
