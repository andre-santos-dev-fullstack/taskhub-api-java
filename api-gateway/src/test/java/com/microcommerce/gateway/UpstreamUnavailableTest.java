package com.microcommerce.gateway;

import java.io.IOException;
import java.net.ServerSocket;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;

/** Serviço de destino fora do ar (porta fechada): 502, como o YARP na versão .NET. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class UpstreamUnavailableTest {

    @DynamicPropertySource
    static void downstreamsDown(DynamicPropertyRegistry registry) throws IOException {
        int closedPort;
        try (var socket = new ServerSocket(0)) {
            closedPort = socket.getLocalPort();
        }
        registry.add("CATALOG_SERVICE_URL", () -> "http://127.0.0.1:" + closedPort);
        registry.add("ORDER_SERVICE_URL", () -> "http://127.0.0.1:" + closedPort);
    }

    @Autowired
    private WebTestClient http;

    @Test
    void unavailableServiceReturnsBadGatewayWithCorrelationId() {
        http.get().uri("/api/products").exchange()
                .expectStatus().isEqualTo(502)
                .expectHeader().exists(CorrelationIdFilter.HEADER_NAME);
        http.post().uri("/api/orders").exchange()
                .expectStatus().isEqualTo(502);
    }

    /** O gateway não depende dos serviços para estar pronto: cada um tem o próprio health check. */
    @Test
    void gatewayStaysReadyWhileServicesAreDown() {
        http.get().uri("/health/ready").exchange().expectStatus().isOk();
    }
}
