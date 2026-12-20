package com.microcommerce.order.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.microcommerce.contracts.orders.OrderCreated;
import com.microcommerce.order.application.OrderDtos.CreateOrderItemRequest;
import com.microcommerce.order.application.OrderDtos.CreateOrderRequest;
import com.microcommerce.order.application.catalog.CatalogClient;
import com.microcommerce.order.application.catalog.CatalogClient.CatalogAvailability;
import com.microcommerce.order.application.catalog.CatalogClient.CatalogProduct;
import com.microcommerce.order.application.catalog.CatalogUnavailableException;
import com.microcommerce.order.domain.DomainException;
import com.microcommerce.order.domain.Order;
import com.microcommerce.order.domain.OrderRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.observation.ObservationRegistry;
import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

@ExtendWith(MockitoExtension.class)
class OrderServiceTest {

    private static final String EMAIL = "ana@exemplo.com";
    private static final UUID CORRELATION_ID = UUID.randomUUID();

    @Mock
    private OrderRepository repository;

    @Mock
    private CatalogClient catalog;

    @Mock
    private EventOutbox outbox;

    @Mock
    private CorrelationContext correlationContext;

    @Mock
    private TransactionTemplate transaction;

    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();

    @Spy
    private OrderMetrics metrics = new OrderMetrics(meters);

    @Spy
    private ObservationRegistry observations = ObservationRegistry.create();

    @InjectMocks
    private OrderService service;

    @BeforeEach
    void runTransactionCallbacks() {
        lenient().when(correlationContext.correlationId()).thenReturn(CORRELATION_ID);
        lenient().doAnswer(invocation -> {
            Consumer<TransactionStatus> callback = invocation.getArgument(0);
            callback.accept(null);
            return null;
        }).when(transaction).executeWithoutResult(any());
    }

    private UUID productInCatalog(String name, String price, int stock) {
        var id = UUID.randomUUID();
        lenient().when(catalog.getProduct(id)).thenReturn(Optional.of(new CatalogProduct(id, name, new BigDecimal(price))));
        lenient().when(catalog.checkAvailability(any(UUID.class), any(Integer.class))).thenAnswer(invocation -> {
            UUID requested = invocation.getArgument(0);
            int quantity = invocation.getArgument(1);
            return Optional.of(new CatalogAvailability(requested, quantity, stock, stock >= quantity));
        });
        return id;
    }

    private static CreateOrderRequest request(CreateOrderItemRequest... items) {
        return new CreateOrderRequest(EMAIL, List.of(items));
    }

    @Test
    void createUsesCatalogPriceAndRegistersEventInTheSameTransaction() {
        var productId = productInCatalog("Teclado", "349.90", 10);

        var response = service.create(request(new CreateOrderItemRequest(productId, 2)));

        assertThat(response.status()).isEqualTo("Created");
        assertThat(response.totalAmount()).isEqualByComparingTo("699.80");
        assertThat(response.items()).singleElement().satisfies(item -> {
            assertThat(item.productName()).isEqualTo("Teclado");
            assertThat(item.unitPrice()).isEqualByComparingTo("349.90");
        });

        var order = ArgumentCaptor.forClass(Order.class);
        verify(repository).add(order.capture());
        var event = ArgumentCaptor.forClass(Object.class);
        verify(outbox).add(event.capture());

        assertThat(event.getValue()).isInstanceOfSatisfying(OrderCreated.class, created -> {
            assertThat(created.eventId()).isNotNull();
            assertThat(created.orderId()).isEqualTo(order.getValue().getId());
            assertThat(created.customerEmail()).isEqualTo(EMAIL);
            assertThat(created.orderDate()).isEqualTo(order.getValue().getCreatedAt());
            assertThat(created.totalAmount()).isEqualByComparingTo("699.80");
            assertThat(created.correlationId()).isEqualTo(CORRELATION_ID);
            assertThat(created.version()).isEqualTo(1);
        });

        assertThat(meters.get("microcommerce.orders.placed").counter().count()).isEqualTo(1);
        assertThat(meters.get("microcommerce.orders.amount").summary().totalAmount()).isEqualTo(699.80);
    }

    @Test
    void repeatedProductIsMergedIntoOneLine() {
        var productId = productInCatalog("Teclado", "10.00", 10);

        var response = service.create(request(
                new CreateOrderItemRequest(productId, 2),
                new CreateOrderItemRequest(productId, 3)));

        assertThat(response.items()).singleElement().satisfies(item -> assertThat(item.quantity()).isEqualTo(5));
        verify(catalog).checkAvailability(productId, 5);
    }

    @Test
    void rejectionListsEveryProblemAndPersistsNothing() {
        var missing = UUID.randomUUID();
        when(catalog.getProduct(missing)).thenReturn(Optional.empty());
        var scarce = productInCatalog("Teclado", "10.00", 1);

        assertThatThrownBy(() -> service.create(request(
                new CreateOrderItemRequest(null, 1),
                new CreateOrderItemRequest(missing, 1),
                new CreateOrderItemRequest(scarce, 3))))
                .isInstanceOfSatisfying(OrderRejectedException.class, rejected -> {
                    assertThat(rejected.getMessage()).isEqualTo("O pedido não pode ser registrado.");
                    assertThat(rejected.getErrors()).containsExactly(
                            "Item sem produto informado.",
                            "Produto " + missing + " não encontrado no catálogo.",
                            "Estoque insuficiente para 'Teclado': solicitado 3, disponível 1.");
                });

        verifyNoInteractions(repository, outbox, transaction);
        assertThat(meters.get("microcommerce.orders.rejected").tag("reason", "product_not_found").counter().count()).isEqualTo(1);
        assertThat(meters.get("microcommerce.orders.rejected").tag("reason", "insufficient_stock").counter().count()).isEqualTo(1);
        assertThat(meters.get("microcommerce.orders.placed").counter().count()).isZero();
    }

    @Test
    void catalogUnavailablePropagatesWithoutPersisting() {
        var productId = UUID.randomUUID();
        when(catalog.getProduct(productId)).thenThrow(new CatalogUnavailableException("fora do ar"));

        assertThatThrownBy(() -> service.create(request(new CreateOrderItemRequest(productId, 1))))
                .isInstanceOf(CatalogUnavailableException.class);

        verifyNoInteractions(repository, outbox);
        assertThat(meters.get("microcommerce.orders.rejected").tag("reason", "catalog_unavailable").counter().count()).isEqualTo(1);
    }

    @Test
    void invalidEmailIsRejectedByTheDomainAfterCatalogValidation() {
        var productId = productInCatalog("Teclado", "10.00", 10);

        assertThatThrownBy(() -> service.create(new CreateOrderRequest("sem-arroba",
                List.of(new CreateOrderItemRequest(productId, 1)))))
                .isInstanceOf(DomainException.class);
        verify(repository, never()).add(any());
    }

    @Test
    void cancelChangesStatusAndMissingOrderIsEmpty() {
        var productId = productInCatalog("Teclado", "10.00", 10);
        var created = service.create(request(new CreateOrderItemRequest(productId, 1)));
        var order = ArgumentCaptor.forClass(Order.class);
        verify(repository).add(order.capture());
        when(repository.findById(created.id())).thenReturn(Optional.of(order.getValue()));

        assertThat(service.cancel(created.id())).hasValueSatisfying(cancelled -> {
            assertThat(cancelled.status()).isEqualTo("Cancelled");
            assertThat(cancelled.cancelledAt()).isNotNull();
        });

        var unknown = UUID.randomUUID();
        when(repository.findById(unknown)).thenReturn(Optional.empty());
        assertThat(service.cancel(unknown)).isEmpty();
    }
}
