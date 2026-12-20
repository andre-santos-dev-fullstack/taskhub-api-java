package com.microcommerce.order.application;

import com.microcommerce.contracts.orders.OrderCreated;
import com.microcommerce.order.application.OrderDtos.CreateOrderItemRequest;
import com.microcommerce.order.application.OrderDtos.CreateOrderRequest;
import com.microcommerce.order.application.OrderDtos.OrderResponse;
import com.microcommerce.order.application.OrderMetrics.RejectionReasons;
import com.microcommerce.order.application.catalog.CatalogClient;
import com.microcommerce.order.application.catalog.CatalogUnavailableException;
import com.microcommerce.order.domain.Order;
import com.microcommerce.order.domain.OrderLine;
import com.microcommerce.order.domain.OrderRepository;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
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
 *
 * <p>Spans próprios só para o que a instrumentação automática (HTTP de entrada e saída, JDBC, RabbitMQ)
 * não enxerga como uma unidade: {@code order.create}, o caso de uso inteiro, e
 * {@code catalog.validate-items}, que agrupa as chamadas ao Catalog de todos os itens.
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
    private final OrderMetrics metrics;
    private final ObservationRegistry observations;

    public OrderService(OrderRepository repository, CatalogClient catalogClient, EventOutbox outbox,
            CorrelationContext correlationContext, TransactionTemplate transaction, OrderMetrics metrics,
            ObservationRegistry observations) {
        this.repository = repository;
        this.catalogClient = catalogClient;
        this.outbox = outbox;
        this.correlationContext = correlationContext;
        this.transaction = transaction;
        this.metrics = metrics;
        this.observations = observations;
    }

    /**
     * As chamadas ao Catalog acontecem antes e fora da transação: uma conexão do banco não fica presa
     * esperando a rede. A transação só cobre gravar o pedido e o evento, juntos.
     *
     * @throws OrderRejectedException produto inexistente ou estoque insuficiente (todos os motivos)
     * @throws CatalogUnavailableException Catalog fora do ar
     */
    public OrderResponse create(CreateOrderRequest request) {
        var observation = Observation.createNotStarted("order.create", observations)
                .contextualName("order.create");
        return observation.observe(() -> {
            var requested = groupByProduct(request.items());
            observation.highCardinalityKeyValue("order.item_count", String.valueOf(requested.size()));

            var lines = validateItems(requested);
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

            metrics.orderCreated(order.getTotalAmount());
            observation.highCardinalityKeyValue("order.id", order.getId().toString());
            log.info("Pedido {} registrado com {} item(ns), total {}. Evento {} enfileirado",
                    order.getId(), order.getItems().size(), order.getTotalAmount(), event.eventId());
            return OrderResponse.from(order);
        });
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
        var observation = Observation.createNotStarted("catalog.validate-items", observations)
                .contextualName("catalog.validate-items");
        return observation.observe(() -> {
            var lines = new ArrayList<OrderLine>();
            var errors = new ArrayList<String>();
            var reasons = new LinkedHashSet<String>();

            try {
                requested.forEach((productId, quantity) -> {
                    if (EMPTY_ID.equals(productId)) {
                        errors.add("Item sem produto informado.");
                        reasons.add(RejectionReasons.PRODUCT_NOT_FOUND);
                        return;
                    }

                    var product = catalogClient.getProduct(productId);
                    if (product.isEmpty()) {
                        errors.add("Produto " + productId + " não encontrado no catálogo.");
                        reasons.add(RejectionReasons.PRODUCT_NOT_FOUND);
                        return;
                    }

                    var availability = catalogClient.checkAvailability(productId, quantity);
                    if (availability.isEmpty()) {
                        errors.add("Produto " + productId + " não encontrado no catálogo.");
                        reasons.add(RejectionReasons.PRODUCT_NOT_FOUND);
                        return;
                    }
                    if (!availability.get().isAvailable()) {
                        errors.add("Estoque insuficiente para '%s': solicitado %d, disponível %d."
                                .formatted(product.get().name(), quantity, availability.get().availableQuantity()));
                        reasons.add(RejectionReasons.INSUFFICIENT_STOCK);
                        return;
                    }

                    // O preço vem sempre do catálogo, nunca do cliente.
                    lines.add(new OrderLine(product.get().id(), product.get().name(), product.get().price(), quantity));
                });
            } catch (CatalogUnavailableException e) {
                metrics.orderRejected(RejectionReasons.CATALOG_UNAVAILABLE);
                throw e;
            }

            observation.highCardinalityKeyValue("catalog.items_checked", String.valueOf(requested.size()));
            observation.highCardinalityKeyValue("catalog.items_rejected", String.valueOf(errors.size()));

            if (!errors.isEmpty()) {
                reasons.forEach(metrics::orderRejected);
                log.warn("Pedido recusado: {}", errors);
                throw new OrderRejectedException(errors);
            }
            return lines;
        });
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
            metrics.orderCancelled();
            log.info("Pedido {} cancelado", order.getId());
            return OrderResponse.from(order);
        });
    }
}
