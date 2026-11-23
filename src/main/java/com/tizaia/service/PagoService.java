package com.tizaia.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.tizaia.model.AppUser;
import com.tizaia.model.Payment;
import com.tizaia.model.Plan;
import com.tizaia.repository.Repositories.PaymentRepository;
import com.tizaia.repository.Repositories.UserRepository;
import com.tizaia.service.Dto.*;
import com.tizaia.web.ApiException;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * Suscripciones (RF-12) y pasarela de pagos (RF-13).
 * Con STRIPE_SECRET_KEY usa Stripe Checkout (el usuario paga en la página de Stripe: la app nunca ve
 * datos de tarjeta, RNF-03). Sin clave usa una pasarela SIMULADA, permitida solo en localhost.
 */
@Service
public class PagoService {

    private static final Logger log = LoggerFactory.getLogger(PagoService.class);
    private static final Duration PLAN_DURATION = Duration.ofDays(30);

    private final UserRepository users;
    private final PaymentRepository payments;
    private final RestClient stripe;
    private final String stripeKey;
    private final String publicUrl;

    public PagoService(UserRepository users, PaymentRepository payments,
                       @Value("${tiza.stripe.secret-key:}") String stripeKey,
                       @Value("${tiza.public-url}") String publicUrl) {
        this.users = users;
        this.payments = payments;
        this.stripeKey = stripeKey;
        this.publicUrl = publicUrl;
        this.stripe = RestClient.builder().baseUrl("https://api.stripe.com").build();
        if (stripeKey.isBlank()) log.warn("STRIPE_SECRET_KEY no definida: pasarela de pagos SIMULADA (solo desarrollo).");
    }

    public List<PlanView> plans() {
        return Arrays.stream(Plan.values()).filter(p -> p != Plan.NINGUNO)
                .map(p -> new PlanView(p, p.label(), p.priceCop(), p.rag())).toList();
    }

    @Transactional
    public CheckoutResponse checkout(Long userId, Plan plan) {
        if (plan == Plan.NINGUNO) throw new ApiException(400, "Plan inválido");
        AppUser user = users.findById(userId).orElseThrow(() -> new ApiException(401, "Sesión inválida"));

        if (stripeKey.isBlank()) {
            if (!simulatedAllowed()) throw new ApiException(503, "La pasarela de pagos no está configurada.");
            String sessionId = "sim_" + UUID.randomUUID();
            payments.save(new Payment(user, plan, plan.priceCop(), sessionId));
            return new CheckoutResponse(publicUrl + "/pago-simulado.html?session=" + sessionId + "&plan=" + plan.name(), true);
        }

        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("mode", "payment");
        form.add("success_url", publicUrl + "/app.html?pago=ok&session_id={CHECKOUT_SESSION_ID}");
        form.add("cancel_url", publicUrl + "/app.html?pago=cancelado");
        form.add("customer_email", user.getEmail());
        form.add("line_items[0][quantity]", "1");
        form.add("line_items[0][price_data][currency]", "cop");
        // Stripe maneja COP con 2 decimales: se multiplica por 100.
        form.add("line_items[0][price_data][unit_amount]", String.valueOf(plan.priceCop() * 100));
        form.add("line_items[0][price_data][product_data][name]", "Tiza.ia – " + plan.label() + " (30 días)");
        try {
            JsonNode res = stripe.post().uri("/v1/checkout/sessions")
                    .headers(h -> h.setBasicAuth(stripeKey, ""))
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(form).retrieve().body(JsonNode.class);
            payments.save(new Payment(user, plan, plan.priceCop(), res.path("id").asText()));
            return new CheckoutResponse(res.path("url").asText(), false);
        } catch (RestClientException e) {
            log.warn("Stripe no pudo crear la sesión de pago: {}", e.getClass().getSimpleName());
            throw new ApiException(502, "No se pudo iniciar el pago. Intenta de nuevo.");
        }
    }

    /** Confirma el pago consultando a la pasarela (nunca se confía en lo que diga el navegador). */
    @Transactional
    public UserView confirm(Long userId, String sessionId) {
        Payment p = payments.findBySessionIdAndUserId(sessionId, userId)
                .orElseThrow(() -> new ApiException(404, "Pago no encontrado"));
        AppUser user = p.getUser();
        if (p.getStatus() == Payment.Status.PAID) return AuthService.view(user);

        if (sessionId.startsWith("sim_")) {
            if (!stripeKey.isBlank() || !simulatedAllowed()) throw new ApiException(400, "Pago simulado no permitido");
        } else {
            try {
                JsonNode s = stripe.get().uri("/v1/checkout/sessions/{id}", sessionId)
                        .headers(h -> h.setBasicAuth(stripeKey, "")).retrieve().body(JsonNode.class);
                boolean paid = "paid".equals(s.path("payment_status").asText())
                        && "cop".equalsIgnoreCase(s.path("currency").asText())
                        && s.path("amount_total").asLong() == p.getAmountCop() * 100;
                if (!paid) throw new ApiException(402, "El pago aún no está confirmado.");
            } catch (RestClientException e) {
                throw new ApiException(502, "No se pudo verificar el pago. Intenta de nuevo.");
            }
        }

        Instant base = user.planActive() && user.getPlan() == p.getPlan() ? user.getPlanExpiresAt() : Instant.now();
        user.setPlan(p.getPlan());
        user.setPlanExpiresAt(base.plus(PLAN_DURATION));
        p.setStatus(Payment.Status.PAID);
        return AuthService.view(user);
    }

    private boolean simulatedAllowed() {
        return publicUrl.startsWith("http://localhost") || publicUrl.startsWith("http://127.0.0.1");
    }
}
