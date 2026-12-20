package com.microcommerce.notification.application;

/** Envio de e-mail. Nesta versão não há provedor real: a implementação simula o envio. */
public interface EmailSender {

    void send(EmailMessage message);

    record EmailMessage(String to, String subject, String body) {
    }
}
