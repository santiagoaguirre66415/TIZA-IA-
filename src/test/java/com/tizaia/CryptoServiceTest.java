package com.tizaia;

import static org.junit.jupiter.api.Assertions.*;

import com.tizaia.config.AppSecrets;
import com.tizaia.security.CryptoService;
import com.tizaia.web.ApiException;
import java.util.Base64;
import org.junit.jupiter.api.Test;

class CryptoServiceTest {

    private final CryptoService crypto = new CryptoService(new AppSecrets(
            "una-clave-jwt-de-prueba-de-al-menos-32-caracteres",
            Base64.getEncoder().encodeToString(new byte[32]), new org.springframework.mock.env.MockEnvironment()));

    @Test
    void cifraYDescifraIdaYVuelta() {
        String token = crypto.encrypt(7, "Caso con datos de un menor");
        assertNotEquals("Caso con datos de un menor", token);
        assertEquals("Caso con datos de un menor", crypto.decrypt(7, token));
    }

    @Test
    void cadaCifradoUsaUnIvDistinto() {
        assertNotEquals(crypto.encrypt(1, "igual"), crypto.encrypt(1, "igual"));
    }

    @Test
    void otroUsuarioNoPuedeDescifrar() {
        String token = crypto.encrypt(1, "secreto del usuario 1");
        assertThrows(ApiException.class, () -> crypto.decrypt(2, token));
    }

    @Test
    void detectaManipulacion() {
        byte[] raw = Base64.getDecoder().decode(crypto.encrypt(1, "texto"));
        raw[raw.length - 1] ^= 1;
        String alterado = Base64.getEncoder().encodeToString(raw);
        assertThrows(ApiException.class, () -> crypto.decrypt(1, alterado));
    }
}
