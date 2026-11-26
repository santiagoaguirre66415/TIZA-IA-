package com.tizaia.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.tizaia.model.AppUser;
import com.tizaia.model.Payment;
import com.tizaia.model.Plan;
import com.tizaia.payment.WompiClient;
import com.tizaia.repository.Repositories.PaymentRepository;
import com.tizaia.repository.Repositories.PlanRepository;
import com.tizaia.repository.Repositories.UserRepository;
import com.tizaia.service.Dto.*;
import com.tizaia.web.ApiException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Suscripciones (RF-12) y pagos con Wompi (RF-13). El usuario paga en el checkout de Wompi; el plan se
 * activa solo cuando Wompi lo confirma (webhook firmado o consulta directa a su API), con monto y moneda
 * verificados y de forma idempotente. Sin credenciales de Wompi hay una pasarela SIMULADA solo en localhost.
 */
@Service
public class PagoService {

    private static final Logger log = LoggerFactory.getLogger(PagoService.class);
    private static final Duration PLAN_DURATION = Duration.ofDays(30);
    static final String SIM_PREFIX = "SIM-";

    private final UserRepository users;
    private final PaymentRepository payments;
    private final PlanRepository planRepo;
    private final WompiClient wompi;
    private final AuditService audit;
    private final String publicUrl;

    public PagoService(UserRepository users, PaymentRepository payments, PlanRepository planRepo, WompiClient wompi,
                       AuditService audit, @Value("${tiza.public-url}") String publicUrl) {
        this.planRepo = planRepo;
        this.users = users;
        this.payments = payments;
        this.wompi = wompi;
        this.audit = audit;
        this.publicUrl = publicUrl;
    }

    /** Planes que se pueden comprar hoy (activos, sin el plan interno "Sin plan"). */
    public List<PlanView> plans() {
        return planRepo.findByActiveTrueAndCodeNotOrderBySortOrderAsc(Plan.NONE).stream()
                .map(p -> new PlanView(p.getCode(), p.getLabel(), p.getPriceCop(), p.isRag(), p.getQuota())).toList();
    }

    /** Suscripción del usuario: plan, uso del cupo y sus últimos pagos (solo los suyos). */
    @Transactional(readOnly = true)
    public SubscriptionView subscription(Long userId) {
        AppUser user = users.findById(userId).orElseThrow(() -> new ApiException(401, "Sesión inválida"));
        List<PaymentView> history = payments.findTop20ByUserIdOrderByIdDesc(userId).stream()
                .map(p -> new PaymentView(p.getReference(), p.getPlan().getLabel(), p.getAmountCop(),
                        p.getStatus().name(), p.getCreatedAt(), p.getPaidAt())).toList();
        return new SubscriptionView(AuthService.view(user), history);
    }

    @Transactional
    public CheckoutResponse checkout(Long userId, String planCode) {
        Plan plan = planRepo.findById(planCode).filter(p -> p.isActive() && !p.isNone() && p.getPriceCop() > 0)
                .orElseThrow(() -> new ApiException(400, "Plan inválido"));
        AppUser user = users.findById(userId).orElseThrow(() -> new ApiException(401, "Sesión inválida"));
        if (!user.isEmailVerified()) {
            throw new ApiException(403, "Verifica tu correo para contratar un plan. Te enviamos un enlace al registrarte.");
        }
        String reference = "TIZA-" + UUID.randomUUID();

        if (!wompi.configured()) {
            if (!simulatedAllowed()) throw new ApiException(503, "La pasarela de pagos no está configurada.");
            payments.save(new Payment(user, plan, plan.getPriceCop(), reference));
            return new CheckoutResponse(publicUrl + "/pago-simulado.html?id=" + SIM_PREFIX + reference + "&plan=" + plan.getCode(), true);
        }
        payments.save(new Payment(user, plan, plan.getPriceCop(), reference));
        audit.record(userId, "CHECKOUT_STARTED", reference + " " + plan.getCode(), null);
        return new CheckoutResponse(wompi.checkoutUrl(reference, plan.getPriceCop(), publicUrl + "/app.html", user.getEmail()), false);
    }

    /** Retorno del navegador: se consulta a Wompi (o se simula en local) y se aplica el resultado. */
    @Transactional
    public ConfirmResponse confirm(Long userId, String transactionId) {
        JsonNode tx;
        if (transactionId.startsWith(SIM_PREFIX)) {
            if (wompi.configured() || !simulatedAllowed()) throw new ApiException(400, "Pago simulado no permitido");
            String reference = transactionId.substring(SIM_PREFIX.length());
            Payment p = payments.findByReferenceAndUserId(reference, userId)
                    .orElseThrow(() -> new ApiException(404, "Pago no encontrado"));
            tx = new com.fasterxml.jackson.databind.ObjectMapper().createObjectNode()
                    .put("id", transactionId).put("status", "APPROVED").put("reference", reference)
                    .put("currency", WompiClient.CURRENCY).put("amount_in_cents", p.getAmountCop() * 100);
        } else {
            tx = wompi.fetchTransaction(transactionId);
            if (tx == null || tx.path("reference").asText("").isBlank()) {
                throw new ApiException(502, "No se pudo verificar el pago. Intenta de nuevo en unos segundos.");
            }
            // Solo el dueño del pago puede confirmarlo desde el navegador.
            payments.findByReferenceAndUserId(tx.path("reference").asText(), userId)
                    .orElseThrow(() -> new ApiException(404, "Pago no encontrado"));
        }
        Payment.Status status = apply(tx);
        AppUser user = users.findById(userId).orElseThrow();
        return new ConfirmResponse(status.name(), AuthService.view(user));
    }

    /** Evento firmado de Wompi (transaction.updated). La firma ya fue verificada por el controlador. */
    @Transactional
    public void handleEvent(JsonNode event) {
        if (!"transaction.updated".equals(event.path("event").asText())) return;
        JsonNode tx = event.path("data").path("transaction");
        if (tx.isMissingNode()) return;
        try {
            apply(tx);
        } catch (ApiException e) {
            log.warn("Evento de Wompi ignorado: {}", e.getMessage());
        }
    }

    /**
     * Aplica el estado de una transacción a su pago. Idempotente: un pago ya acreditado no se acredita de nuevo,
     * y el monto/moneda deben coincidir con lo que registramos al iniciar el checkout.
     */
    Payment.Status apply(JsonNode tx) {
        String reference = tx.path("reference").asText("");
        Payment p = payments.lockByReference(reference).orElseThrow(() -> new ApiException(404, "Pago no encontrado"));
        if (p.getStatus() == Payment.Status.PAID) return Payment.Status.PAID;

        String wompiStatus = tx.path("status").asText("");
        switch (wompiStatus) {
            case "APPROVED" -> {
                boolean valid = WompiClient.CURRENCY.equalsIgnoreCase(tx.path("currency").asText(WompiClient.CURRENCY))
                        && tx.path("amount_in_cents").asLong(-1) == p.getAmountCop() * 100;
                if (!valid) {
                    audit.record(p.getUser().getId(), "PAYMENT_MISMATCH", p.getReference(), null);
                    throw new ApiException(400, "El monto del pago no coincide");
                }
                AppUser user = p.getUser();
                boolean renewal = user.planActive() && user.getPlan().getCode().equals(p.getPlan().getCode());
                Instant base = renewal ? user.getPlanExpiresAt() : Instant.now();
                // Cada pago de 30 días trae un cupo nuevo (también al renovar).
                user.startPeriod(p.getPlan(), base.plus(PLAN_DURATION));
                p.setStatus(Payment.Status.PAID);
                p.setPaidAt(Instant.now());
                p.setProviderTransactionId(tx.path("id").asText(null));
                audit.record(user.getId(), "PAYMENT_APPROVED", p.getReference() + " " + p.getPlan().getCode(), null);
            }
            case "DECLINED", "VOIDED", "ERROR" -> {
                p.setStatus(Payment.Status.DECLINED);
                p.setProviderTransactionId(tx.path("id").asText(null));
                audit.record(p.getUser().getId(), "PAYMENT_" + wompiStatus, p.getReference(), null);
            }
            default -> { /* PENDING: se espera el siguiente evento */ }
        }
        return p.getStatus();
    }

    private boolean simulatedAllowed() {
        return publicUrl.startsWith("http://localhost") || publicUrl.startsWith("http://127.0.0.1");
    }
}
