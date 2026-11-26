package com.tizaia.config;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Claves criptográficas de la aplicación. En producción llegan por variables de entorno
 * (TIZA_JWT_SECRET, TIZA_ENC_KEY). En desarrollo, si faltan, se generan una sola vez y se
 * guardan en ./data (ignorado por git) para que los datos cifrados sigan siendo legibles.
 */
@Component
public class AppSecrets {

    private static final Logger log = LoggerFactory.getLogger(AppSecrets.class);

    private final byte[] jwtKey;
    private final Map<String, byte[]> keyring = new LinkedHashMap<>();
    private final String currentKeyId;

    /** Compatibilidad: una sola clave con identificador "1" (el de todos los datos cifrados antes de la rotación). */
    public AppSecrets(String jwt, String master, org.springframework.core.env.Environment env) {
        this(jwt, master, "1", "", env);
    }

    /**
     * @param keyId    identificador de la clave maestra ACTUAL (el que se escribe en cada dato nuevo): "1", "2", ...
     * @param previous claves anteriores todavía necesarias para leer datos viejos, como {@code id:base64,id:base64}
     */
    @org.springframework.beans.factory.annotation.Autowired
    public AppSecrets(@Value("${tiza.jwt.secret:}") String jwt,
                      @Value("${tiza.crypto.master-key:}") String master,
                      @Value("${tiza.crypto.key-id:1}") String keyId,
                      @Value("${tiza.crypto.previous-keys:}") String previous,
                      org.springframework.core.env.Environment env) {
        boolean prod = env.acceptsProfiles(org.springframework.core.env.Profiles.of("prod"));
        if (prod && (jwt.isBlank() || master.isBlank())) {
            throw new IllegalStateException("En producción son obligatorias TIZA_JWT_SECRET y TIZA_ENC_KEY");
        }
        if (jwt.isBlank() || master.isBlank()) {
            Properties dev = loadOrCreateDevSecrets();
            if (jwt.isBlank()) jwt = dev.getProperty("jwt");
            if (master.isBlank()) master = dev.getProperty("master");
        }
        this.jwtKey = jwt.getBytes(StandardCharsets.UTF_8);
        if (jwtKey.length < 32) throw new IllegalStateException("TIZA_JWT_SECRET debe tener al menos 32 caracteres");

        this.currentKeyId = keyId.trim();
        checkId(currentKeyId, "TIZA_ENC_KEY_ID");
        keyring.put(currentKeyId, decodeKey(master, "TIZA_ENC_KEY"));
        for (String entry : previous.split(",")) {
            if (entry.isBlank()) continue;
            int colon = entry.indexOf(':');
            if (colon < 1) throw new IllegalStateException("TIZA_ENC_PREVIOUS_KEYS debe tener el formato id:base64,id:base64");
            String id = entry.substring(0, colon).trim();
            checkId(id, "TIZA_ENC_PREVIOUS_KEYS");
            if (keyring.containsKey(id)) throw new IllegalStateException("El identificador de clave '" + id + "' está repetido");
            keyring.put(id, decodeKey(entry.substring(colon + 1).trim(), "TIZA_ENC_PREVIOUS_KEYS[" + id + "]"));
        }
        if (keyring.size() > 1) log.info("Cifrado con la clave '{}' y {} clave(s) anterior(es) para leer datos viejos", currentKeyId, keyring.size() - 1);
    }

    private static void checkId(String id, String name) {
        if (!id.matches("[A-Za-z0-9]{1,8}")) throw new IllegalStateException(name + ": el identificador debe tener de 1 a 8 letras o números");
    }

    private static byte[] decodeKey(String base64, String name) {
        byte[] k;
        try { k = Base64.getDecoder().decode(base64); }
        catch (IllegalArgumentException e) { throw new IllegalStateException(name + " no es Base64 válido"); }
        if (k.length != 32) throw new IllegalStateException(name + " debe ser Base64 de exactamente 32 bytes");
        return k;
    }

    public byte[] jwtKey() { return jwtKey; }
    /** Clave maestra actual (la que cifra todo lo nuevo). */
    public byte[] masterKey() { return keyring.get(currentKeyId); }
    public String currentKeyId() { return currentKeyId; }
    /** Todas las claves conocidas por identificador: la actual y las anteriores. */
    public Map<String, byte[]> keyring() { return java.util.Collections.unmodifiableMap(keyring); }
    private static Properties loadOrCreateDevSecrets() {
        Path file = Path.of("data", "dev-secrets.properties");
        Properties props = new Properties();
        try {
            if (Files.exists(file)) {
                try (InputStream in = Files.newInputStream(file)) { props.load(in); }
                return props;
            }
            SecureRandom rnd = new SecureRandom();
            byte[] j = new byte[48];
            byte[] m = new byte[32];
            rnd.nextBytes(j);
            rnd.nextBytes(m);
            props.setProperty("jwt", Base64.getEncoder().encodeToString(j));
            props.setProperty("master", Base64.getEncoder().encodeToString(m));
            Files.createDirectories(file.getParent());
            try (OutputStream out = Files.newOutputStream(file)) { props.store(out, "Claves de DESARROLLO - no subir a git"); }
            log.warn("Se generaron claves de desarrollo en {}. En producción define TIZA_JWT_SECRET y TIZA_ENC_KEY.", file);
            return props;
        } catch (IOException e) {
            throw new IllegalStateException("No se pudieron preparar las claves de desarrollo", e);
        }
    }
}
