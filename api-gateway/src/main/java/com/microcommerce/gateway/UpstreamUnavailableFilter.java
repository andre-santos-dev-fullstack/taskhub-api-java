package com.microcommerce.gateway;

import java.net.ConnectException;
import java.net.UnknownHostException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.cloud.gateway.route.Route;
import org.springframework.cloud.gateway.support.ServerWebExchangeUtils;
import org.springframework.core.Ordered;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/**
 * Serviço de destino fora do ar (conexão recusada, timeout de conexão, nome que não resolve): responde
 * <b>502 Bad Gateway</b>, como o YARP na versão .NET, em vez do 500 genérico. O front trata 502 como
 * "serviço indisponível". Resposta que não chega no prazo continua sendo 504, do próprio gateway.
 */
@Component
class UpstreamUnavailableFilter implements GlobalFilter, Ordered {

    private static final Logger log = LoggerFactory.getLogger(UpstreamUnavailableFilter.class);

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        return chain.filter(exchange).onErrorResume(UpstreamUnavailableFilter::isConnectionFailure, error -> {
            Route route = exchange.getAttribute(ServerWebExchangeUtils.GATEWAY_ROUTE_ATTR);
            log.warn("Serviço de destino indisponível (rota {}): {}",
                    route == null ? "?" : route.getId(), error.getMessage());

            var response = exchange.getResponse();
            if (response.isCommitted()) {
                return Mono.error(error);
            }
            response.setStatusCode(HttpStatus.BAD_GATEWAY);
            return response.setComplete();
        });
    }

    /** ConnectException cobre conexão recusada e o timeout de conexão do Netty. */
    private static boolean isConnectionFailure(Throwable error) {
        for (var cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof ConnectException || cause instanceof UnknownHostException) {
                return true;
            }
        }
        return false;
    }

    /** Logo depois do CorrelationIdFilter: a resposta 502 também leva o X-Correlation-Id. */
    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE + 1;
    }
}
