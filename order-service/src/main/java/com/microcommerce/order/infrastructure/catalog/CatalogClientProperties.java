package com.microcommerce.order.infrastructure.catalog;

import java.net.URI;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Configuração da chamada ao Catalog Service ({@code catalog.*}).
 *
 * <p>Com os padrões, o pior caso de uma chamada é 3 tentativas de 3 s mais as esperas (200 ms e
 * 400 ms): menos de 10 s, o mesmo limite total da versão .NET.
 *
 * @param baseUrl        endereço do Catalog
 * @param attemptTimeout tempo máximo de cada tentativa, até a resposta chegar
 * @param connectTimeout tempo máximo para abrir a conexão
 * @param maxAttempts    tentativas no total (a primeira e as novas tentativas)
 * @param retryBackoff   espera antes da segunda tentativa; dobra a cada nova tentativa
 */
@ConfigurationProperties("catalog")
public record CatalogClientProperties(
        URI baseUrl,
        @DefaultValue("3s") Duration attemptTimeout,
        @DefaultValue("2s") Duration connectTimeout,
        @DefaultValue("3") int maxAttempts,
        @DefaultValue("200ms") Duration retryBackoff) {
}
