package com.microcommerce.order.presentation;

import static org.hamcrest.Matchers.matchesPattern;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.microcommerce.order.TestcontainersConfiguration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

/** Erros levam o traceId no formato W3C, como os ProblemDetails do ASP.NET. */
@AutoConfigureObservability
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class ProblemDetailTraceIdTest {

    private static final String W3C_TRACE_ID = "00-[0-9a-f]{32}-[0-9a-f]{16}-0[01]";

    @Autowired
    private MockMvc mvc;

    @Test
    void notFoundCarriesTheTraceId() throws Exception {
        mvc.perform(get("/api/orders/{id}", UUID.randomUUID()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.traceId", matchesPattern(W3C_TRACE_ID)));
    }

    @Test
    void validationErrorCarriesTheTraceId() throws Exception {
        mvc.perform(post("/api/orders").contentType(MediaType.APPLICATION_JSON).content("{\"customerEmail\":\"x\",\"items\":[]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.traceId", matchesPattern(W3C_TRACE_ID)));
    }
}
