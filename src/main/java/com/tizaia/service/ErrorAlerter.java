package com.tizaia.service;

import java.net.URI;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

/**
 * Avisa a un canal de chat (Slack, Discord, Teams: cualquier webhook de entrada que acepte JSON con "text" o "content")
 * cuando ocurre un error inesperado del servidor (HTTP 500). Es gratis con esos servicios y no necesita instalar nada.
 * El aviso lleva solo la ruta, el tipo de excepción y un mensaje corto: nunca el contenido de consultas ni datos de usuarios.
 * Para no inundar el canal, el mismo error se avisa una vez cada 10 minutos y hay un máximo por hora.
 * Se activa con {@code tiza.alerts.webhook-url}; vacío = desactivado.
 */
@Service
public class ErrorAlerter {

    private static final Logger log = LoggerFactory.getLogger(ErrorAlerter.class);
    private static final long SAME_ERROR_MS = Duration.ofMinutes(10).toMillis();
    private static final long HOUR_MS = Duration.ofHours(1).toMillis();

    private final String url;
    private final String app;
    private final int maxPerHour;
    private final RestClient http;
    private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> { Thread t = new Thread(r, "error-alerter"); t.setDaemon(true); return t; });
    private final Map<String, Long> lastSent = new ConcurrentHashMap<>();
    private final java.util.ArrayDeque<Long> hourly = new java.util.ArrayDeque<>();

    public ErrorAlerter(@Value("${tiza.alerts.webhook-url:}") String url,
                        @Value("${tiza.alerts.app-name:Tiza IA}") String app,
                        @Value("${tiza.alerts.max-per-hour:10}") int maxPerHour) {
        this.url = url == null ? "" : url.trim();
        this.app = app;
        this.maxPerHour = maxPerHour;
        var f = new SimpleClientHttpRequestFactory();
        f.setConnectTimeout(Duration.ofSeconds(5));
        f.setReadTimeout(Duration.ofSeconds(5));
        this.http = RestClient.builder().requestFactory(f).build();
    }

    public boolean enabled() { return !url.isEmpty(); }

    /** No bloquea la petición: el envío ocurre en otro hilo y sus fallos solo se registran. */
    public void alert(String method, String path, Throwable e) {
        if (!enabled() || !allowed(e.getClass().getName() + "@" + path)) return;
        String msg = e.getMessage() == null ? "" : e.getMessage().lines().findFirst().orElse("");
        msg = com.tizaia.ai.Anonymizer.mask(msg); // un error de BD puede citar un correo o un documento: se oculta
        if (msg.length() > 200) msg = msg.substring(0, 200) + "…";
        String text = "[" + app + "] Error 500 en " + method + " " + path + ": " + e.getClass().getSimpleName() + (msg.isEmpty() ? "" : " – " + msg);
        executor.execute(() -> {
            try {
                Map<String, String> body = new LinkedHashMap<>();
                body.put("text", text);     // Slack, Teams
                body.put("content", text);  // Discord
                http.post().uri(URI.create(url)).contentType(MediaType.APPLICATION_JSON).body(body).retrieve().toBodilessEntity();
            } catch (RuntimeException ex) {
                log.warn("No se pudo enviar la alerta de error: {}", ex.getClass().getSimpleName());
            }
        });
    }

    private synchronized boolean allowed(String key) {
        long now = System.currentTimeMillis();
        Long last = lastSent.get(key);
        if (last != null && now - last < SAME_ERROR_MS) return false;
        while (!hourly.isEmpty() && now - hourly.peekFirst() > HOUR_MS) hourly.pollFirst();
        if (hourly.size() >= maxPerHour) return false;
        hourly.addLast(now);
        lastSent.put(key, now);
        if (lastSent.size() > 500) lastSent.values().removeIf(t -> now - t > SAME_ERROR_MS);
        return true;
    }
}