package com.microcommerce.notification.infrastructure.email;

import com.microcommerce.notification.application.EmailSender;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** Simula o envio: não há servidor SMTP; o "envio" é registrado no log. */
@Component
class SimulatedEmailSender implements EmailSender {

    private static final Logger log = LoggerFactory.getLogger(SimulatedEmailSender.class);

    @Override
    public void send(EmailMessage message) {
        log.info("E-mail simulado enviado para {}: {}", maskEmail(message.to()), message.subject());
    }

    /**
     * Os logs são centralizados: o endereço completo do cliente não precisa ir para lá.
     * "ana@exemplo.com" vira "a***@exemplo.com".
     */
    static String maskEmail(String email) {
        var at = email == null ? -1 : email.indexOf('@');
        return at <= 0 ? "***" : email.charAt(0) + "***" + email.substring(at);
    }
}
