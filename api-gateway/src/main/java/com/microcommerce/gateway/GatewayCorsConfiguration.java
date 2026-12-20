package com.microcommerce.gateway;

import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.cloud.gateway.handler.RoutePredicateHandlerMapping;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.reactive.CorsUtils;
import org.springframework.web.cors.reactive.DefaultCorsProcessor;
import org.springframework.web.server.ServerWebExchange;

/**
 * CORS com o comportamento do ASP.NET da versão .NET: uma requisição de origem não liberada segue para o
 * serviço, só que <b>sem</b> os headers CORS; quem a bloqueia é o navegador. O padrão do Spring é
 * responder 403 no próprio gateway.
 *
 * <p>A diferença aparece com o front servido de outra origem, atrás do proxy do Vite (modo documentado
 * no front para quando a porta 5173 está ocupada): o proxy repassa o {@code Origin} do navegador, e o
 * Spring recusaria os POST e PUT que o gateway .NET aceita. As origens liberadas (CORS de verdade, para
 * o navegador) continuam as mesmas, em {@code globalcors}.
 */
@Configuration(proxyBeanMethods = false)
class GatewayCorsConfiguration {

    @Bean
    static BeanPostProcessor lenientCorsForRoutes() {
        return new BeanPostProcessor() {
            @Override
            public Object postProcessAfterInitialization(Object bean, String beanName) {
                if (bean instanceof RoutePredicateHandlerMapping mapping) {
                    mapping.setCorsProcessor(new PassThroughCorsProcessor());
                }
                return bean;
            }
        };
    }

    /** Aplica a política normalmente; só não recusa a requisição real de origem não liberada. */
    static class PassThroughCorsProcessor extends DefaultCorsProcessor {

        @Override
        public boolean process(CorsConfiguration config, ServerWebExchange exchange) {
            var accepted = super.process(config, exchange);
            // Preflight de origem não liberada: termina aqui, sem headers CORS (o navegador bloqueia).
            return accepted || !CorsUtils.isPreFlightRequest(exchange.getRequest());
        }

        @Override
        protected void rejectRequest(ServerHttpResponse response) {
            // Sem 403: a resposta só não leva os headers CORS.
        }
    }
}
