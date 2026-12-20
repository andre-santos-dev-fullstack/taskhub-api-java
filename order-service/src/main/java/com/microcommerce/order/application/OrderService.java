package com.microcommerce.order.application;

import com.microcommerce.contracts.orders.OrderCreated;
import com.microcommerce.order.application.OrderDtos.CreateOrderItemRequest;
import com.microcommerce.order.application.OrderDtos.CreateOrderRequest;
import com.microcommerce.order.application.OrderDtos.OrderResponse;
import com.microcommerce.order.application.catalog.CatalogClient;
import com.microcommerce.order.domain.Order;
import com.microcommerce.order.domain.OrderLine;
import com.microcommerce.order.domain.OrderRepository;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Casos de uso de pedidos. Valida cada item no Catalog Service (existência, preço e estoque) antes de
 * registrar o pedido, e registra {@link OrderCreated} no outbox junto com ele.
 */
@Service
public class OrderService {

    public static final int MAX_PAGE_SIZE = 100;

    private static final UUID EMPTY_ID = new UUID(0, 0);
    private static final Logger log = LoggerFactory.getLogger(OrderService.class);

    private final OrderRepository repository;
    private final CatalogClient catalogClient;
    private final EventOutbox outbox;
    private final CorrelationContext correlationContext;
    private final TransactionTemplate transaction;

    public OrderService(OrderRepository repository, CatalogClient catalogClient, EventOutbox outbox,
            CorrelationContext correlationContext, TransactionTemplate transaction) {
        this.repository = repository;
        this.catalogClient = catalogClient;
        this.outbox = outbox;
        this.correlationContext = correlationContext;
        this.transaction = transaction;
    }

    /**
     * As chamadas ao Catalog acontecem antes e fora da transação: uma conexão do banco não fica presa
     * esperando a rede. A transação só cobre gravar o pedido e o evento, juntos.
     *
     * @throws OrderRejectedException produto inexistente ou estoque insuficiente (todos os motivos)
     * @throws com.microcommerce.order.application.catalog.CatalogUnavailableException Catalog fora do ar
     */
    public OrderResponse create(CreateOrderRequest request) {
        var lines = validateItems(groupByProduct(request.items()));
        var order = Order.create(request.customerEmail(), lines);

        var event = new OrderCreated(
                UUID.randomUUID(),
                order.getId(),
                order.getCustomerEmail(),
                order.getCreatedAt(),
                order.getTotalAmount(),
                correlationContext.correlationId());

        transaction.executeWithoutResult(status -> {
            repository.add(order);
            outbox.add(event);
        });

        log.info("Pedido {} registrado com {} item(ns), total {}. Evento {} enfileirado",
                order.getId(), order.getItems().size(), order.getTotalAmount(), event.eventId());
        return OrderResponse.from(order);
    }

    /** Itens repetidos do mesmo produto viram uma linha só, com as quantidades somadas, na ordem em que apareceram. */
    private static LinkedHashMap<UUID, Integer> groupByProduct(List<CreateOrderItemRequest> items) {
        var grouped = new LinkedHashMap<UUID, Integer>();
        for (var item : items) {
            var productId = item.productId() == null ? EMPTY_ID : item.productId();
            grouped.merge(productId, item.quantity(), Integer::sum);
        }
        return grouped;
    }

    /** Valida cada item no Catalog e reúne todos os problemas antes de recusar. */
    private List<OrderLine> validateItems(LinkedHashMap<UUID, Integer> requested) {
        var lines = new ArrayList<OrderLine>();
        var errors = new ArrayList<String>();

        requested.forEach((productId, quantity) -> {
            if (EMPTY_ID.equals(productId)) {
                errors.add("Item sem produto informado.");
                return;
            }

            var product = catalogClient.getProduct(productId);
            if (product.isEmpty()) {
                errors.add("Produto " + productId + " não encontrado no catálogo.");
                return;
            }

            var availability = catalogClient.checkAvailability(productId, quantity);
            if (availability.isEmpty()) {
                errors.add("Produto " + productId + " não encontrado no catálogo.");
                return;
            }
            if (!availability.get().isAvailable()) {
                errors.add("Estoque insuficiente para '%s': solicitado %d, disponível %d."
                        .formatted(product.get().name(), quantity, availability.get().availableQuantity()));
                return;
            }

            // O preço vem sempre do catálogo, nunca do cliente.
            lines.add(new OrderLine(product.get().id(), product.get().name(), product.get().price(), quantity));
        });

        if (!errors.isEmpty()) {
            log.warn("Pedido recusado: {}", errors);
            throw new OrderRejectedException(errors);
        }
        return lines;
    }

    @Transactional(readOnly = true)
    public List<OrderResponse> list(int page, int pageSize) {
        page = Math.max(page, 1);
        pageSize = Math.clamp(pageSize, 1, MAX_PAGE_SIZE);

        return repository.list((page - 1) * pageSize, pageSize).stream()
                .map(OrderResponse::from)
                .toList();
    }

    @Transactional(readOnly = true)
    public Optional<OrderResponse> getById(UUID id) {
        return repository.findById(id).map(OrderResponse::from);
    }

    @Transactional
    public Optional<OrderResponse> cancel(UUID id) {
        return repository.findById(id).map(order -> {
            order.cancel();
            log.info("Pedido {} cancelado", order.getId());
            return OrderResponse.from(order);
        });
    }
}
