package com.microcommerce.order.presentation;

import com.microcommerce.order.application.CorrelationContext;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Lê o header {@code X-Correlation-Id} (ou gera um novo, se faltar ou não for UUID), devolve-o na
 * resposta e o coloca no MDC, para aparecer em todos os logs da requisição. Também é o
 * {@link CorrelationContext} da aplicação: o valor da requisição atual vai no evento publicado.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
class CorrelationIdFilter extends OncePerRequestFilter implements CorrelationContext {

    static final String HEADER_NAME = "X-Correlation-Id";
    static final String MDC_KEY = "correlationId";
    private static final String ATTRIBUTE = CorrelationIdFilter.class.getName();

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        var correlationId = parse(request.getHeader(HEADER_NAME));

        request.setAttribute(ATTRIBUTE, correlationId);
        response.setHeader(HEADER_NAME, correlationId.toString());
        MDC.put(MDC_KEY, correlationId.toString());
        try {
            chain.doFilter(request, response);
        } finally {
            MDC.remove(MDC_KEY);
        }
    }

    /** Fora de uma requisição (ex.: tarefa em segundo plano), um identificador novo. */
    @Override
    public UUID correlationId() {
        var attributes = RequestContextHolder.getRequestAttributes();
        if (attributes != null
                && attributes.getAttribute(ATTRIBUTE, RequestAttributes.SCOPE_REQUEST) instanceof UUID current) {
            return current;
        }
        return UUID.randomUUID();
    }

    private static UUID parse(String header) {
        if (header != null) {
            try {
                return UUID.fromString(header.trim());
            } catch (IllegalArgumentException ignored) {
                // Valor que não é UUID: gera um novo, como a versão .NET.
            }
        }
        return UUID.randomUUID();
    }
}
