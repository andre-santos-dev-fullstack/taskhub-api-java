package com.microcommerce.order.infrastructure.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.microcommerce.order.application.catalog.CatalogUnavailableException;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntFunction;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

/**
 * Cliente do Catalog contra um servidor HTTP de verdade (o embutido do JDK): parse, 404, retry só em
 * falhas transitórias, timeout, Catalog fora do ar e circuit breaker.
 */
class CatalogHttpClientTest {

    private static final UUID PRODUCT_ID = UUID.fromString("8eb7b39f-0000-0000-0000-000000000001");
    private static final Duration ATTEMPT_TIMEOUT = Duration.ofMillis(300);

    private HttpServer server;
    private final AtomicInteger requests = new AtomicInteger();

    @AfterEach
    void stopServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    /** Responde conforme o número da requisição (1, 2, 3...). */
    private CatalogHttpClient clientFor(IntFunction<Response> responses) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> respond(exchange, responses.apply(requests.incrementAndGet())));
        // Uma thread por requisição: com o executor padrão (uma só), uma resposta lenta seguraria as
        // tentativas seguintes na fila e o teste de timeout contaria errado.
        server.setExecutor(Executors.newCachedThreadPool());
        server.start();
        return client(URI.create("http://127.0.0.1:" + server.getAddress().getPort()));
    }

    private static CatalogHttpClient client(URI baseUrl) {
        return new CatalogHttpClient(RestClient.builder(),
                new CatalogClientProperties(baseUrl, ATTEMPT_TIMEOUT, ATTEMPT_TIMEOUT, 3, Duration.ofMillis(10)));
    }

    @Test
    void parsesProductIgnoringFieldsTheOrderDoesNotUse() throws IOException {
        var client = clientFor(n -> Response.json(200, """
                {"id":"%s","name":"Teclado","description":"ABNT2","price":349.90,"stockQuantity":10}
                """.formatted(PRODUCT_ID)));

        var product = client.getProduct(PRODUCT_ID).orElseThrow();

        assertThat(product.id()).isEqualTo(PRODUCT_ID);
        assertThat(product.name()).isEqualTo("Teclado");
        assertThat(product.price()).isEqualByComparingTo("349.90");
    }

    @Test
    void parsesAvailability() throws IOException {
        var client = clientFor(n -> Response.json(200, """
                {"productId":"%s","requestedQuantity":3,"availableQuantity":2,"isAvailable":false}
                """.formatted(PRODUCT_ID)));

        var availability = client.checkAvailability(PRODUCT_ID, 3).orElseThrow();

        assertThat(availability.availableQuantity()).isEqualTo(2);
        assertThat(availability.isAvailable()).isFalse();
    }

    @Test
    void notFoundIsEmptyAndNotRetried() throws IOException {
        var client = clientFor(n -> Response.json(404, "{}"));

        assertThat(client.getProduct(PRODUCT_ID)).isEmpty();
        assertThat(requests).hasValue(1);
    }

    @Test
    void transientServerErrorIsRetried() throws IOException {
        var client = clientFor(n -> n < 3
                ? Response.json(503, "{}")
                : Response.json(200, "{\"id\":\"%s\",\"name\":\"Teclado\",\"price\":1}".formatted(PRODUCT_ID)));

        assertThat(client.getProduct(PRODUCT_ID)).isPresent();
        assertThat(requests).hasValue(3);
    }

    @Test
    void persistentServerErrorBecomesUnavailableAfterAllAttempts() throws IOException {
        var client = clientFor(n -> Response.json(500, "{}"));

        assertThatThrownBy(() -> client.getProduct(PRODUCT_ID)).isInstanceOf(CatalogUnavailableException.class);
        assertThat(requests).hasValue(3);
    }

    @Test
    void clientErrorIsNotRetried() throws IOException {
        var client = clientFor(n -> Response.json(400, "{}"));

        assertThatThrownBy(() -> client.checkAvailability(PRODUCT_ID, 0)).isInstanceOf(CatalogUnavailableException.class);
        assertThat(requests).hasValue(1);
    }

    @Test
    void emptyBodyIsUnavailable() throws IOException {
        var client = clientFor(n -> Response.json(200, ""));

        assertThatThrownBy(() -> client.getProduct(PRODUCT_ID)).isInstanceOf(CatalogUnavailableException.class);
    }

    @Test
    void slowCatalogTimesOutOnEveryAttempt() throws IOException {
        var client = clientFor(n -> Response.delayed(ATTEMPT_TIMEOUT.multipliedBy(4)));

        var startedAt = System.nanoTime();
        assertThatThrownBy(() -> client.getProduct(PRODUCT_ID)).isInstanceOf(CatalogUnavailableException.class);
        var elapsed = Duration.ofNanos(System.nanoTime() - startedAt);

        assertThat(requests).hasValue(3);
        // Três tentativas de 300 ms e as esperas: bem abaixo dos 1,2 s de uma única resposta lenta × 3.
        assertThat(elapsed).isLessThan(Duration.ofSeconds(3));
    }

    @Test
    void catalogDownIsUnavailable() throws IOException {
        int closedPort;
        try (var socket = new ServerSocket(0)) {
            closedPort = socket.getLocalPort();
        }
        var client = client(URI.create("http://127.0.0.1:" + closedPort));

        assertThatThrownBy(() -> client.getProduct(PRODUCT_ID))
                .isInstanceOf(CatalogUnavailableException.class)
                .hasMessage("O Catalog Service está indisponível.");
    }

    @Test
    void circuitOpensAndStopsCallingTheCatalog() throws IOException {
        var client = clientFor(n -> Response.json(500, "{}"));

        // 3 chamadas × 3 tentativas = 9 falhas; a 10ª (1ª tentativa da 4ª chamada) atinge o mínimo e
        // metade de falhas: o circuito abre e a segunda tentativa já é recusada sem requisição.
        for (var call = 0; call < 4; call++) {
            assertThatThrownBy(() -> client.getProduct(PRODUCT_ID)).isInstanceOf(CatalogUnavailableException.class);
        }
        assertThat(requests).hasValue(10);

        assertThatThrownBy(() -> client.getProduct(PRODUCT_ID)).isInstanceOf(CatalogUnavailableException.class);
        assertThat(requests).hasValue(10);
    }

    private static void respond(HttpExchange exchange, Response response) throws IOException {
        try (exchange) {
            if (response.delay() != null) {
                try {
                    Thread.sleep(response.delay().toMillis());
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return;
            }
            var body = response.body().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(response.status(), body.length == 0 ? -1 : body.length);
            if (body.length > 0) {
                exchange.getResponseBody().write(body);
            }
        }
    }

    private record Response(int status, String body, Duration delay) {

        static Response json(int status, String body) {
            return new Response(status, body, null);
        }

        static Response delayed(Duration delay) {
            return new Response(0, "", delay);
        }
    }
}
