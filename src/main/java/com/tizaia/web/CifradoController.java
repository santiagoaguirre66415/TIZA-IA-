package com.tizaia.web;

import static com.tizaia.web.Requests.ip;

import com.tizaia.security.AuthUser;
import com.tizaia.service.ReencryptionService;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

/** Rotación de la clave de cifrado (solo ADMIN): estado de la migración y arranque de la re-cifra. */
@RestController
@RequestMapping("/api/admin/cifrado")
public class CifradoController {

    private final ReencryptionService reencryption;

    public CifradoController(ReencryptionService reencryption) { this.reencryption = reencryption; }

    @GetMapping
    public ReencryptionService.Status estado() { return reencryption.status(); }

    @PostMapping("/rotar")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Map<String, Boolean> rotar(@AuthenticationPrincipal AuthUser actor, HttpServletRequest http) {
        reencryption.start(actor.id(), ip(http));
        return Map.of("started", true);
    }
}
