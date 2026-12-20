package com.microcommerce.order.infrastructure.catalog;

import com.microcommerce.order.application.catalog.CatalogClient;
import com.microcommerce.order.application.catalog.CatalogUnavailableException;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.core.IntervalFunction;
import io.github.resilience4j.retry.Retry;
import io.github.resilience4j.retry.RetryConfig;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

/**
 * {@link CatalogClient} sobre HTTP, com {@link RestClient}: cliente síncrono do próprio Spring, que
 * herda a instrumentação de tracing e métricas do {@code RestClient.Builder} do Boot sem dependência
 * extra (o OpenFeign seria uma).
 *
 * <p>Resiliência, de fora para dentro, na mesma ordem do pipeline padrão do .NET:
 * <ol>
 *   <li><b>Retry</b>: até {@code maxAttempts} tentativas com espera exponencial, só para falhas
 *       transitórias (rede, timeout, 5xx, 408, 429). As duas chamadas são GET, idempotentes: repetir
 *       não duplica nada.</li>
 *   <li><b>Circuit breaker</b>: com metade das últimas 20 chamadas falhando (mínimo de 10), abre por
 *       15 s e falha na hora, sem esperar timeouts de um Catalog que está fora.</li>
 *   <li><b>Timeout por tentativa</b>: do próprio cliente HTTP ({@code attemptTimeout}).</li>
 * </ol>
 * 404 não é falha: o produto não existe, e o resultado é vazio. Qualquer outra falha vira
 * {@link CatalogUnavailableException}, que a API traduz em 503.
 */
@Component
class CatalogHttpClient implements CatalogClient {

    private static final Logger log = LoggerFactory.getLogger(CatalogHttpClient.class);

    private final RestClient restClient;
    private final Retry retry;
    private final CircuitBreaker circuitBreaker;

    CatalogHttpClient(RestClient.Builder builder, CatalogClientProperties properties) {
        var requestFactory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(properties.connectTimeout()).build());
        requestFactory.setReadTimeout(properties.attemptTimeout());

        this.restClient = builder
                .baseUrl(properties.baseUrl().toString())
                .requestFactory(requestFactory)
                .build();

        this.retry = Retry.of("catalog", RetryConfig.custom()
                .maxAttempts(properties.maxAttempts())
                .intervalFunction(IntervalFunction.ofExponentialBackoff(properties.retryBackoff(), 2.0))
                .retryExceptions(TransientCatalogFailure.class)
                .build());

        this.circuitBreaker = CircuitBreaker.of("catalog", CircuitBreakerConfig.custom()
                .slidingWindowSize(20)
                .minimumNumberOfCalls(10)
                .failureRateThreshold(50)
                .waitDurationInOpenState(Duration.ofSeconds(15))
                .permittedNumberOfCallsInHalfOpenState(3)
                .recordExceptions(TransientCatalogFailure.class)
                .build());
    }

    // URIs como template: a métrica http.client.requests usa o template como label ("uri"), e não o
    // caminho com o UUID do produto, que criaria uma série por produto.
    @Override
    public Optional<CatalogProduct> getProduct(UUID productId) {
        return get(CatalogProduct.class, "/api/products/{id}", productId);
    }

    @Override
    public Optional<CatalogAvailability> checkAvailability(UUID productId, int quantity) {
        return get(CatalogAvailability.class, "/api/products/{id}/availability?quantity={quantity}", productId, quantity);
    }

    private <T> Optional<T> get(Class<T> type, String uriTemplate, Object... variables) {
        var uri = uriTemplate;
        Supplier<Optional<T>> attempt = () -> attempt(type, uriTemplate, variables);
        try {
            return Retry.decorateSupplier(retry, CircuitBreaker.decorateSupplier(circuitBreaker, attempt)).get();
        } catch (TransientCatalogFailure e) {
            log.warn("Falha ao consultar o Catalog Service em {}: {}", uri, e.getMessage());
            throw new CatalogUnavailableException("O Catalog Service está indisponível.", e.getCause());
        } catch (CallNotPermittedException e) {
            log.warn("Circuito do Catalog Service aberto; chamada a {} recusada sem tentar", uri);
            throw new CatalogUnavailableException("O Catalog Service está indisponível.", e);
        }
    }

    private <T> Optional<T> attempt(Class<T> type, String uri, Object... variables) {
        T body;
        try {
            body = restClient.get().uri(uri, variables).retrieve().body(type);
        } catch (HttpStatusCodeException e) {
            var status = e.getStatusCode();
            if (status.value() == HttpStatus.NOT_FOUND.value()) {
                return Optional.empty();
            }
            if (status.is5xxServerError()
                    || status.value() == HttpStatus.REQUEST_TIMEOUT.value()
                    || status.value() == HttpStatus.TOO_MANY_REQUESTS.value()) {
                throw new TransientCatalogFailure("o Catalog respondeu " + status.value(), e);
            }
            log.warn("Catalog Service respondeu {} para {}", status.value(), uri);
            throw new CatalogUnavailableException("O Catalog Service respondeu " + status.value() + ".", e);
        } catch (ResourceAccessException e) {
            // Conexão recusada, timeout, conexão interrompida.
            throw new TransientCatalogFailure(e.getMessage(), e);
        }

        if (body == null) {
            throw new CatalogUnavailableException("O Catalog Service retornou uma resposta vazia.");
        }
        return Optional.of(body);
    }

    /** Falha que vale repetir e que conta para o circuit breaker. Não sai desta classe. */
    private static final class TransientCatalogFailure extends RuntimeException {

        TransientCatalogFailure(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
