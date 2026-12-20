package com.microcommerce.catalog.presentation;

import io.micrometer.tracing.Tracer;
import org.springframework.core.MethodParameter;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyAdvice;

/**
 * Acrescenta {@code traceId} a todo ProblemDetail, como o ASP.NET faz na versão .NET: o identificador
 * do trace no formato W3C ({@code 00-<trace>-<span>-<flags>}), para achar a requisição no Tempo a
 * partir de um erro recebido pelo cliente.
 */
@RestControllerAdvice
class ProblemDetailTraceId implements ResponseBodyAdvice<Object> {

    private final Tracer tracer;

    ProblemDetailTraceId(Tracer tracer) {
        this.tracer = tracer;
    }

    @Override
    public boolean supports(MethodParameter returnType, Class<? extends HttpMessageConverter<?>> converterType) {
        return true;
    }

    @Override
    public Object beforeBodyWrite(Object body, MethodParameter returnType, MediaType contentType,
            Class<? extends HttpMessageConverter<?>> converterType, ServerHttpRequest request, ServerHttpResponse response) {
        var span = tracer.currentSpan();
        if (body instanceof ProblemDetail problem && span != null) {
            var context = span.context();
            problem.setProperty("traceId", "00-%s-%s-%s".formatted(
                    context.traceId(), context.spanId(), Boolean.TRUE.equals(context.sampled()) ? "01" : "00"));
        }
        return body;
    }
}
