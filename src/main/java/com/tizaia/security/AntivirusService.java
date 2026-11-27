package com.tizaia.security;

import com.tizaia.web.ApiException;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * Revisión de virus de los archivos adjuntos. Siempre rechaza la firma de prueba EICAR (así se puede comprobar que la
 * revisión está activa sin tener un virus real). Si se configura {@code tiza.antivirus.host}, además envía cada archivo a un
 * servidor ClamAV (clamd, protocolo INSTREAM por TCP; ClamAV es software libre y gratuito). Si el servidor no responde, por
 * defecto se rechaza el archivo (fail-closed); con {@code tiza.antivirus.fail-open=true} se acepta y se deja un aviso en el
 * registro.
 */
@Service
public class AntivirusService {

    private static final Logger log = LoggerFactory.getLogger(AntivirusService.class);
    private static final String EICAR = "X5O!P%@AP[4\\PZX54(P^)7CC)7}$EICAR-STANDARD-ANTIVIRUS-TEST-FILE!$H+H*";
    private static final int CHUNK = 8192;

    private final String host;
    private final int port;
    private final int timeoutMs;
    private final boolean failOpen;

    public AntivirusService(@Value("${tiza.antivirus.host:}") String host,
                            @Value("${tiza.antivirus.port:3310}") int port,
                            @Value("${tiza.antivirus.timeout-ms:10000}") int timeoutMs,
                            @Value("${tiza.antivirus.fail-open:false}") boolean failOpen) {
        this.host = host == null ? "" : host.trim();
        this.port = port;
        this.timeoutMs = timeoutMs;
        this.failOpen = failOpen;
    }

    public boolean clamEnabled() { return !host.isEmpty(); }

    /** @throws ApiException 422 si el archivo parece un virus; 503 si no se pudo revisar y no se permite continuar. */
    public void scan(byte[] data) {
        if (new String(data, StandardCharsets.ISO_8859_1).contains(EICAR)) throw infected();
        if (!clamEnabled()) return;
        try {
            String reply = instream(data);
            if (reply.endsWith("OK")) return;
            if (reply.endsWith("FOUND")) throw infected();
            throw new IOException("respuesta inesperada de clamd: " + reply);
        } catch (IOException e) {
            if (failOpen) {
                log.warn("No se pudo revisar un archivo con ClamAV ({}); se acepta porque fail-open=true", e.getMessage());
                return;
            }
            log.error("No se pudo revisar un archivo con ClamAV: {}", e.getMessage());
            throw new ApiException(503, "No se pudo revisar el archivo en este momento. Inténtalo de nuevo en unos minutos.");
        }
    }

    private static ApiException infected() {
        return new ApiException(422, "El archivo parece contener un virus y fue rechazado.");
    }

    private String instream(byte[] data) throws IOException {
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress(host, port), timeoutMs);
            s.setSoTimeout(timeoutMs);
            DataOutputStream out = new DataOutputStream(s.getOutputStream());
            out.write("zINSTREAM\0".getBytes(StandardCharsets.US_ASCII));
            for (int off = 0; off < data.length; off += CHUNK) {
                int len = Math.min(CHUNK, data.length - off);
                out.write(ByteBuffer.allocate(4).putInt(len).array());
                out.write(data, off, len);
            }
            out.write(new byte[4]); // fin del flujo
            out.flush();
            byte[] buf = s.getInputStream().readAllBytes();
            return new String(buf, StandardCharsets.US_ASCII).replace("\0", "").trim();
        }
    }
}