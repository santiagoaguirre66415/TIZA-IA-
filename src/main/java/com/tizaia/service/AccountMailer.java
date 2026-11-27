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

    public void sendExpiryNotice(AppUser u) {
        String when = java.time.format.DateTimeFormatter.ofPattern("d/MM/yyyy").format(u.getPlanExpiresAt().atZone(java.time.ZoneId.of("America/Bogota")));
        send(u.getEmail(), "Tu plan de Tiza IA vence pronto",
                "Hola " + u.getName() + ",\n\nTu " + u.getPlan().getLabel() + " vence el " + when + ". Renuévalo desde Mi suscripción para no "
                        + "perder el acceso:\n\n" + publicUrl + "/cuenta.html\n\nTiza IA");
    }

    /** Aviso de un inicio de sesión desde un dispositivo o lugar que la cuenta no había usado. */
    public void sendLoginAlert(AppUser u, String device, String ip) {
        String when = java.time.format.DateTimeFormatter.ofPattern("d/MM/yyyy HH:mm").format(java.time.ZonedDateTime.now(java.time.ZoneId.of("America/Bogota")));
        send(u.getEmail(), "Nuevo inicio de sesión en tu cuenta de Tiza IA",
                "Hola " + u.getName() + ",\n\nSe inició sesión en tu cuenta (" + when + ", hora de Colombia) desde:\n\nDispositivo: " + device
                        + "\nDirección IP: " + (ip == null ? "desconocida" : ip) + "\n\nSi fuiste tú, no tienes que hacer nada. Si no, cambia tu contraseña y "
                        + "cierra las demás sesiones desde " + publicUrl + "/cuenta.html\n\nTiza IA");
    }

    private void send(String to, String subject, String body) {
        executor.execute(() -> mail.send(to, subject, body));
    }
}
