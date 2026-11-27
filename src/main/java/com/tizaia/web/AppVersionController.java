package com.tizaia.web;

import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Versión mínima exigida a las apps nativas (Android/iOS). La interfaz web se actualiza sola, pero el envoltorio nativo
 * solo cambia al publicar en la tienda: si se corrige algo grave en él, se sube la versión mínima y las apps más viejas
 * muestran un aviso para actualizar. Vacío = no se exige nada.
 */
@RestController
@RequestMapping("/api/app")
public class AppVersionController {

    private final String androidMin, iosMin, androidUrl, iosUrl;

    public AppVersionController(@Value("${tiza.app.android-min:}") String androidMin, @Value("${tiza.app.ios-min:}") String iosMin,
                                @Value("${tiza.app.android-url:}") String androidUrl, @Value("${tiza.app.ios-url:}") String iosUrl) {
        this.androidMin = androidMin;
        this.iosMin = iosMin;
        this.androidUrl = androidUrl;
        this.iosUrl = iosUrl;
    }

    @GetMapping("/version")
    public Map<String, Object> version() {
        return Map.of("android", Map.of("min", androidMin, "url", androidUrl), "ios", Map.of("min", iosMin, "url", iosUrl));
    }
}