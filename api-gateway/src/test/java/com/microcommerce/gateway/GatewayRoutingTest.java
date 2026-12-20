package com.microcommerce.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;

/** Gateway real, com Catalog e Order falsos: roteamento, Host, 404, correlação e CORS. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class GatewayRoutingTest {

    private static final String CORRELATION = CorrelationIdFilter.HEADER_NAME;
    private static final String ALLOWED_ORIGIN = "http://localhost:5173";

    private static final DownstreamStub CATALOG = new DownstreamStub();
    private static final DownstreamStub ORDER = new DownstreamStub();

    @DynamicPropertySource
    static void downstreams(DynamicPropertyRegistry registry) {
        registry.add("CATALOG_SERVICE_URL", CATALOG::url);
        registry.add("ORDER_SERVICE_URL", ORDER::url);
    }

    @AfterAll
    static void stopDownstreams() {
        CATALOG.close();
        ORDER.close();
    }

    @Autowired
    private WebTestClient http;

    private int forwardedCount() {
        return CATALOG.forwarded().size() + ORDER.forwarded().size();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/products", "/api/products/{id}", "/api/products/{id}/availability?quantity=2"})
    void productRoutesGoToCatalogWithPathAndQuery(String template) {
        var path = template.replace("{id}", UUID.randomUUID().toString());

        http.get().uri(path).exchange().expectStatus().isOk();

        assertThat(CATALOG.single(path).method()).isEqualTo("GET");
    }

    @Test
    void orderRoutesGoToOrderWithMethodAndBody() {
        var path = "/api/orders/" + UUID.randomUUID() + "/cancel";

        http.post().uri(path).contentType(MediaType.APPLICATION_JSON).bodyValue("{\"reason\":\"teste\"}")
                .exchange().expectStatus().isOk();

        var forwarded = ORDER.single(path);
        assertThat(forwarded.method()).isEqualTo("POST");
        assertThat(forwarded.body()).contains("teste");
    }

    /** Sem isso, o serviço montaria o header Location com o próprio endereço interno. */
    @Test
    void forwardedRequestsKeepTheGatewayHost() {
        var path = "/api/orders/" + UUID.randomUUID();

        var result = http.get().uri(path).exchange().expectStatus().isOk().returnResult(String.class);

        var gatewayHost = result.getUrl().getAuthority();
        assertThat(ORDER.single(path).header(HttpHeaders.HOST)).isEqualTo(gatewayHost);
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/unknown", "/api/notifications", "/products"})
    void unmappedPathsReturn404WithoutForwarding(String path) {
        var before = forwardedCount();

        http.get().uri(path).exchange().expectStatus().isNotFound();

        assertThat(forwardedCount()).isEqualTo(before);
    }

    @Test
    void withoutCorrelationIdTheGatewayGeneratesOneAndReturnsIt() {
        var path = "/api/products/" + UUID.randomUUID();

        var returned = http.get().uri(path).exchange()
                .expectHeader().valueMatches(CORRELATION, "[0-9a-f-]{36}")
                .returnResult(String.class).getResponseHeaders().get(CORRELATION);

        assertThat(returned).hasSize(1);
        assertThat(CATALOG.single(path).header(CORRELATION)).isEqualTo(returned.getFirst());
    }

    @Test
    void withCorrelationIdTheGatewayForwardsTheSameValue() {
        var path = "/api/products/" + UUID.randomUUID();
        var correlationId = UUID.randomUUID().toString();

        http.get().uri(path).header(CORRELATION, correlationId).exchange()
                .expectHeader().valueEquals(CORRELATION, correlationId);

        assertThat(CATALOG.single(path).header(CORRELATION)).isEqualTo(correlationId);
    }

    @Test
    void whenTheServiceReturnsTheCorrelationIdItIsNotDuplicated() {
        var correlationId = UUID.randomUUID().toString();
        ORDER.correlationIdToReturn = correlationId;
        try {
            var returned = http.get().uri("/api/orders/" + UUID.randomUUID()).header(CORRELATION, correlationId)
                    .exchange().returnResult(String.class).getResponseHeaders().get(CORRELATION);

            assertThat(returned).containsExactly(correlationId);
        } finally {
            ORDER.correlationIdToReturn = null;
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"/health/live", "/health/ready", "/health"})
    void healthEndpointsAnswerHealthyWithoutForwarding(String path) {
        var before = forwardedCount();

        http.get().uri(path).accept(MediaType.APPLICATION_JSON, MediaType.APPLICATION_PROBLEM_JSON).exchange()
                .expectStatus().isOk()
                .expectBody(String.class).isEqualTo("Healthy");

        assertThat(forwardedCount()).isEqualTo(before);
    }

    @Test
    void preflightFromAllowedOriginIsAnsweredByTheGateway() {
        var before = forwardedCount();

        http.method(HttpMethod.OPTIONS).uri("/api/orders")
                .header(HttpHeaders.ORIGIN, ALLOWED_ORIGIN)
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST")
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, "content-type")
                .exchange()
                .expectStatus().is2xxSuccessful()
                .expectHeader().valueEquals(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, ALLOWED_ORIGIN)
                .expectHeader().value(HttpHeaders.ACCESS_CONTROL_ALLOW_METHODS, methods -> assertThat(methods).contains("POST"));

        assertThat(forwardedCount()).as("o preflight não chega aos serviços").isEqualTo(before);
    }

    @Test
    void preflightFromUnknownOriginGetsNoCorsHeaders() {
        http.method(HttpMethod.OPTIONS).uri("/api/orders")
                .header(HttpHeaders.ORIGIN, "https://site-desconhecido.example")
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST")
                .exchange()
                .expectHeader().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN);
    }

    /**
     * Como o ASP.NET: a requisição de origem não liberada chega ao serviço, só sem headers CORS (quem
     * bloqueia é o navegador). É o caso do front atrás do proxy do Vite, que repassa o Origin.
     */
    @Test
    void requestFromUnknownOriginIsForwardedWithoutCorsHeaders() {
        var path = "/api/orders/" + UUID.randomUUID() + "/cancel";

        http.post().uri(path).header(HttpHeaders.ORIGIN, "http://localhost:5174")
                .contentType(MediaType.APPLICATION_JSON).bodyValue("{}")
                .exchange()
                .expectStatus().isOk()
                .expectHeader().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN);

        assertThat(ORDER.single(path).method()).isEqualTo("POST");
    }

    @Test
    void simpleRequestFromAllowedOriginExposesCorrelationAndLocation() {
        http.get().uri("/api/products").header(HttpHeaders.ORIGIN, ALLOWED_ORIGIN).exchange()
                .expectHeader().valueEquals(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, ALLOWED_ORIGIN)
                .expectHeader().value(HttpHeaders.ACCESS_CONTROL_EXPOSE_HEADERS, exposed -> {
                    assertThat(exposed).contains(CORRELATION);
                    assertThat(exposed).contains(HttpHeaders.LOCATION);
                });
    }
}
