package com.microcommerce.gateway;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Serviço de destino falso (servidor HTTP do JDK): responde 200 com um JSON simples e registra cada
 * requisição que o gateway encaminhou, para os testes conferirem caminho, método, corpo e headers.
 */
final class DownstreamStub implements AutoCloseable {

    record Forwarded(String method, String pathAndQuery, Map<String, List<String>> headers, String body) {

        String header(String name) {
            return headers.entrySet().stream()
                    .filter(entry -> entry.getKey().equalsIgnoreCase(name))
                    .map(entry -> entry.getValue().getFirst())
                    .findFirst()
                    .orElse(null);
        }
    }

    private final HttpServer server;
    private final List<Forwarded> forwarded = new CopyOnWriteArrayList<>();

    /** Quando definido, o serviço devolve este X-Correlation-Id (como o Order faz). */
    volatile String correlationIdToReturn;

    DownstreamStub() {
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        server.createContext("/", exchange -> {
            try (exchange) {
                var uri = exchange.getRequestURI();
                var pathAndQuery = uri.getRawQuery() == null ? uri.getRawPath() : uri.getRawPath() + "?" + uri.getRawQuery();
                var body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                forwarded.add(new Forwarded(exchange.getRequestMethod(), pathAndQuery, Map.copyOf(exchange.getRequestHeaders()), body));

                if (correlationIdToReturn != null) {
                    exchange.getResponseHeaders().add(CorrelationIdFilter.HEADER_NAME, correlationIdToReturn);
                }
                var response = "{\"ok\":true}".getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, response.length);
                exchange.getResponseBody().write(response);
            }
        });
        server.start();
    }

    String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    List<Forwarded> forwarded() {
        return forwarded;
    }

    Forwarded single(String pathAndQuery) {
        var matches = forwarded.stream().filter(f -> f.pathAndQuery().equals(pathAndQuery)).toList();
        if (matches.size() != 1) {
            throw new AssertionError("Esperava 1 requisição para " + pathAndQuery + ", houve " + matches.size());
        }
        return matches.getFirst();
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
