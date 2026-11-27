package com.tizaia;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.tizaia.security.AntivirusService;
import com.tizaia.web.ApiException;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

/** Revisión de virus: firma EICAR siempre, y el protocolo de ClamAV (INSTREAM) contra un servidor clamd simulado. */
class AntivirusTest {

    static final String EICAR = "X5O!P%@AP[4\\PZX54(P^)7CC)7}$EICAR-STANDARD-ANTIVIRUS-TEST-FILE!$H+H*";
    static final ServerSocket CLAMD;
    static final AtomicReference<String> HEADER = new AtomicReference<>();
    static volatile boolean closeEarly = false;

    static {
        try {
            CLAMD = new ServerSocket(0);
            Thread t = new Thread(() -> {
                while (!CLAMD.isClosed()) {
                    try (var s = CLAMD.accept()) {
                        if (closeEarly) continue; // simula un clamd caído a mitad de la conversación
                        DataInputStream in = new DataInputStream(s.getInputStream());
                        byte[] cmd = new byte[10];
                        in.readFully(cmd);
                        HEADER.set(new String(cmd, StandardCharsets.US_ASCII));
                        ByteArrayOutputStream body = new ByteArrayOutputStream();
                        for (int len; (len = in.readInt()) > 0; ) { byte[] b = new byte[len]; in.readFully(b); body.write(b); }
                        boolean virus = body.toString(StandardCharsets.ISO_8859_1).contains("VIRUS-SIMULADO");
                        s.getOutputStream().write((virus ? "stream: Simulado.Test FOUND\0" : "stream: OK\0").getBytes(StandardCharsets.US_ASCII));
                    } catch (Exception ignored) { /* conexión cerrada */ }
                }
            });
            t.setDaemon(true);
            t.start();
        } catch (Exception e) { throw new ExceptionInInitializerError(e); }
    }

    @AfterAll
    static void close() throws Exception { CLAMD.close(); }

    private static AntivirusService clam(boolean failOpen) { return new AntivirusService("127.0.0.1", CLAMD.getLocalPort(), 2000, failOpen); }

    @Test
    void laFirmaEicarSeRechazaAunSinClamav() {
        AntivirusService av = new AntivirusService("", 3310, 1000, false);
        assertThat(av.clamEnabled()).isFalse();
        ApiException e = assertThrows(ApiException.class, () -> av.scan(("cabecera " + EICAR).getBytes(StandardCharsets.ISO_8859_1)));
        assertThat(e.status()).isEqualTo(422);
        av.scan("un documento normal".getBytes(StandardCharsets.UTF_8)); // no lanza
    }

    @Test
    void conClamavAceptaLoLimpioYRechazaLoInfectadoUsandoInstream() {
        clam(false).scan("archivo limpio".getBytes(StandardCharsets.UTF_8));
        assertThat(HEADER.get()).isEqualTo("zINSTREAM\0");
        ApiException e = assertThrows(ApiException.class, () -> clam(false).scan("contenido VIRUS-SIMULADO aquí".getBytes(StandardCharsets.UTF_8)));
        assertThat(e.status()).isEqualTo(422);
    }

    @Test
    void unArchivoGrandeSeEnviaPorTrozos() {
        byte[] big = new byte[100_000];
        clam(false).scan(big); // varios trozos de 8 KB; no lanza
    }

    @Test
    void siClamavNoResponderechazaPorDefectoYAceptaConFailOpen() throws Exception {
        closeEarly = true;
        try {
            ApiException e = assertThrows(ApiException.class, () -> clam(false).scan("x".getBytes(StandardCharsets.UTF_8)));
            assertThat(e.status()).isEqualTo(503);
            clam(true).scan("x".getBytes(StandardCharsets.UTF_8)); // fail-open: no lanza
            // Aun con fail-open, la firma EICAR se rechaza (esa revisión no depende de ClamAV)
            assertThrows(ApiException.class, () -> clam(true).scan(EICAR.getBytes(StandardCharsets.ISO_8859_1)));
        } finally { closeEarly = false; }
    }
}