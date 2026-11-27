package com.tizaia.service;

import com.tizaia.model.AppUser;
import com.tizaia.repository.UserRepository;
import java.time.Duration;
import java.time.Instant;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/** Avisa por correo unos días antes de que venza el plan (una sola vez por vencimiento). */
@Service
public class ExpiryReminderService {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(ExpiryReminderService.class);

    private final UserRepository users;
    private final AccountMailer mailer;
    private final WebPushService push;
    private final Duration before;

    public ExpiryReminderService(UserRepository users, AccountMailer mailer, WebPushService push, @Value("${tiza.billing.reminder-days:3}") int days) {
        this.users = users;
        this.mailer = mailer;
        this.push = push;
        this.before = Duration.ofDays(Math.max(1, days));
    }

    /** Todos los días a las 9:00 de Colombia (14:00 UTC). */
    @Scheduled(cron = "0 0 14 * * *")
    public void scheduled() { sendDue(); }

    /**
     * Envía los avisos pendientes y devuelve cuántos envió esta instancia. Seguro con varias réplicas: cada aviso se reclama
     * en la base de datos antes de enviarlo (actualización condicional), así que solo una réplica lo envía. Si el envío falla
     * después de reclamarlo, ese aviso no se reintenta (es preferible a enviarlo dos veces); queda en el registro.
     */
    public int sendDue() {
        Instant now = Instant.now();
        int sent = 0;
        for (AppUser u : users.findByPlanExpiresAtBetween(now, now.plus(before))) {
            Instant exp = u.getPlanExpiresAt();
            if (!u.isEnabled() || !u.planActive() || exp.equals(u.getExpiryNoticeFor())) continue;
            if (users.claimExpiryNotice(u.getId(), exp) == 0) continue; // otra réplica ya lo tomó
            try {
                mailer.sendExpiryNotice(u);
                push.notify(u.getId(), "Tu plan vence pronto", "Renueva tu plan para no perder el acceso.", "/cuenta.html");
                sent++;
            } catch (RuntimeException e) {
                log.warn("No se pudo enviar el aviso de vencimiento del usuario {}: {}", u.getId(), e.getClass().getSimpleName());
            }
        }
        return sent;
    }
}