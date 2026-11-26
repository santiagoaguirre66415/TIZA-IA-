package com.tizaia.config;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.Base64;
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
    private final byte[] masterKey;

    public AppSecrets(@Value("${tiza.jwt.secret:}") String jwt,
                      @Value("${tiza.crypto.master-key:}") String master,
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
        this.masterKey = Base64.getDecoder().decode(master);
        if (jwtKey.length < 32) throw new IllegalStateException("TIZA_JWT_SECRET debe tener al menos 32 caracteres");
        if (masterKey.length != 32) throw new IllegalStateException("TIZA_ENC_KEY debe ser Base64 de exactamente 32 bytes");
    }

    public byte[] jwtKey() { return jwtKey; }
    public byte[] masterKey() { return masterKey; }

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
