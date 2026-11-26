package com.tizaia.security;

import com.tizaia.web.ApiException;
import java.time.Duration;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Limitador de ritmo en memoria (ventana fija). Protege el login/registro contra fuerza bruta y la
 * API de IA contra abuso de costo. Con varias instancias cada una cuenta por separado; si se escala
 * horizontalmente, reemplazar por un almacén compartido (Redis) manteniendo esta interfaz.
 */
@Component
public class RateLimiter {

    private record Window(long startMillis, int count) {}

    private final Map<String, Window> windows = new ConcurrentHashMap<>();

    /** @throws ApiException 429 si se superan {@code max} intentos en {@code period}. */
    public void check(String key, int max, Duration period) {
        long now = System.currentTimeMillis();
        long len = period.toMillis();
        Window w = windows.compute(key, (k, old) ->
                old == null || now - old.startMillis() >= len ? new Window(now, 1) : new Window(old.startMillis(), old.count() + 1));
        if (w.count() > max) {
            long retry = Math.max(1, (w.startMillis() + len - now) / 1000);
            throw new ApiException(429, "Demasiados intentos. Espera " + retry + " segundos e inténtalo de nuevo.");
        }
    }

    @Scheduled(fixedDelay = 300_000)
    void purge() {
        long now = System.currentTimeMillis();
        for (Iterator<Map.Entry<String, Window>> it = windows.entrySet().iterator(); it.hasNext(); ) {
            if (now - it.next().getValue().startMillis() > 3_600_000) it.remove();
        }
    }
}
