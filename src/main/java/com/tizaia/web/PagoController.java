package com.tizaia.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.tizaia.payment.WompiClient;
import com.tizaia.security.AuthUser;
import com.tizaia.security.RateLimiter;
import com.tizaia.service.Dto.*;
import com.tizaia.service.PagoService;
import jakarta.validation.Valid;
import java.time.Duration;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

/** Planes, suscripción y pagos con Wompi (RF-12, RF-13). */
@RestController
@RequestMapping("/api")
public class PagoController {

    private final PagoService pagos;
    private final WompiClient wompi;
    private final RateLimiter limiter;

    public PagoController(PagoService pagos, WompiClient wompi, RateLimiter limiter) {
        this.pagos = pagos;
        this.wompi = wompi;
        this.limiter = limiter;
    }

    @GetMapping("/planes")
    public List<PlanView> planes() { return pagos.plans(); }

    @GetMapping("/suscripcion")
    public SubscriptionView suscripcion(@AuthenticationPrincipal AuthUser user) { return pagos.subscription(user.id()); }

    @PostMapping("/pagos/checkout")
    public CheckoutResponse checkout(@AuthenticationPrincipal AuthUser user, @Valid @RequestBody CheckoutRequest req) {
        limiter.check("checkout:" + user.id(), 10, Duration.ofMinutes(10));
        return pagos.checkout(user.id(), req.plan());
    }

    @PostMapping("/pagos/confirmar")
    public ConfirmResponse confirmar(@AuthenticationPrincipal AuthUser user, @Valid @RequestBody ConfirmRequest req) {
        limiter.check("confirm:" + user.id(), 30, Duration.ofMinutes(5));
        return pagos.confirm(user.id(), req.transactionId());
    }

    /** Webhook de Wompi: público, pero solo se acepta con checksum válido. */
    @PostMapping("/pagos/wompi/webhook")
    public ResponseEntity<Void> webhook(@RequestBody JsonNode event) {
        if (!wompi.verifyEvent(event)) return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        pagos.handleEvent(event);
        return ResponseEntity.ok().build();
    }
}
