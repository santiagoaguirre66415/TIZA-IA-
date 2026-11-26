package com.tizaia;

import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.tizaia.ai.GeminiClient;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:tiza-test;DB_CLOSE_DELAY=-1",
        "tiza.jwt.secret=una-clave-jwt-de-prueba-de-al-menos-32-caracteres",
        "tiza.crypto.master-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "tiza.admin.password=Admin-de-prueba-123"
})
@AutoConfigureMockMvc
class ApiFlowTest extends ApiTestBase {

    @MockitoBean GeminiClient gemini;

    @Test
    void sinTokenDevuelve401() throws Exception {
        mvc.perform(get("/api/conversaciones")).andExpect(status().isUnauthorized());
    }

    @Test
    void registroYLoginDevuelvenToken() throws Exception {
        String email = uniqueEmail();
        register(email);
        mvc.perform(from(post("/api/auth/login"), newIp()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.token").isNotEmpty());
        mvc.perform(from(post("/api/auth/login"), newIp()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"" + email + "\",\"password\":\"mala\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void usuarioNormalNoAccedeAlPanelAdmin() throws Exception {
        String token = registerToken(uniqueEmail());
        mvc.perform(get("/api/admin/usuarios").header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden());
    }

    @Test
    void consultaSinPlanDevuelve402() throws Exception {
        String token = registerToken(uniqueEmail());
        mvc.perform(post("/api/consultas").header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON).content("{\"prompt\":\"hola\"}"))
                .andExpect(status().isPaymentRequired());
    }

    @Test
    void rutaInexistenteDevuelve404NoUn500() throws Exception {
        String token = registerToken(uniqueEmail());
        mvc.perform(get("/api/no-existe").header("Authorization", "Bearer " + token))
                .andExpect(status().isNotFound());
    }

    @Test
    void paginaWebInexistenteMuestraLa404DeLaMarcaYPublicasSonAccesibles() throws Exception {
        mvc.perform(get("/no-existe").accept(MediaType.TEXT_HTML))
                .andExpect(status().isNotFound()).andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_HTML))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("No encontramos esa página")));
        for (String page : new String[] {"/", "/acceso.html", "/terminos.html", "/privacidad.html"}) {
            mvc.perform(get(page)).andExpect(status().isOk());
        }
    }

    @Test
    void cabecerasDeSeguridadPresentes() throws Exception {
        mvc.perform(get("/api/planes"))
                .andExpect(header().exists("Content-Security-Policy"))
                // Todo se sirve desde el propio sitio: la política no menciona dominios externos
                .andExpect(header().string("Content-Security-Policy", org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("google"))))
                .andExpect(header().string("Content-Security-Policy", org.hamcrest.Matchers.containsString("font-src 'self'")))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("X-Frame-Options", "DENY"))
                .andExpect(header().exists("Permissions-Policy"));
    }

    @Test
    void flujoCompletoPagoSimuladoConsultaEHistorialAislado() throws Exception {
        when(gemini.generate(anyString(), anyList())).thenReturn("Respuesta de prueba");

        String tokenA = registerToken(uniqueEmail());
        String tokenB = registerToken(uniqueEmail());

        // Compra del plan básico (pasarela simulada) y confirmación
        String co = mvc.perform(post("/api/pagos/checkout").header("Authorization", "Bearer " + tokenA)
                .contentType(MediaType.APPLICATION_JSON).content("{\"plan\":\"BASICO\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String url = json.readTree(co).get("checkoutUrl").asText();
        String txId = url.substring(url.indexOf("id=") + 3, url.indexOf("&plan"));
        mvc.perform(post("/api/pagos/confirmar").header("Authorization", "Bearer " + tokenA)
                .contentType(MediaType.APPLICATION_JSON).content("{\"transactionId\":\"" + txId + "\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("PAID"))
                .andExpect(jsonPath("$.user.planActive").value(true));

        // El usuario B no puede confirmar el pago de A
        mvc.perform(post("/api/pagos/confirmar").header("Authorization", "Bearer " + tokenB)
                .contentType(MediaType.APPLICATION_JSON).content("{\"transactionId\":\"" + txId + "\"}"))
                .andExpect(status().isNotFound());

        // Consulta del usuario A
        String ask = mvc.perform(post("/api/consultas").header("Authorization", "Bearer " + tokenA)
                .contentType(MediaType.APPLICATION_JSON).content("{\"prompt\":\"¿Puedo suspender a un estudiante?\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.answer").value("Respuesta de prueba"))
                .andReturn().getResponse().getContentAsString();
        long convId = json.readTree(ask).get("conversationId").asLong();

        mvc.perform(get("/api/conversaciones/" + convId).header("Authorization", "Bearer " + tokenA))
                .andExpect(status().isOk()).andExpect(jsonPath("$.messages.length()").value(2));

        // Aislamiento: B no ve ni la lista ni el detalle de A
        mvc.perform(get("/api/conversaciones").header("Authorization", "Bearer " + tokenB))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
        mvc.perform(get("/api/conversaciones/" + convId).header("Authorization", "Bearer " + tokenB))
                .andExpect(status().isNotFound());
        mvc.perform(delete("/api/conversaciones/" + convId).header("Authorization", "Bearer " + tokenB))
                .andExpect(status().isNotFound());

        // Plan básico no puede generar documentos (RAG)
        mvc.perform(post("/api/documentos").header("Authorization", "Bearer " + tokenA)
                .contentType(MediaType.APPLICATION_JSON).content("{\"tipo\":\"Resolución\",\"hechos\":\"x\"}"))
                .andExpect(status().isForbidden());
    }
}
