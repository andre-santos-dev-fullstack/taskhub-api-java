package com.microcommerce.order.presentation;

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
 * Health checks no formato do ASP.NET: corpo em texto puro, {@code Healthy}, {@code Degraded} ou
 * {@code Unhealthy}. O painel de integrações e o acompanhamento de pedido do front leem esse corpo, e
 * as duas implementações do MicroCommerce atendem o mesmo front.
 *
 * <p>Os checks são os do Actuator, sem duplicação: {@code /health/live} usa o grupo liveness,
 * {@code /health/ready} o grupo readiness (PostgreSQL) e {@code /health} todos os indicadores,
 * incluindo os eventos represados no outbox, que só degradam. Para o front, Degraded aqui significa
 * "há eventos esperando entrega há mais de 30 s"; por isso a queda do broker não entra direto: ela
 * aparece por esse sinal, como na versão .NET.
 */
@Hidden
@RestController
class HealthTextController {

    private static final String DEGRADED = "DEGRADED";

    private final HealthEndpoint healthEndpoint;

    HealthTextController(HealthEndpoint healthEndpoint) {
        this.healthEndpoint = healthEndpoint;
    }

    @GetMapping("/health/live")
    ResponseEntity<String> live() {
        return respond(healthEndpoint.healthForPath("liveness"), false);
    }

    /** Degraded conta como não pronto (503), como na versão .NET. */
    @GetMapping("/health/ready")
    ResponseEntity<String> ready() {
        return respond(healthEndpoint.healthForPath("readiness"), false);
    }

    /** Visão geral: Degraded responde 200. */
    @GetMapping("/health")
    ResponseEntity<String> health() {
        return respond(healthEndpoint.health(), true);
    }

    /** Content-Type fixo, sem negociar com o Accept: o front pede JSON e recebe texto, como no ASP.NET. */
    private static ResponseEntity<String> respond(HealthComponent health, boolean degradedIsOk) {
        var status = health == null ? Status.UNKNOWN : health.getStatus();

        if (Status.UP.equals(status)) {
            return ResponseEntity.ok().contentType(MediaType.TEXT_PLAIN).body("Healthy");
        }
        if (DEGRADED.equals(status.getCode())) {
            return ResponseEntity.status(degradedIsOk ? HttpStatus.OK : HttpStatus.SERVICE_UNAVAILABLE).contentType(MediaType.TEXT_PLAIN).body("Degraded");
        }
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).contentType(MediaType.TEXT_PLAIN).body("Unhealthy");
    }
}
