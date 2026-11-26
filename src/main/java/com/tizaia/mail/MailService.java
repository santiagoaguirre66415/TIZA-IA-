package com.tizaia.mail;

/** Envío de correo transaccional. Hay una implementación SMTP y otra de desarrollo que escribe en el log. */
public interface MailService {
    void send(String to, String subject, String textBody);
}
