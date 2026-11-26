package com.tizaia.mail;

import jakarta.mail.internet.MimeMessage;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;

/**
 * SMTP real si se define SPRING_MAIL_HOST (Brevo, Resend, Gmail...). Sin él, en desarrollo los correos se escriben en el
 * log; en producción la app no arranca (los enlaces de recuperación no deben acabar en un log).
 */
@Configuration
public class MailConfig {

    private static final Logger log = LoggerFactory.getLogger(MailConfig.class);

    @Bean
    MailService mailService(ObjectProvider<JavaMailSender> sender, Environment env,
                            @Value("${tiza.mail.from:Tiza IA <no-reply@localhost>}") String from) {
        JavaMailSender s = sender.getIfAvailable();
        if (s != null) return new SmtpMailService(s, from);
        if (env.acceptsProfiles(Profiles.of("prod"))) {
            throw new IllegalStateException("En producción configura el correo: SPRING_MAIL_HOST, SPRING_MAIL_PORT, "
                    + "SPRING_MAIL_USERNAME, SPRING_MAIL_PASSWORD y TIZA_MAIL_FROM");
        }
        log.warn("Correo SMTP no configurado: los correos se escriben en el log (solo desarrollo).");
        return (to, subject, body) -> log.info("[CORREO DE DESARROLLO] para={} asunto={}\n{}", to, subject, body);
    }

    /** Hilo aparte para no retrasar la respuesta HTTP (y no revelar por tiempos si un correo existe). */
    @Bean(destroyMethod = "shutdown")
    ExecutorService mailExecutor() { return Executors.newFixedThreadPool(2); }

    static final class SmtpMailService implements MailService {
        private final JavaMailSender sender;
        private final String from;

        SmtpMailService(JavaMailSender sender, String from) { this.sender = sender; this.from = from; }

        @Override
        public void send(String to, String subject, String textBody) {
            try {
                MimeMessage msg = sender.createMimeMessage();
                MimeMessageHelper h = new MimeMessageHelper(msg, false, "UTF-8");
                h.setFrom(from);
                h.setTo(to);
                h.setSubject(subject);
                h.setText(textBody, false);
                sender.send(msg);
            } catch (Exception e) {
                log.error("No se pudo enviar el correo '{}'", subject, e);
            }
        }
    }
}
