package com.tizaia.security;

import com.tizaia.web.ApiException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Set;

/** Política de contraseñas (NIST 800-63B simplificada): longitud, no triviales y límite de 72 bytes de BCrypt. */
public final class PasswordPolicy {
    private PasswordPolicy() {}

    public static final int MIN_LENGTH = 10;

    private static final Set<String> COMMON = Set.of(
            "1234567890", "12345678910", "0123456789", "contrasena", "contrasena1", "contrasena123", "password12",
            "password123", "password1234", "qwertyuiop", "qwerty12345", "123456789a", "abc1234567", "iloveyou12",
            "tizaia1234", "colombia123", "colegio1234", "administrador");

    public static void validate(String password, String email) {
        if (password == null || password.length() < MIN_LENGTH) {
            throw new ApiException(400, "La contraseña debe tener al menos " + MIN_LENGTH + " caracteres");
        }
        // BCrypt solo usa los primeros 72 BYTES: se rechaza en vez de truncar en silencio.
        if (password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new ApiException(400, "La contraseña es demasiado larga (máximo 72 bytes)");
        }
        String lower = password.toLowerCase(Locale.ROOT);
        boolean letter = password.chars().anyMatch(Character::isLetter);
        boolean digitOrSymbol = password.chars().anyMatch(c -> !Character.isLetter(c));
        if (!letter || !digitOrSymbol) {
            throw new ApiException(400, "Combina letras con números o símbolos");
        }
        if (COMMON.contains(lower) || lower.chars().distinct().count() < 4) {
            throw new ApiException(400, "Esa contraseña es demasiado común. Elige otra");
        }
        if (email != null) {
            String local = email.toLowerCase(Locale.ROOT).split("@")[0];
            if (local.length() >= 4 && lower.contains(local)) {
                throw new ApiException(400, "La contraseña no debe contener tu correo");
            }
        }
    }
}
