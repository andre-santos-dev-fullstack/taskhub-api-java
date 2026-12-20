package com.microcommerce.gateway;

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
 * {@code Unhealthy} (503). O painel de integrações do front chama o gateway direto e lê esse corpo.
 *
 * <p>O gateway não tem dependências próprias: live e ready respondem igual, e o estado dos serviços
 * de destino não entra aqui (cada um tem o próprio health check). Não são encaminhados a nenhum serviço.
 */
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
