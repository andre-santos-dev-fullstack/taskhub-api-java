package com.microcommerce.gateway;

import io.micrometer.common.KeyValue;
import java.util.UUID;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.http.server.reactive.observation.ServerRequestObservationContext;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/**
 * Garante um {@code X-Correlation-Id} em toda requisição encaminhada: repassa o do cliente ou gera um
 * novo, e o devolve na resposta. Os serviços usam o valor nos logs e nos eventos.
 *
 * <p>Na resposta, só acrescenta o header se o serviço não o devolveu (o Order devolve): nunca duplica.
 */
@Component
class CorrelationIdFilter implements GlobalFilter, Ordered {

    static final String HEADER_NAME = "X-Correlation-Id";

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        var incoming = exchange.getRequest().getHeaders().getFirst(HEADER_NAME);
        var correlationId = incoming == null || incoming.isBlank() ? UUID.randomUUID().toString() : incoming;

        // Liga o CorrelationId ao trace: no Tempo, ele vira um atributo pesquisável do span da requisição.
        ServerRequestObservationContext.findCurrent(exchange.getAttributes()).ifPresent(context ->
                context.addHighCardinalityKeyValue(KeyValue.of("correlation.id", correlationId)));

        var request = incoming == null || incoming.isBlank()
                ? exchange.getRequest().mutate().header(HEADER_NAME, correlationId).build()
                : exchange.getRequest();

        var response = exchange.getResponse();
        response.beforeCommit(() -> {
            if (!response.getHeaders().containsKey(HEADER_NAME)) {
                response.getHeaders().set(HEADER_NAME, correlationId);
            }
            return Mono.empty();
        });

        return chain.filter(exchange.mutate().request(request).build());
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE;
    }
}
