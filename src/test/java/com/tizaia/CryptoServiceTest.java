package com.tizaia;

import static org.junit.jupiter.api.Assertions.*;

import com.tizaia.config.AppSecrets;
import com.tizaia.security.CryptoService;
import com.tizaia.web.ApiException;
import java.util.Base64;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

class CryptoServiceTest {

    static final String KEY_A = Base64.getEncoder().encodeToString(new byte[32]);
    static final String KEY_B = "AQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQE=";
    static final String JWT = "una-clave-jwt-de-prueba-de-al-menos-32-caracteres";

    private final CryptoService crypto = new CryptoService(new AppSecrets(JWT, KEY_A, new MockEnvironment()));

    private static CryptoService with(String current, String id, String previous) {
        return new CryptoService(new AppSecrets(JWT, current, id, previous, new MockEnvironment()));
    }

    /** Quita el prefijo "kN:" para obtener el formato anterior a la rotación (solo Base64). */
    private static String legacy(String token) { return token.substring(token.indexOf(':') + 1); }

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
        String token = crypto.encrypt(1, "texto");
        byte[] raw = Base64.getDecoder().decode(legacy(token));
        raw[raw.length - 1] ^= 1;
        String alterado = "k1:" + Base64.getEncoder().encodeToString(raw);
        assertThrows(ApiException.class, () -> crypto.decrypt(1, alterado));
    }

    // ---------- Rotación de clave ----------

    @Test
    void cadaDatoLlevaElIdentificadorDeLaClaveConQueSeCifro() {
        assertTrue(crypto.encrypt(1, "x").startsWith("k1:"));
        assertTrue(with(KEY_B, "2", "1:" + KEY_A).encrypt(1, "x").startsWith("k2:"));
    }

    @Test
    void losDatosAnterioresALaRotacionSinPrefijoSeLeenComoClaveUno() {
        String anterior = legacy(crypto.encrypt(5, "dato del prototipo")); // así se guardaba antes: solo Base64
        assertEquals("dato del prototipo", crypto.decrypt(5, anterior));
        // y tras rotar a la clave 2 (con la 1 como anterior) se siguen leyendo
        assertEquals("dato del prototipo", with(KEY_B, "2", "1:" + KEY_A).decrypt(5, anterior));
    }

    @Test
    void unDatoAntiguoSinPrefijoSeMigraAunqueLaClaveSeaLaMisma() {
        String sinPrefijo = legacy(crypto.encrypt(3, "dato del prototipo")); // clave actual = 1, dato sin etiqueta
        assertTrue(crypto.needsRotation(sinPrefijo));
        String etiquetado = crypto.reencrypt(3, sinPrefijo);
        assertTrue(etiquetado.startsWith("k1:"));
        assertFalse(crypto.needsRotation(etiquetado));
        assertEquals("dato del prototipo", crypto.decrypt(3, etiquetado));
    }

    @Test
    void conLaClaveNuevaSeLeeLoViejoYLoNuevoYLaMigracionLoCambiaDeClave() {
        CryptoService viejo = crypto;
        CryptoService nuevo = with(KEY_B, "2", "1:" + KEY_A);
        String antiguo = viejo.encrypt(9, "consulta antigua");

        assertEquals("consulta antigua", nuevo.decrypt(9, antiguo));
        assertTrue(nuevo.needsRotation(antiguo));

        String migrado = nuevo.reencrypt(9, antiguo);
        assertTrue(migrado.startsWith("k2:"));
        assertFalse(nuevo.needsRotation(migrado));
        assertEquals("consulta antigua", nuevo.decrypt(9, migrado));
        assertSame(migrado, nuevo.reencrypt(9, migrado)); // ya está con la clave actual: no se toca

        // Retirada la clave vieja, lo migrado se sigue leyendo; lo antiguo ya no
        CryptoService soloNueva = with(KEY_B, "2", "");
        assertEquals("consulta antigua", soloNueva.decrypt(9, migrado));
        assertThrows(ApiException.class, () -> soloNueva.decrypt(9, antiguo));
    }

    @Test
    void unDatoConUnaClaveDesconocidaFallaSinDetalles() {
        String raro = "k9:" + legacy(crypto.encrypt(1, "x"));
        ApiException e = assertThrows(ApiException.class, () -> crypto.decrypt(1, raro));
        assertEquals("No se pudo leer la información protegida", e.getMessage());
    }

    @Test
    void laConfiguracionDeClavesSeValida() {
        assertThrows(IllegalStateException.class, () -> with(KEY_B, "2", "2:" + KEY_A));               // id repetido
        assertThrows(IllegalStateException.class, () -> with(KEY_B, "2", "sin-formato"));              // formato
        assertThrows(IllegalStateException.class, () -> with(KEY_B, "2", "1:" + Base64.getEncoder().encodeToString(new byte[16]))); // tamaño
        assertThrows(IllegalStateException.class, () -> with(KEY_B, "clave con espacios", ""));        // id inválido
        assertThrows(IllegalStateException.class, () -> with("no-es-base64!!", "2", ""));
    }
}
