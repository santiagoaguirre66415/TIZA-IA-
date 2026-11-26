package com.tizaia.service;

import com.tizaia.mail.MailService;
import com.tizaia.model.AppUser;
import com.tizaia.model.EmailToken.Purpose;
import com.tizaia.security.AccountTokenService;
import java.util.concurrent.ExecutorService;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * Correos de cuenta. Los enlaces llevan el token en el fragmento (#t=...), que el navegador no envía al servidor ni
 * a otros sitios en el Referer.
 */
@Service
public class AccountMailer {

    private final AccountTokenService tokens;
    private final MailService mail;
    private final ExecutorService executor;
    private final String publicUrl;

    public AccountMailer(AccountTokenService tokens, MailService mail, @Qualifier("mailExecutor") ExecutorService executor,
                         @Value("${tiza.public-url}") String publicUrl) {
        this.tokens = tokens;
        this.mail = mail;
        this.executor = executor;
        this.publicUrl = publicUrl;
    }

    public void sendVerification(AppUser u) {
        String link = publicUrl + "/verificar.html#t=" + tokens.issue(u.getId(), Purpose.VERIFY);
        send(u.getEmail(), "Confirma tu correo en Tiza IA",
                "Hola " + u.getName() + ",\n\nConfirma tu correo para poder contratar un plan en Tiza IA:\n\n" + link
                        + "\n\nEl enlace vale 24 horas. Si no creaste esta cuenta, ignora este mensaje.\n\nTiza IA");
    }

    public void sendReset(AppUser u) {
        String link = publicUrl + "/restablecer.html#t=" + tokens.issue(u.getId(), Purpose.RESET);
        send(u.getEmail(), "Restablece tu contraseña de Tiza IA",
                "Hola " + u.getName() + ",\n\nRecibimos una solicitud para restablecer tu contraseña:\n\n" + link
                        + "\n\nEl enlace vale 1 hora y sirve una sola vez. Si no fuiste tú, ignora este mensaje: "
                        + "tu contraseña no cambiará.\n\nTiza IA");
    }

    private void send(String to, String subject, String body) {
        executor.execute(() -> mail.send(to, subject, body));
    }
}
