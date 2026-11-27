package com.tizaia;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.sun.net.httpserver.HttpServer;
import com.tizaia.repository.PushSubscriptionRepository;
import com.tizaia.service.WebPushService;
import java.math.BigInteger;
import java.net.InetSocketAddress;
import java.security.KeyPairGenerator;
import java.security.SecureRandom;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** Notificaciones Web Push contra un servicio de push simulado: suscripción segura, envío cifrado y limpieza de caducadas. */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:tiza-push;DB_CLOSE_DELAY=-1",
        "tiza.jwt.secret=una-clave-jwt-de-prueba-de-al-menos-32-caracteres",
        "tiza.crypto.master-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "tiza.admin.password=Admin-de-prueba-123",
        "tiza.push.allowed-hosts=127.0.0.1,fcm.googleapis.com"
})
@AutoConfigureMockMvc
class PushTest extends ApiTestBase {

    static final HttpServer SERVER;
    static final String BASE;
    static final List<Map<String, String>> RECEIVED = new CopyOnWriteArrayList<>();
    static final Map<String, Integer> STATUS_BY_PATH = new ConcurrentHashMap<>();
    static final String VAPID_PUBLIC, VAPID_PRIVATE;

    static {
        try {
            String[] v = newKeyPair();
            VAPID_PUBLIC = v[0];
            VAPID_PRIVATE = v[1];
            SERVER = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            BASE = "http://127.0.0.1:" + SERVER.getAddress().getPort();
            SERVER.createContext("/push", ex -> {
                byte[] body = ex.getRequestBody().readAllBytes();
                RECEIVED.add(Map.of("path", ex.getRequestURI().getPath(), "auth", String.valueOf(ex.getRequestHeaders().getFirst("Authorization")),
                        "encoding", String.valueOf(ex.getRequestHeaders().getFirst("Content-Encoding")), "bytes", String.valueOf(body.length)));
                ex.sendResponseHeaders(STATUS_BY_PATH.getOrDefault(ex.getRequestURI().getPath(), 201), -1);
                ex.close();
            });
            SERVER.start();
        } catch (Exception e) { throw new ExceptionInInitializerError(e); }
    }

    /** {clave pública (punto sin comprimir, base64url), clave privada (32 bytes, base64url)} */
    static String[] newKeyPair() throws Exception {
        KeyPairGenerator g = KeyPairGenerator.getInstance("EC");
        g.initialize(new ECGenParameterSpec("secp256r1"));
        var kp = g.generateKeyPair();
        ECPublicKey pub = (ECPublicKey) kp.getPublic();
        byte[] point = new byte[65];
        point[0] = 4;
        System.arraycopy(fixed32(pub.getW().getAffineX()), 0, point, 1, 32);
        System.arraycopy(fixed32(pub.getW().getAffineY()), 0, point, 33, 32);
        Base64.Encoder b64 = Base64.getUrlEncoder().withoutPadding();
        return new String[] {b64.encodeToString(point), b64.encodeToString(fixed32(((ECPrivateKey) kp.getPrivate()).getS()))};
    }

    static byte[] fixed32(BigInteger v) {
        byte[] b = v.toByteArray(), out = new byte[32];
        int n = Math.min(b.length, 32);
        System.arraycopy(b, b.length - n, out, 32 - n, n);
        return out;
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("tiza.push.vapid-public", () -> VAPID_PUBLIC);
        r.add("tiza.push.vapid-private", () -> VAPID_PRIVATE);
    }

    @Autowired WebPushService push;
    @Autowired PushSubscriptionRepository subs;

    private record U(String token, long id) {}

    private U newUser() throws Exception {
        String t = registerToken(uniqueEmail());
        long id = json.readTree(mvc.perform(get("/api/me").header("Authorization", "Bearer " + t)).andReturn().getResponse().getContentAsString()).get("id").asLong();
        return new U(t, id);
    }

    private String body(String endpoint, String p256dh, String auth) {
        return "{\"endpoint\":\"" + endpoint + "\",\"keys\":{\"p256dh\":\"" + p256dh + "\",\"auth\":\"" + auth + "\"}}";
    }

    private String[] clientKeys() throws Exception {
        byte[] auth = new byte[16];
        new SecureRandom().nextBytes(auth);
        return new String[] {newKeyPair()[0], Base64.getUrlEncoder().withoutPadding().encodeToString(auth)};
    }

    @Test
    void laConfiguracionPublicaMuestraLaClaveVapid() throws Exception {
        U u = newUser();
        mvc.perform(get("/api/push/config").header("Authorization", "Bearer " + u.token()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.enabled").value(true)).andExpect(jsonPath("$.publicKey").value(VAPID_PUBLIC));
        mvc.perform(get("/api/push/config")).andExpect(status().isUnauthorized());
    }

    @Test
    void soloAceptaServiciosDePushConocidosYClavesValidas() throws Exception {
        U u = newUser();
        String[] k = clientKeys();
        String auth = "Bearer " + u.token();
        // un servidor interno o desconocido (SSRF) se rechaza
        mvc.perform(post("/api/push/suscribir").header("Authorization", auth).contentType(MediaType.APPLICATION_JSON)
                .content(body("https://169.254.169.254/latest/meta-data", k[0], k[1]))).andExpect(status().isBadRequest());
        mvc.perform(post("/api/push/suscribir").header("Authorization", auth).contentType(MediaType.APPLICATION_JSON)
                .content(body("http://fcm.googleapis.com/fcm/send/x", k[0], k[1]))).andExpect(status().isBadRequest()); // http no permitido fuera de localhost
        mvc.perform(post("/api/push/suscribir").header("Authorization", auth).contentType(MediaType.APPLICATION_JSON)
                .content(body("https://evil.example.com@fcm.googleapis.com/x", k[0], k[1]))).andExpect(status().isBadRequest()); // credenciales en la URL
        // claves con tamaño incorrecto
        mvc.perform(post("/api/push/suscribir").header("Authorization", auth).contentType(MediaType.APPLICATION_JSON)
                .content(body(BASE + "/push/a", "AAAA", k[1]))).andExpect(status().isBadRequest());
        mvc.perform(post("/api/push/suscribir").header("Authorization", auth).contentType(MediaType.APPLICATION_JSON)
                .content(body("https://fcm.googleapis.com/fcm/send/ok", k[0], k[1]))).andExpect(status().isNoContent());
        assertThat(subs.findByUserId(u.id())).hasSize(1);
    }

    @Test
    void enviaUnAvisoCifradoFirmadoConVapidYBorraLasSuscripcionesCaducadas() throws Exception {
        U u = newUser();
        RECEIVED.clear();
        String[] a = clientKeys(), b = clientKeys();
        STATUS_BY_PATH.put("/push/gone", 410);
        String auth = "Bearer " + u.token();
        mvc.perform(post("/api/push/suscribir").header("Authorization", auth).contentType(MediaType.APPLICATION_JSON).content(body(BASE + "/push/ok", a[0], a[1]))).andExpect(status().isNoContent());
        mvc.perform(post("/api/push/suscribir").header("Authorization", auth).contentType(MediaType.APPLICATION_JSON).content(body(BASE + "/push/gone", b[0], b[1]))).andExpect(status().isNoContent());
        assertThat(subs.findByUserId(u.id())).hasSize(2);

        int sent = push.notify(u.id(), "Tu plan vence pronto", "Renueva tu plan", "/cuenta.html");
        assertThat(sent).isEqualTo(1);
        assertThat(RECEIVED).hasSize(2);
        Map<String, String> first = RECEIVED.stream().filter(r -> r.get("path").equals("/push/ok")).findFirst().orElseThrow();
        assertThat(first.get("auth")).startsWith("vapid t=").contains(", k="); // JWT firmado con VAPID (RFC 8292)
        assertThat(first.get("encoding")).isEqualTo("aes128gcm");      // contenido cifrado (RFC 8291)
        assertThat(Integer.parseInt(first.get("bytes"))).isGreaterThan(80);
        assertThat(subs.findByUserId(u.id())).hasSize(1);              // la caducada (410) se borró
    }

    @Test
    void sePuedeCancelarLaSuscripcionPeroSoloLaPropia() throws Exception {
        U a = newUser(), b = newUser();
        String[] k = clientKeys();
        String ep = BASE + "/push/mia-" + System.nanoTime();
        mvc.perform(post("/api/push/suscribir").header("Authorization", "Bearer " + a.token()).contentType(MediaType.APPLICATION_JSON).content(body(ep, k[0], k[1]))).andExpect(status().isNoContent());
        mvc.perform(delete("/api/push/suscribir").header("Authorization", "Bearer " + b.token()).contentType(MediaType.APPLICATION_JSON).content("{\"endpoint\":\"" + ep + "\"}")).andExpect(status().isNoContent());
        assertThat(subs.findByUserId(a.id())).hasSize(1); // otro usuario no la borra
        mvc.perform(delete("/api/push/suscribir").header("Authorization", "Bearer " + a.token()).contentType(MediaType.APPLICATION_JSON).content("{\"endpoint\":\"" + ep + "\"}")).andExpect(status().isNoContent());
        assertThat(subs.findByUserId(a.id())).isEmpty();
    }
}