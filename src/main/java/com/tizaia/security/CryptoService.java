package com.tizaia.security;

import com.tizaia.config.AppSecrets;
import com.tizaia.web.ApiException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.stereotype.Service;

/**
 * Cifrado en reposo de consultas y documentos (RF-14 / RF-15).
 * AES-256-GCM con una clave derivada por usuario (HMAC-SHA256 sobre la clave maestra) y el id de
 * usuario como dato autenticado adicional: un registro copiado a otro usuario no se puede descifrar.
 */
@Service
public class CryptoService {

    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;

    private final byte[] masterKey;
    private final SecureRandom random = new SecureRandom();

    public CryptoService(AppSecrets secrets) {
        this.masterKey = secrets.masterKey();
    }

    public String encrypt(long userId, String plaintext) {
        return encryptBytes(userId, plaintext.getBytes(StandardCharsets.UTF_8));
    }

    public String decrypt(long userId, String token) {
        return new String(decryptBytes(userId, token), StandardCharsets.UTF_8);
    }

    /** Cifra bytes (por ejemplo un archivo adjunto) con el mismo esquema y devuelve Base64(IV || cifrado+etiqueta). */
    public String encryptBytes(long userId, byte[] data) {
        try {
            byte[] iv = new byte[IV_BYTES];
            random.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, userKey(userId), new GCMParameterSpec(TAG_BITS, iv));
            cipher.updateAAD(aad(userId));
            byte[] ct = cipher.doFinal(data);
            byte[] out = new byte[iv.length + ct.length];
            System.arraycopy(iv, 0, out, 0, iv.length);
            System.arraycopy(ct, 0, out, iv.length, ct.length);
            return Base64.getEncoder().encodeToString(out);
        } catch (GeneralSecurityException e) {
            throw new ApiException(500, "No se pudo proteger la información");
        }
    }

    public byte[] decryptBytes(long userId, String token) {
        try {
            byte[] all = Base64.getDecoder().decode(token);
            byte[] iv = Arrays.copyOfRange(all, 0, IV_BYTES);
            byte[] ct = Arrays.copyOfRange(all, IV_BYTES, all.length);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, userKey(userId), new GCMParameterSpec(TAG_BITS, iv));
            cipher.updateAAD(aad(userId));
            return cipher.doFinal(ct);
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            throw new ApiException(500, "No se pudo leer la información protegida");
        }
    }
    private SecretKeySpec userKey(long userId) throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(masterKey, "HmacSHA256"));
        byte[] derived = mac.doFinal(("tiza-user-key:" + userId).getBytes(StandardCharsets.UTF_8));
        return new SecretKeySpec(derived, "AES");
    }

    private static byte[] aad(long userId) {
        return ("user:" + userId).getBytes(StandardCharsets.UTF_8);
    }
}
