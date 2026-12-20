package com.microcommerce.catalog.presentation;

import io.swagger.v3.oas.annotations.Hidden;
import org.springframework.boot.actuate.health.HealthComponent;
import org.springframework.boot.actuate.health.HealthEndpoint;
import org.springframework.boot.actuate.health.Status;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Health checks no formato do ASP.NET: corpo em texto puro, {@code Healthy} (200) ou
 * {@code Unhealthy} (503). O painel de integrações do front lê esse corpo, e as duas implementações
 * do MicroCommerce atendem o mesmo front.
 *
 * <p>Os checks são os do Actuator, sem duplicação: {@code /health/live} usa o grupo liveness,
 * {@code /health/ready} o grupo readiness (PostgreSQL) e {@code /health} todos os indicadores.
 */
@Hidden
@RestController
class HealthTextController {

    private final HealthEndpoint healthEndpoint;

    HealthTextController(HealthEndpoint healthEndpoint) {
        this.healthEndpoint = healthEndpoint;
    }

    @GetMapping("/health/live")
    ResponseEntity<String> live() {
        return respond(healthEndpoint.healthForPath("liveness"));
    }

    @GetMapping("/health/ready")
    ResponseEntity<String> ready() {
        return respond(healthEndpoint.healthForPath("readiness"));
    }

    @GetMapping("/health")
    ResponseEntity<String> health() {
        return respond(healthEndpoint.health());
    }

    /** Content-Type fixo, sem negociar com o Accept: o front pede JSON e recebe texto, como no ASP.NET. */
    private static ResponseEntity<String> respond(HealthComponent health) {
        return health != null && Status.UP.equals(health.getStatus())
                ? ResponseEntity.ok().contentType(MediaType.TEXT_PLAIN).body("Healthy")
                : ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).contentType(MediaType.TEXT_PLAIN).body("Unhealthy");
    }
}
