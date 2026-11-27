package com.tizaia.service;

import com.tizaia.model.Role;
import jakarta.validation.constraints.*;
import java.time.Instant;
import java.util.List;

/** Objetos de transferencia (JSON) de la API REST. */
public final class Dto {
    private Dto() {}

    public record RegisterRequest(
            @NotBlank(message = "El nombre es obligatorio") @Size(max = 120) String name,
            @NotBlank(message = "La institución educativa es obligatoria") @Size(max = 160) String institution,
            @NotBlank(message = "El correo es obligatorio") @Email(message = "Correo inválido") @Size(max = 160) String email,
            @NotBlank(message = "La contraseña es obligatoria") @Size(max = 200) String password,
            @AssertTrue(message = "Debes aceptar los términos y la política de tratamiento de datos") boolean acceptTerms) {}

    public record LoginRequest(
            @NotBlank(message = "El correo es obligatorio") @Size(max = 160) String email,
            @NotBlank(message = "La contraseña es obligatoria") @Size(max = 200) String password) {}

    public record ChangePasswordRequest(
            @NotBlank @Size(max = 200) String currentPassword,
            @NotBlank @Size(max = 200) String newPassword) {}

    public record AuditView(Long id, Instant createdAt, Long actorId, String action, String detail, String ip) {}

    /** El refresh token viaja solo en una cookie HttpOnly; aquí únicamente el access token de vida corta. */
    /**
     * Normal: {token, user}. Con la verificación en dos pasos activa, la contraseña correcta devuelve solo
     * {twoFactorRequired: true, challenge} y la sesión se abre al canjear el desafío con el código.
     */
    public record AuthResponse(String token, UserView user, Boolean twoFactorRequired, String challenge) {
        public AuthResponse(String token, UserView user) { this(token, user, null, null); }
    }

    public record TwoFactorVerifyRequest(@NotBlank String challenge, @NotBlank @Size(max = 40) String code) {}

    public record TwoFactorEnableRequest(@NotBlank @Size(max = 40) String code) {}

    /** Eliminar la cuenta: la contraseña (si la cuenta tiene), el código 2FA (si la tiene activa) y escribir ELIMINAR. */
    public record DeleteAccountRequest(@Size(max = 200) String password, @Size(max = 40) String code, @NotBlank @Size(max = 20) String confirm) {}
    public record TwoFactorDisableRequest(@NotBlank @Size(max = 200) String password, @NotBlank @Size(max = 40) String code) {}

    public record TwoFactorSetupView(String secret, String otpauthUrl, String qr) {}

    public record RecoveryCodesView(List<String> codes) {}

    public record SessionView(String id, String device, String ip, Instant startedAt, Instant lastSeenAt, boolean current) {}

    public record UserView(Long id, String name, String institution, String email, Role role,
                           String plan, String planLabel, boolean planActive, Instant planExpiresAt,
                           int quota, int used, boolean emailVerified, boolean twoFactorEnabled) {}

    public record ForgotRequest(@NotBlank(message = "El correo es obligatorio") @Size(max = 160) String email) {}

    public record ResetRequest(@NotBlank @Size(max = 200) String token,
                               @NotBlank(message = "Escribe la contraseña nueva") @Size(max = 200) String newPassword) {}

    public record TokenRequest(@NotBlank @Size(max = 200) String token) {}

    public record AdminUserView(Long id, String name, String institution, String email, Role role,
                                String plan, boolean planActive, Instant planExpiresAt, Instant createdAt,
                                boolean enabled) {}

    public record AskRequest(Long conversationId,
                             @NotBlank(message = "Escribe tu consulta") @Size(max = 8000, message = "La consulta es demasiado larga (máx. 8000 caracteres)") String prompt,
                             @Size(max = 3, message = "Puedes adjuntar hasta 3 archivos por consulta") List<Long> attachmentIds) {}

    public record AttachmentView(Long id, String name, String mime, long size) {}

    public record KnowledgeView(Long id, String title, String source, boolean active, int length, Instant createdAt) {}

    public record KnowledgeDetail(Long id, String title, String source, String keywords, String content, boolean active) {}

    public record KnowledgeRequest(
            @NotBlank(message = "El título es obligatorio") @Size(max = 200) String title,
            @Size(max = 200) String source,
            @NotBlank(message = "El contenido es obligatorio") @Size(max = 20000, message = "El contenido es demasiado largo (máx. 20.000 caracteres)") String content,
            @Size(max = 500) String keywords,
            boolean active) {}

    public record DocumentRequest(
            @NotBlank(message = "Indica el tipo de documento") @Size(max = 120) String tipo,
            @NotBlank(message = "Describe los hechos del caso") @Size(max = 8000) String hechos) {}

    public record AskResponse(Long conversationId, String title, String answer, Long messageId, List<String> sources) {}

    public record ConversationSummary(Long id, String title, Instant updatedAt) {}

    public record MessageView(Long id, String author, String text, Instant createdAt, List<AttachmentView> attachments,
                              List<String> sources, Integer feedback) {}

    public record RenameRequest(@NotBlank(message = "Escribe un nombre para el caso") @Size(max = 120, message = "El nombre es demasiado largo (máx. 120 caracteres)") String title) {}

    public record RatingRequest(@jakarta.validation.constraints.Min(-1) @jakarta.validation.constraints.Max(1) int value) {}

    public record DayCount(String date, long count) {}

    /** Resumen de uso para el administrador (sin contenido de consultas). */
    public record UsageView(List<DayCount> daily, long queriesLast30Days, long activeUsersLast30Days, long usersTotal,
                            long helpful, long notHelpful, java.util.Map<String, Long> activePlans) {}

    public record ConversationDetail(Long id, String title, List<MessageView> messages) {}



    public record PlanView(String plan, String label, long priceCop, boolean rag, int quota) {}

    public record AdminPlanView(String code, String label, long priceCop, boolean rag, int quota, boolean active) {}

    public record UpdatePlanRequest(
            @NotBlank(message = "El nombre del plan es obligatorio") @Size(max = 60) String label,
            @Min(value = 1000, message = "El precio mínimo es $1.000 COP") @Max(10_000_000) long priceCop,
            @Min(value = 1, message = "El cupo mínimo es 1 consulta") @Max(100_000) int quota,
            boolean rag, boolean active) {}

    public record PaymentView(String reference, String planLabel, long amountCop, String status,
                              Instant createdAt, Instant paidAt) {}

    public record SubscriptionView(UserView user, List<PaymentView> payments) {}

    public record CheckoutRequest(@NotBlank(message = "Elige un plan") @Size(max = 20) String plan) {}

    public record CheckoutResponse(String checkoutUrl, boolean simulated) {}

    /** Al volver de Wompi llega el id de transacción; para la pasarela simulada, la referencia. */
    public record ConfirmRequest(@NotBlank @Size(max = 100) String transactionId) {}

    public record ConfirmResponse(String status, UserView user) {}

    public record SetPlanRequest(@NotBlank @Size(max = 20) String plan, @Min(1) @Max(3650) int days) {}

    public record SetRoleRequest(@NotNull Role role) {}

    public record SetEnabledRequest(boolean enabled) {}
}
