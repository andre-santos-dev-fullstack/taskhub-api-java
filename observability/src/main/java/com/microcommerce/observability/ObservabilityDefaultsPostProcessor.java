package com.microcommerce.observability;

import java.io.IOException;
import java.io.UncheckedIOException;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.env.EnvironmentPostProcessor;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.support.ResourcePropertySource;

/**
 * Acrescenta {@code microcommerce-observability.properties} ao final das fontes de configuração: os
 * padrões de telemetria valem para os quatro serviços sem repetição, e qualquer um deles pode
 * sobrescrevê-los no próprio application.yml ou por variável de ambiente.
 *
 * <p>Roda antes da configuração do logging, então o formato JSON dos logs já vale desde o início.
 */
public class ObservabilityDefaultsPostProcessor implements EnvironmentPostProcessor {

    private static final String RESOURCE = "microcommerce-observability.properties";

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        try {
            environment.getPropertySources().addLast(
                    new ResourcePropertySource("microcommerceObservabilityDefaults", new ClassPathResource(RESOURCE)));
        } catch (IOException e) {
            throw new UncheckedIOException("Não foi possível ler " + RESOURCE, e);
        }
    }
}
