package com.tizaia;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:tiza-appver;DB_CLOSE_DELAY=-1",
        "tiza.jwt.secret=una-clave-jwt-de-prueba-de-al-menos-32-caracteres",
        "tiza.crypto.master-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "tiza.admin.password=Admin-de-prueba-123",
        "tiza.app.android-min=1.2.0",
        "tiza.app.ios-url=https://apps.apple.com/app/id123"
})
@AutoConfigureMockMvc
class AppVersionTest extends ApiTestBase {

    @Test
    void laVersionMinimaEsPublicaYTomaLaConfiguracion() throws Exception {
        mvc.perform(get("/api/app/version")).andExpect(status().isOk())
                .andExpect(jsonPath("$.android.min").value("1.2.0"))
                .andExpect(jsonPath("$.ios.min").value(""))
                .andExpect(jsonPath("$.ios.url").value("https://apps.apple.com/app/id123"));
    }

    @Test
    void elManifiestoYElServiceWorkerSeSirvenSinSesion() throws Exception {
        mvc.perform(get("/manifest.webmanifest")).andExpect(status().isOk());
        mvc.perform(get("/sw.js")).andExpect(status().isOk());
        mvc.perform(get("/offline.html")).andExpect(status().isOk());
    }
}