package com.tizaia.service;

import com.tizaia.model.PushSubscription;
import com.tizaia.repository.PushSubscriptionRepository;
import com.tizaia.web.ApiException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.Security;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import nl.martijndwars.webpush.Notification;
import org.bouncycastle.jce.provider.BouncyCastleProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * Notificaciones Web Push (estándar abierto, sin costo): el navegador del usuario registra una suscripción y el servidor
 * le envía avisos firmados con claves VAPID, incluso con la pestaña cerrada. Funciona en Chrome, Edge, Firefox y Safari (en
 * iPhone solo si la app está instalada en la pantalla de inicio, iOS 16.4+). Sin claves VAPID configuradas queda desactivado.
 *
 * <p>Seguridad: el servidor hace una petición HTTP a la dirección que entrega el cliente, así que solo se aceptan las de los
 * servicios de push conocidos (lista blanca en {@code tiza.push.allowed-hosts}); de lo contrario un usuario podría hacer que
 * el servidor llame a direcciones internas (SSRF).
 */
@Service
public class WebPushService {

    private static final Logger log = LoggerFactory.getLogger(WebPushService.class);
    private static final int MAX_PER_USER = 10;

    private final PushSubscriptionRepository repo;
    private final String publicKey;
    private final nl.martijndwars.webpush.PushService client;
    private final List<String> allowedHosts;

    public WebPushService(PushSubscriptionRepository repo,
                          @Value("${tiza.push.vapid-public:}") String publicKey,
                          @Value("${tiza.push.vapid-private:}") String privateKey,
                          @Value("${tiza.push.subject:mailto:soporte@example.com}") String subject,
                          @Value("${tiza.push.allowed-hosts:fcm.googleapis.com,updates.push.services.mozilla.com,.notify.windows.com,.push.apple.com,web.push.apple.com}") String allowed) {
        this.repo = repo;
        this.publicKey = publicKey == null ? "" : publicKey.trim();
        this.allowedHosts = Arrays.stream(allowed.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList();
        nl.martijndwars.webpush.PushService c = null;
        if (!this.publicKey.isEmpty() && privateKey != null && !privateKey.isBlank()) {
            try {
                if (Security.getProvider(BouncyCastleProvider.PROVIDER_NAME) == null) Security.addProvider(new BouncyCastleProvider());
                c = new nl.martijndwars.webpush.PushService(this.publicKey, privateKey.trim(), subject);
            } catch (Exception e) {
                log.error("Las claves VAPID no son válidas; las notificaciones push quedan desactivadas: {}", e.getMessage());
            }
        }
        this.client = c;
    }

    public boolean enabled() { return client != null; }
    public String publicKey() { return publicKey; }

    public void subscribe(Long userId, String endpoint, String p256dh, String auth) {
        if (!enabled()) throw new ApiException(503, "Las notificaciones no están disponibles en este servidor");
        checkEndpoint(endpoint);
        checkKey(p256dh, 65, "clave");
        checkKey(auth, 16, "secreto");
        String hash = sha256(endpoint);
        var existing = repo.findByEndpointHash(hash);
        if (existing.isPresent()) { // el mismo navegador se reasigna a quien inició sesión ahora
            PushSubscription s = existing.get();
            s.setUserId(userId); s.setP256dh(p256dh); s.setAuth(auth);
            repo.save(s);
            return;
        }
        if (repo.countByUserId(userId) >= MAX_PER_USER) throw new ApiException(400, "Ya tienes demasiados dispositivos con avisos activados");
        repo.save(new PushSubscription(userId, hash, endpoint, p256dh, auth));
    }

    public void unsubscribe(Long userId, String endpoint) { repo.deleteOwn(sha256(endpoint), userId); }

    /** Envía un aviso a todos los dispositivos del usuario. Las suscripciones que el servicio ya no reconoce (404/410) se borran. */
    public int notify(Long userId, String title, String body, String url) {
        if (!enabled()) return 0;
        String payload;
        try {
            payload = new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(Map.of("title", title, "body", body, "url", url));
        } catch (Exception e) { return 0; }
        int sent = 0;
        for (PushSubscription s : repo.findByUserId(userId)) {
            try {
                var res = client.send(new Notification(s.getEndpoint(), s.getP256dh(), s.getAuth(), payload.getBytes(StandardCharsets.UTF_8)),
                        nl.martijndwars.webpush.Encoding.AES128GCM); // el estándar actual (RFC 8291); Safari/iOS lo exige
                int code = res.getStatusLine().getStatusCode();
                if (code == 404 || code == 410) repo.delete(s);
                else if (code >= 400) log.warn("El servicio de push respondió HTTP {}", code);
                else sent++;
            } catch (Exception e) {
                log.warn("No se pudo enviar un aviso push: {}", e.getClass().getSimpleName());
            }
        }
        return sent;
    }

    private void checkEndpoint(String endpoint) {
        URI u;
        try { u = URI.create(endpoint); } catch (IllegalArgumentException e) { throw new ApiException(400, "Dirección de notificaciones no válida"); }
        String host = u.getHost() == null ? "" : u.getHost().toLowerCase(java.util.Locale.ROOT);
        boolean loopback = host.equals("127.0.0.1") || host.equals("localhost");
        boolean schemeOk = "https".equals(u.getScheme()) || ("http".equals(u.getScheme()) && loopback); // http solo para pruebas locales
        boolean hostOk = allowedHosts.stream().anyMatch(a -> a.startsWith(".") ? host.endsWith(a) : host.equals(a));
        if (!schemeOk || !hostOk || u.getUserInfo() != null) throw new ApiException(400, "Ese servicio de notificaciones no está permitido");
    }

    private static void checkKey(String b64, int bytes, String what) {
        try {
            byte[] d = Base64.getUrlDecoder().decode(b64);
            if (d.length != bytes) throw new IllegalArgumentException();
        } catch (IllegalArgumentException e) { throw new ApiException(400, "El " + what + " de la suscripción no es válido"); }
    }

    private static String sha256(String s) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8))); }
        catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
}