package com.tizaia.security;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Contraseñas de un solo uso basadas en tiempo (TOTP, RFC 6238) con HMAC-SHA1, 6 dígitos y pasos de 30 s: compatible con
 * Google Authenticator, Microsoft Authenticator, Authy y 1Password. Sin dependencias externas.
 */
public final class Totp {
    private Totp() {}

    public static final long STEP_SECONDS = 30;
    private static final String ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";
    private static final SecureRandom RANDOM = new SecureRandom();

    /** Secreto nuevo de 160 bits en Base32. */
    public static String newSecret() {
        byte[] b = new byte[20];
        RANDOM.nextBytes(b);
        return base32(b);
    }

    /** Código de 6 dígitos para un intervalo de 30 s (step = segundos Unix / 30). */
    public static String code(String base32Secret, long step) {
        try {
            Mac mac = Mac.getInstance("HmacSHA1");
            mac.init(new SecretKeySpec(unbase32(base32Secret), "HmacSHA1"));
            byte[] h = mac.doFinal(ByteBuffer.allocate(8).putLong(step).array());
            int o = h[h.length - 1] & 0x0F; // truncamiento dinámico (RFC 4226)
            int bin = ((h[o] & 0x7F) << 24) | ((h[o + 1] & 0xFF) << 16) | ((h[o + 2] & 0xFF) << 8) | (h[o + 3] & 0xFF);
            return String.format("%06d", bin % 1_000_000);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * Verifica un código aceptando el intervalo actual y uno de margen a cada lado (relojes desfasados), y solo si es
     * más nuevo que el último ya usado.
     * @return el intervalo aceptado, o -1 si el código no es válido o ya se usó
     */
    public static long verify(String base32Secret, String input, long lastStep, long nowMillis) {
        if (input == null || !input.matches("\\d{6}")) return -1;
        long current = nowMillis / 1000 / STEP_SECONDS;
        for (long s = current - 1; s <= current + 1; s++) {
            if (s > lastStep && MessageDigest.isEqual(code(base32Secret, s).getBytes(StandardCharsets.US_ASCII),
                    input.getBytes(StandardCharsets.US_ASCII))) return s;
        }
        return -1;
    }

    /** URI para el QR: otpauth://totp/Tiza%20IA:correo?secret=...&issuer=Tiza%20IA */
    public static String uri(String issuer, String account, String base32Secret) {
        String i = enc(issuer);
        return "otpauth://totp/" + i + ":" + enc(account) + "?secret=" + base32Secret + "&issuer=" + i
                + "&algorithm=SHA1&digits=6&period=" + STEP_SECONDS;
    }

    private static String enc(String s) { return java.net.URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20"); }

    static String base32(byte[] data) {
        StringBuilder sb = new StringBuilder();
        int buffer = 0, bits = 0;
        for (byte b : data) {
            buffer = (buffer << 8) | (b & 0xFF);
            bits += 8;
            while (bits >= 5) { sb.append(ALPHABET.charAt((buffer >> (bits - 5)) & 31)); bits -= 5; }
        }
        if (bits > 0) sb.append(ALPHABET.charAt((buffer << (5 - bits)) & 31));
        return sb.toString();
    }

    static byte[] unbase32(String s) {
        String clean = s.replace("=", "").replace(" ", "").toUpperCase();
        ByteBuffer out = ByteBuffer.allocate(clean.length() * 5 / 8 + 1);
        int buffer = 0, bits = 0;
        for (char c : clean.toCharArray()) {
            int v = ALPHABET.indexOf(c);
            if (v < 0) throw new IllegalArgumentException("Base32 inválido");
            buffer = (buffer << 5) | v;
            bits += 5;
            if (bits >= 8) { out.put((byte) ((buffer >> (bits - 8)) & 0xFF)); bits -= 8; }
        }
        byte[] r = new byte[out.position()];
        out.flip();
        out.get(r);
        return r;
    }
}
