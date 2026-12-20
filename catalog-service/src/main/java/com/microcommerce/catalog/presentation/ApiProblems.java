package com.microcommerce.catalog.presentation;

import java.net.URI;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;

/**
 * ProblemDetails (RFC 9457) no mesmo formato do ASP.NET, que o front já interpreta: {@code type}
 * apontando para a seção da RFC 9110, {@code title} padrão do status e, nos erros de validação,
 * {@code errors} com as mensagens por campo.
 */
final class ApiProblems {

    static final String VALIDATION_TITLE = "One or more validation errors occurred.";

    private static final Map<HttpStatus, String> RFC_SECTIONS = Map.of(
            HttpStatus.BAD_REQUEST, "15.5.1",
            HttpStatus.NOT_FOUND, "15.5.5",
            HttpStatus.UNPROCESSABLE_ENTITY, "15.5.21",
            HttpStatus.INTERNAL_SERVER_ERROR, "15.6.1",
            HttpStatus.SERVICE_UNAVAILABLE, "15.6.4");

    private ApiProblems() {
    }

    static ProblemDetail of(HttpStatus status, String title, String detail) {
        var problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setTitle(title);
        var section = RFC_SECTIONS.get(status);
        if (section != null) {
            problem.setType(URI.create("https://tools.ietf.org/html/rfc9110#section-" + section));
        }
        return problem;
    }

    static ProblemDetail notFound() {
        return of(HttpStatus.NOT_FOUND, "Not Found", null);
    }

    /** 400 de formato: campo (em PascalCase, como as chaves do ASP.NET) → mensagens. */
    static ProblemDetail validation(Map<String, List<String>> errors) {
        var problem = of(HttpStatus.BAD_REQUEST, VALIDATION_TITLE, null);
        problem.setProperty("errors", errors);
        return problem;
    }

    /** "items[0].quantity" → "Items[0].Quantity": o nome da propriedade como o C# a declara. */
    static String pascalCase(String path) {
        var result = new StringBuilder(path.length());
        var capitalizeNext = true;
        for (var c : path.toCharArray()) {
            result.append(capitalizeNext ? Character.toUpperCase(c) : c);
            capitalizeNext = c == '.';
        }
        return result.toString();
    }
}
