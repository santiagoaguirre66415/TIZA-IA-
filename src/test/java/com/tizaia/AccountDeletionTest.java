package com.tizaia;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.tizaia.ai.GeminiClient;
import com.tizaia.repository.ConversationRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** Eliminar la cuenta (requisito de App Store y Google Play): borra el contenido y deja la fila anonimizada. */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:tiza-delete;DB_CLOSE_DELAY=-1",
        "tiza.jwt.secret=una-clave-jwt-de-prueba-de-al-menos-32-caracteres",
        "tiza.crypto.master-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "tiza.admin.password=Admin-de-prueba-123"
})
@AutoConfigureMockMvc
class AccountDeletionTest extends ApiTestBase {

    @MockitoBean GeminiClient gemini;
    @Autowired ConversationRepository conversations;

    private int eliminar(String token, String body) throws Exception {
        return mvc.perform(delete("/api/me").header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON).content(body)).andReturn().getResponse().getStatus();
    }

    @Test
    void exigeConfirmacionYContrasenaCorrectas() throws Exception {
        String email = uniqueEmail();
        String token = registerToken(email);
        assertThat(eliminar(token, "{\"password\":\"" + PASSWORD + "\",\"confirm\":\"no\"}")).isEqualTo(400);
        assertThat(eliminar(token, "{\"password\":\"otra-clave-123\",\"confirm\":\"ELIMINAR\"}")).isEqualTo(400);
        assertThat(eliminar(token, "{\"confirm\":\"ELIMINAR\"}")).isEqualTo(400); // una cuenta con contraseña no puede omitirla
        assertThat(users.findByEmail(email)).isPresent(); // nada se borró
    }

    @Test
    void borraElContenidoAnonimizaLaCuentaYCierraLaSesion() throws Exception {
        when(gemini.generate(anyString(), anyList())).thenReturn("Respuesta");
        String email = uniqueEmail();
        MvcResultHolder h = new MvcResultHolder(register(email));
        users.findByEmail(email).ifPresent(u -> { // plan activo para poder consultar
            u.setPlan(planOf("BASICO"));
            u.setPlanExpiresAt(java.time.Instant.now().plusSeconds(3600));
            users.save(u);
        });
        markVerified(email);
        mvc.perform(post("/api/consultas").header("Authorization", "Bearer " + h.token(this))
                .contentType(MediaType.APPLICATION_JSON).content("{\"prompt\":\"Caso con datos\"}")).andExpect(status().isOk());
        Long id = users.findByEmail(email).orElseThrow().getId();
        assertThat(conversations.findByOwnerIdOrderByUpdatedAtDesc(id)).hasSize(1);

        assertThat(eliminar(h.token(this), "{\"password\":\"" + PASSWORD + "\",\"confirm\":\"eliminar\"}")).isEqualTo(204);

        var u = users.findById(id).orElseThrow();
        assertThat(u.isEnabled()).isFalse();
        assertThat(u.getEmail()).isEqualTo("eliminada-" + id + "@invalid.local");
        assertThat(u.getName()).isEqualTo("Cuenta eliminada");
        assertThat(conversations.findByOwnerIdOrderByUpdatedAtDesc(id)).isEmpty();
        // ni con la contraseña ni con el token anterior se puede volver a entrar
        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/me").header("Authorization", "Bearer " + h.token(this))).andExpect(status().isUnauthorized());
        // el correo queda libre para registrarse otra vez
        register(email);
    }

    @Test
    void elAdministradorNoPuedeEliminarseDesdeAqui() throws Exception {
        String admin = token(login("admin@tiza.local", "Admin-de-prueba-123", newIp()));
        assertThat(eliminar(admin, "{\"password\":\"Admin-de-prueba-123\",\"confirm\":\"ELIMINAR\"}")).isEqualTo(403);
    }

    @Autowired com.tizaia.repository.PlanRepository planRepo;

    private com.tizaia.model.Plan planOf(String code) { return planRepo.findById(code).orElseThrow(); }

    /** Pequeño envoltorio para reutilizar el token del registro. */
    private record MvcResultHolder(org.springframework.test.web.servlet.MvcResult r) {
        String token(ApiTestBase t) throws Exception { return t.token(r); }
    }

    @Test
    void unaCuentaOidcSinSegundoFactorNoSePuedeEliminarConUnTokenDeAcceso() throws Exception {
        String email = uniqueEmail();
        String token = registerToken(email);
        var u = users.findByEmail(email).orElseThrow();
        u.setOidcSubject("https://tenant.auth0.com/|auth0|" + System.nanoTime()); // como una cuenta creada con Auth0
        users.save(u);
        // La frescura de una sesión no es prueba de identidad: un token reciente también puede ser robado.
        assertThat(eliminar(token, "{\"confirm\":\"ELIMINAR\"}")).isEqualTo(403);
        assertThat(users.findByEmail(email)).isPresent();
    }
}
