package com.tizaia.web;

import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

/** Utilidades compartidas por los controladores. */
final class Requests {
    private Requests() {}

    /** IP del cliente. Detrás del proxy de Railway Tomcat ya la reemplaza por la real (forward-headers-strategy: native). */
    static String ip(HttpServletRequest req) { return req.getRemoteAddr(); }

    /**
     * Respuesta de descarga segura: SIEMPRE como archivo (nunca "inline"), con el tipo real, sin que el navegador
     * adivine otro y sin guardarla en caché.
     */
    static ResponseEntity<byte[]> download(String mime, String filename, byte[] bytes) {
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(mime))
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(filename, StandardCharsets.UTF_8).build().toString())
                .header("X-Content-Type-Options", "nosniff")
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(bytes);
    }
}
