package com.tizaia.security;

import com.tizaia.config.AppSecrets;
import com.tizaia.web.ApiException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.Map;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Cifrado en reposo de consultas y documentos (RF-14 / RF-15).
 * AES-256-GCM con una clave derivada por usuario (HMAC-SHA256 sobre la clave maestra) y el id de
 * usuario como dato autenticado adicional: un registro copiado a otro usuario no se puede descifrar.
 *
 * <p>Rotación de claves: cada dato cifrado lleva el identificador de la clave maestra con que se cifró
 * ({@code k2:BASE64}). Los datos anteriores a la rotación no llevan prefijo y se leen con la clave "1". Para rotar se
 * define la clave nueva como actual y la vieja como anterior; se lee con ambas y todo lo nuevo se escribe con la
 * actual. {@code ReencryptionService} migra los datos viejos y después se puede retirar la clave anterior.
 */
@Service
public class CryptoService {

    private static final Logger log = LoggerFactory.getLogger(CryptoService.class);
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;
    /** Identificador de la clave con que se cifraron los datos que no llevan prefijo (todo lo anterior a la rotación). */
    static final String LEGACY_KEY_ID = "1";

    private final Map<String, byte[]> keyring;
    private final String currentId;
    private final SecureRandom random = new SecureRandom();

    public CryptoService(AppSecrets secrets) {
        this.keyring = secrets.keyring();
        this.currentId = secrets.currentKeyId();
    }

    public String currentKeyId() { return currentId; }

    public String encrypt(long userId, String plaintext) {
        return encryptBytes(userId, plaintext.getBytes(StandardCharsets.UTF_8));
    }

    public String decrypt(long userId, String token) {
        return new String(decryptBytes(userId, token), StandardCharsets.UTF_8);
    }

    /** Cifra bytes (por ejemplo un archivo adjunto) con la clave actual y devuelve {@code k<id>:Base64(IV || cifrado+etiqueta)}. */
    public String encryptBytes(long userId, byte[] data) {
        try {
            byte[] iv = new byte[IV_BYTES];
            random.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, userKey(keyring.get(currentId), userId), new GCMParameterSpec(TAG_BITS, iv));
            cipher.updateAAD(aad(userId));
            byte[] ct = cipher.doFinal(data);
            byte[] out = new byte[iv.length + ct.length];
            System.arraycopy(iv, 0, out, 0, iv.length);
            System.arraycopy(ct, 0, out, iv.length, ct.length);
            return "k" + currentId + ":" + Base64.getEncoder().encodeToString(out);
        } catch (GeneralSecurityException e) {
            throw new ApiException(500, "No se pudo proteger la información");
        }
    }

    public byte[] decryptBytes(long userId, String token) {
        String id = keyIdOf(token);
        byte[] master = keyring.get(id);
        if (master == null) {
            log.error("Dato cifrado con la clave '{}', que no está configurada (TIZA_ENC_KEY / TIZA_ENC_PREVIOUS_KEYS)", id);
            throw new ApiException(500, "No se pudo leer la información protegida");
        }
        try {
            byte[] all = Base64.getDecoder().decode(payload(token));
            byte[] iv = Arrays.copyOfRange(all, 0, IV_BYTES);
            byte[] ct = Arrays.copyOfRange(all, IV_BYTES, all.length);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, userKey(master, userId), new GCMParameterSpec(TAG_BITS, iv));
            cipher.updateAAD(aad(userId));
            return cipher.doFinal(ct);
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            throw new ApiException(500, "No se pudo leer la información protegida");
        }
    }

    /** Identificador de la clave con que se cifró este dato ("1" si es anterior a la rotación). */
    public static String keyIdOf(String token) {
        if (token != null && token.length() > 2 && token.charAt(0) == 'k') {
            int colon = token.indexOf(':');
            if (colon > 1 && colon <= 9) return token.substring(1, colon);
        }
        return LEGACY_KEY_ID;
    }

    /**
     * ¿Hay que migrarlo? Sí si lo cifró otra clave, y también si es un dato antiguo sin prefijo aunque la clave sea la
     * misma: la migración lo re-escribe etiquetado ("k1:...") para que todo quede en un formato único.
     */
    public boolean needsRotation(String token) { return token == null || !token.startsWith("k" + currentId + ":"); }

    /** Vuelve a cifrar con la clave actual (descifra con la que corresponda). Si ya está con la actual, lo devuelve igual. */
    public String reencrypt(long userId, String token) {
        return needsRotation(token) ? encryptBytes(userId, decryptBytes(userId, token)) : token;
    }

    private static String payload(String token) {
        String id = keyIdOf(token);
        return token.startsWith("k" + id + ":") ? token.substring(id.length() + 2) : token;
    }

    private static SecretKeySpec userKey(byte[] masterKey, long userId) throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(masterKey, "HmacSHA256"));
        byte[] derived = mac.doFinal(("tiza-user-key:" + userId).getBytes(StandardCharsets.UTF_8));
        return new SecretKeySpec(derived, "AES");
    }

    private static byte[] aad(long userId) {
        return ("user:" + userId).getBytes(StandardCharsets.UTF_8);
    }
}
