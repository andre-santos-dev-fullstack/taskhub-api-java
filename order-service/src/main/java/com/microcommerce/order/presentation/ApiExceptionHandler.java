package com.microcommerce.order.presentation;

import com.fasterxml.jackson.databind.JsonMappingException;
import com.microcommerce.order.application.OrderRejectedException;
import com.microcommerce.order.application.catalog.CatalogUnavailableException;
import com.microcommerce.order.domain.DomainException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.TypeMismatchException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.lang.Nullable;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * Traduz exceções em ProblemDetails no formato do ASP.NET:
 * <ul>
 *   <li>payload inválido → 400 com {@code errors} por campo;</li>
 *   <li>regra de negócio violada ({@link DomainException}) → 400 com a mensagem em {@code detail};</li>
 *   <li>pedido recusado (produto inexistente, estoque insuficiente) → 422 com os motivos;</li>
 *   <li>Catalog indisponível → 503;</li>
 *   <li>id que não é UUID na rota → 404, como a restrição {@code {id:guid}} do .NET;</li>
 *   <li>qualquer outra falha → 500, sem detalhes internos na resposta.</li>
 * </ul>
 * As demais exceções do Spring MVC (405, 415...) seguem o tratamento da classe base, com o
 * {@code type} e o {@code title} ajustados em {@link #handleExceptionInternal}.
 */
@RestControllerAdvice
class ApiExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    @ExceptionHandler(DomainException.class)
    ResponseEntity<ProblemDetail> handleDomain(DomainException ex) {
        return ResponseEntity.badRequest()
                .body(ApiProblems.of(HttpStatus.BAD_REQUEST, "Regra de negócio violada.", ex.getMessage()));
    }

    /** Válido no formato, recusado pelo catálogo: 422 com todos os motivos em {@code errors}. */
    @ExceptionHandler(OrderRejectedException.class)
    ResponseEntity<ProblemDetail> handleRejected(OrderRejectedException ex) {
        var problem = ApiProblems.of(HttpStatus.UNPROCESSABLE_ENTITY, "Pedido recusado.", ex.getMessage());
        problem.setProperty("errors", ex.getErrors());
        return ResponseEntity.unprocessableEntity().body(problem);
    }

    @ExceptionHandler(CatalogUnavailableException.class)
    ResponseEntity<ProblemDetail> handleCatalogUnavailable(CatalogUnavailableException ex) {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .body(ApiProblems.of(HttpStatus.SERVICE_UNAVAILABLE, "Catálogo indisponível.",
                        "Não foi possível validar os produtos no momento. Tente novamente em instantes."));
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<ProblemDetail> handleUnexpected(Exception ex) {
        log.error("Erro não tratado", ex);
        return ResponseEntity.internalServerError()
                .body(ApiProblems.of(HttpStatus.INTERNAL_SERVER_ERROR,
                        "An error occurred while processing your request.", null));
    }

    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(
            MethodArgumentNotValidException ex, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        Map<String, List<String>> errors = ex.getBindingResult().getFieldErrors().stream()
                .collect(Collectors.groupingBy(
                        error -> ApiProblems.pascalCase(error.getField()),
                        LinkedHashMap::new,
                        Collectors.mapping(error -> error.getDefaultMessage(), Collectors.toList())));

        return ResponseEntity.badRequest().body(ApiProblems.validation(errors));
    }

    /** JSON malformado ou com tipo errado: o ASP.NET aponta o caminho do JSON ("$.price"). */
    @Override
    protected ResponseEntity<Object> handleHttpMessageNotReadable(
            HttpMessageNotReadableException ex, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        var errors = new LinkedHashMap<String, List<String>>();
        if (ex.getCause() instanceof JsonMappingException mapping && !mapping.getPath().isEmpty()) {
            var path = mapping.getPath().stream()
                    .map(ref -> ref.getFieldName() != null ? "." + ref.getFieldName() : "[" + ref.getIndex() + "]")
                    .collect(Collectors.joining("", "$", ""));
            errors.put(path, List.of("The JSON value could not be converted. Path: " + path + "."));
        } else {
            errors.put("$", List.of("The request body is not valid JSON."));
        }
        errors.put("request", List.of("The request field is required."));

        return ResponseEntity.badRequest().body(ApiProblems.validation(errors));
    }

    @Override
    protected ResponseEntity<Object> handleTypeMismatch(
            TypeMismatchException ex, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        if (ex instanceof MethodArgumentTypeMismatchException mismatch) {
            if (mismatch.getParameter().hasParameterAnnotation(PathVariable.class)) {
                return ResponseEntity.status(HttpStatus.NOT_FOUND).body(ApiProblems.notFound());
            }
            var errors = Map.of(mismatch.getName(),
                    List.of("The value '" + mismatch.getValue() + "' is not valid."));
            return ResponseEntity.badRequest().body(ApiProblems.validation(errors));
        }
        return super.handleTypeMismatch(ex, headers, status, request);
    }

    @Override
    protected ResponseEntity<Object> handleExceptionInternal(
            Exception ex, @Nullable Object body, HttpHeaders headers, HttpStatusCode statusCode, WebRequest request) {
        if (body instanceof ProblemDetail problem && HttpStatus.resolve(statusCode.value()) instanceof HttpStatus status) {
            var normalized = ApiProblems.of(status, status.getReasonPhrase(), null);
            normalized.setDetail(problem.getDetail());
            body = normalized;
        }
        return super.handleExceptionInternal(ex, body, headers, statusCode, request);
    }
}
