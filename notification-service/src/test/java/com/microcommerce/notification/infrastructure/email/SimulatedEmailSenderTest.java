package com.microcommerce.notification.infrastructure.email;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;

class SimulatedEmailSenderTest {

    @ParameterizedTest
    @CsvSource({
            "ana@exemplo.com, a***@exemplo.com",
            "x@y.z, x***@y.z",
            "@exemplo.com, ***",
            "sem-arroba, ***",
    })
    void masksTheAddressBeforeLogging(String email, String masked) {
        assertThat(SimulatedEmailSender.maskEmail(email)).isEqualTo(masked);
    }

    @ParameterizedTest
    @NullSource
    void nullAddressIsFullyMasked(String email) {
        assertThat(SimulatedEmailSender.maskEmail(email)).isEqualTo("***");
    }
}
