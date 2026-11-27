package com.tizaia.web;

import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    private final com.tizaia.service.ErrorAlerter alerter;

    public GlobalExceptionHandler(com.tizaia.service.ErrorAlerter alerter) { this.alerter = alerter; }

    private static byte[] notFoundPage() {
        try (var in = GlobalExceptionHandler.class.getResourceAsStream("/static/error/404.html")) {
            return in == null ? null : in.readAllBytes();
        } catch (java.io.IOException ex) {
            return null;
        }
    }

    @ExceptionHandler(ApiException.class)
    ResponseEntity<Map<String, String>> api(ApiException e) {
        return ResponseEntity.status(e.status()).body(Map.of("error", e.getMessage()));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ResponseEntity<Map<String, String>> validation(MethodArgumentNotValidException e) {
        String msg = e.getBindingResult().getFieldErrors().stream()
                .map(f -> f.getDefaultMessage()).findFirst().orElse("Datos inválidos");
        return ResponseEntity.badRequest().body(Map.of("error", msg));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<Map<String, String>> unreadable(HttpMessageNotReadableException e) {
        return ResponseEntity.badRequest().body(Map.of("error", "Solicitud mal formada"));
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<?> other(Exception e, jakarta.servlet.http.HttpServletRequest req) {
        // Errores de HTTP de Spring (404 de ruta, 405, 415...) conservan su código en vez de volverse 500.
        if (e instanceof org.springframework.web.multipart.MaxUploadSizeExceededException) {
            return ResponseEntity.status(413).body(Map.of("error", "El archivo supera el máximo de 5 MB"));
        }
        if (e instanceof org.springframework.web.ErrorResponse er && er.getStatusCode().is4xxClientError()) {
            // Una página web inexistente muestra la página 404 de la marca; la API responde JSON.
            if (er.getStatusCode().value() == 404 && !req.getRequestURI().startsWith("/api/")) {
                byte[] page = notFoundPage();
                if (page != null) return ResponseEntity.status(404).contentType(new org.springframework.http.MediaType("text", "html", java.nio.charset.StandardCharsets.UTF_8)).body(page);
            }
            return ResponseEntity.status(er.getStatusCode()).body(Map.of("error", "Solicitud no válida"));
        }
        log.error("Error no controlado", e);
        alerter.alert(req.getMethod(), req.getRequestURI(), e);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(Map.of("error", "Error interno del servidor"));
    }
}
