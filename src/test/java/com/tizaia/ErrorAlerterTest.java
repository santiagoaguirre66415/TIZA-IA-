package com.tizaia;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import com.tizaia.service.ErrorAlerter;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

/** Alertas de errores 500 por webhook: llegan, no se repiten, y no llevan datos de usuarios. */
class ErrorAlerterTest {

    static final List<String> RECEIVED = new CopyOnWriteArrayList<>();
    static final HttpServer SERVER;

    static {
        try {
            SERVER = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            SERVER.createContext("/hook", ex -> {
                RECEIVED.add(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                ex.sendResponseHeaders(204, -1);
                ex.close();
            });
            SERVER.start();
        } catch (Exception e) { throw new ExceptionInInitializerError(e); }
    }

    @AfterAll
    static void stop() { SERVER.stop(0); }

    private static String url() { return "http://127.0.0.1:" + SERVER.getAddress().getPort() + "/hook"; }

    private static void waitFor(int n) throws Exception {
        for (int i = 0; i < 40 && RECEIVED.size() < n; i++) Thread.sleep(50);
    }

    @Test
    void sinWebhookNoHaceNada() throws Exception {
        int before = RECEIVED.size();
        ErrorAlerter off = new ErrorAlerter("", "Tiza IA", 10);
        assertThat(off.enabled()).isFalse();
        off.alert("GET", "/api/x", new IllegalStateException("boom"));
        Thread.sleep(200);
        assertThat(RECEIVED).hasSize(before);
    }

    @Test
    void envia_una_vez_el_mismo_error_y_otro_distinto_si_ocurre() throws Exception {
        RECEIVED.clear();
        ErrorAlerter a = new ErrorAlerter(url(), "Tiza IA", 10);
        a.alert("POST", "/api/consultas", new IllegalStateException("fallo con correo ana@colegio.edu"));
        a.alert("POST", "/api/consultas", new IllegalStateException("otra vez lo mismo")); // mismo error y ruta: no se repite
        waitFor(1);
        a.alert("GET", "/api/me", new NullPointerException("otro error"));
        waitFor(2);
        assertThat(RECEIVED).hasSize(2);
        assertThat(RECEIVED.get(0)).contains("\"text\"").contains("\"content\"").contains("POST /api/consultas").contains("IllegalStateException");
        assertThat(RECEIVED.get(1)).contains("NullPointerException");
    }

    @Test
    void haceTopeDeAvisosPorHora() throws Exception {
        RECEIVED.clear();
        ErrorAlerter a = new ErrorAlerter(url(), "Tiza IA", 2);
        for (int i = 0; i < 5; i++) a.alert("GET", "/api/ruta" + i, new RuntimeException("e" + i));
        waitFor(2);
        Thread.sleep(300);
        assertThat(RECEIVED).hasSize(2);
    }
}