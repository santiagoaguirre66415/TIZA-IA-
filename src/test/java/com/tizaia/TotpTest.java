package com.tizaia;

import static org.assertj.core.api.Assertions.assertThat;

import com.tizaia.security.Totp;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

/** Vectores de prueba oficiales del RFC 6238 (secreto ASCII "12345678901234567890", SHA-1). */
class TotpTest {

    // Base32 de "12345678901234567890"
    private static final String SECRET = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ";

    @Test
    void generaLosCodigosDelRfc6238() {
        // El RFC publica 8 dígitos; los de 6 son los 6 últimos
        assertThat(Totp.code(SECRET, 59 / 30)).isEqualTo("287082");            // 94287082
        assertThat(Totp.code(SECRET, 1111111109L / 30)).isEqualTo("081804");   // 07081804
        assertThat(Totp.code(SECRET, 1111111111L / 30)).isEqualTo("050471");   // 14050471
        assertThat(Totp.code(SECRET, 1234567890L / 30)).isEqualTo("005924");   // 89005924
        assertThat(Totp.code(SECRET, 2000000000L / 30)).isEqualTo("279037");   // 69279037
    }

    @Test
    void aceptaElIntervaloActualYUnoDeMargenPeroNoMas() {
        long now = 1_700_000_000_000L;
        long step = now / 1000 / 30;
        assertThat(Totp.verify(SECRET, Totp.code(SECRET, step), 0, now)).isEqualTo(step);
        assertThat(Totp.verify(SECRET, Totp.code(SECRET, step - 1), 0, now)).isEqualTo(step - 1);
        assertThat(Totp.verify(SECRET, Totp.code(SECRET, step + 1), 0, now)).isEqualTo(step + 1);
        assertThat(Totp.verify(SECRET, Totp.code(SECRET, step - 2), 0, now)).isEqualTo(-1);
        assertThat(Totp.verify(SECRET, Totp.code(SECRET, step + 2), 0, now)).isEqualTo(-1);
    }

    @Test
    void unCodigoNoSePuedeReutilizar() {
        long now = 1_700_000_000_000L;
        long step = now / 1000 / 30;
        String code = Totp.code(SECRET, step);
        long accepted = Totp.verify(SECRET, code, 0, now);
        assertThat(accepted).isEqualTo(step);
        assertThat(Totp.verify(SECRET, code, accepted, now)).isEqualTo(-1); // ya se usó ese intervalo
    }

    @Test
    void rechazaEntradasQueNoSonSeisDigitos() {
        long now = 1_700_000_000_000L;
        for (String bad : new String[] {null, "", "12345", "1234567", "abcdef", "12 456", "٠٠٠٠٠٠"}) {
            assertThat(Totp.verify(SECRET, bad, 0, now)).as("entrada: " + bad).isEqualTo(-1);
        }
    }

    @Test
    void elSecretoNuevoEsBase32ValidoDe160Bits() {
        String s = Totp.newSecret();
        assertThat(s).matches("[A-Z2-7]{32}");
        assertThat(Totp.newSecret()).isNotEqualTo(s);
        assertThat(new String("12345678901234567890".getBytes(StandardCharsets.US_ASCII), StandardCharsets.US_ASCII)).hasSize(20);
    }

    @Test
    void laUriParaElQrTieneElFormatoEstandar() {
        String uri = Totp.uri("Tiza IA", "rector@demo.co", SECRET);
        assertThat(uri).startsWith("otpauth://totp/Tiza%20IA:rector%40demo.co?secret=" + SECRET)
                .contains("issuer=Tiza%20IA").contains("digits=6").contains("period=30");
    }
}
