package com.tizaia.web;

import com.tizaia.security.AuthUser;
import com.tizaia.security.RateLimiter;
import com.tizaia.service.WebPushService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Duration;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

/** Suscripción a notificaciones Web Push del dispositivo actual. */
@RestController
@RequestMapping("/api/push")
public class PushController {

    public record Keys(@NotBlank @Size(max = 200) String p256dh, @NotBlank @Size(max = 100) String auth) {}
    public record Subscribe(@NotBlank @Size(max = 800) String endpoint, @NotNull @Valid Keys keys) {}
    public record Unsubscribe(@NotBlank @Size(max = 800) String endpoint) {}

    private final WebPushService push;
    private final RateLimiter limiter;

    public PushController(WebPushService push, RateLimiter limiter) { this.push = push; this.limiter = limiter; }

    @GetMapping("/config")
    public Map<String, Object> config() { return Map.of("enabled", push.enabled(), "publicKey", push.publicKey()); }

    @PostMapping("/suscribir")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void subscribe(@AuthenticationPrincipal AuthUser user, @Valid @RequestBody Subscribe req) {
        limiter.check("push:" + user.id(), 20, Duration.ofMinutes(10));
        push.subscribe(user.id(), req.endpoint(), req.keys().p256dh(), req.keys().auth());
    }

    @DeleteMapping("/suscribir")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void unsubscribe(@AuthenticationPrincipal AuthUser user, @Valid @RequestBody Unsubscribe req) {
        push.unsubscribe(user.id(), req.endpoint());
    }
}