package com.microcommerce.notification;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

// Métricas e tracing ligados: nos testes, o Spring Boot os desliga por padrão.
@AutoConfigureObservability
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class HealthProbesTest {

    @Autowired
    private MockMvc mvc;

    @Test
    void actuatorProbesAreUp() throws Exception {
        mvc.perform(get("/actuator/health/liveness")).andExpect(status().isOk());
        mvc.perform(get("/actuator/health/readiness")).andExpect(status().isOk());
    }

    /** Formato do ASP.NET, lido pelo painel do front, que manda Accept de JSON mesmo aqui. */
    @ParameterizedTest
    @ValueSource(strings = {"/health", "/health/ready", "/health/live"})
    void textProbesAnswerHealthy(String path) throws Exception {
        mvc.perform(get(path).accept(MediaType.APPLICATION_JSON, MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_PLAIN))
                .andExpect(content().string("Healthy"));
    }

    /** Métricas para o Prometheus, sem as requisições de health check (não distorcem taxa nem latência). */
    @Test
    void prometheusExposesMetricsWithoutHealthRequests() throws Exception {
        mvc.perform(get("/health")).andExpect(status().isOk());

        mvc.perform(get("/actuator/prometheus"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("microcommerce_notifications_sent_total")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("jvm_memory_used_bytes")))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("uri=\"/health"))));
    }
}
