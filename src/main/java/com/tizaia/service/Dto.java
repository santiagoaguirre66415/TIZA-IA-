package com.tizaia.service;

import com.tizaia.model.Plan;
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
    public record AuthResponse(String token, UserView user) {}

    public record UserView(Long id, String name, String institution, String email, Role role,
                           Plan plan, String planLabel, boolean planActive, Instant planExpiresAt) {}

    public record AdminUserView(Long id, String name, String institution, String email, Role role,
                                Plan plan, boolean planActive, Instant planExpiresAt, Instant createdAt,
                                boolean enabled) {}

    public record AskRequest(Long conversationId,
                             @NotBlank(message = "Escribe tu consulta") @Size(max = 8000, message = "La consulta es demasiado larga (máx. 8000 caracteres)") String prompt) {}

    public record DocumentRequest(
            @NotBlank(message = "Indica el tipo de documento") @Size(max = 120) String tipo,
            @NotBlank(message = "Describe los hechos del caso") @Size(max = 8000) String hechos) {}

    public record AskResponse(Long conversationId, String title, String answer) {}

    public record ConversationSummary(Long id, String title, Instant updatedAt) {}

    public record MessageView(String author, String text, Instant createdAt) {}

    public record ConversationDetail(Long id, String title, List<MessageView> messages) {}

    public record PlanView(Plan plan, String label, long priceCop, boolean rag) {}

    public record CheckoutRequest(@NotNull(message = "Elige un plan") Plan plan) {}

    public record CheckoutResponse(String checkoutUrl, boolean simulated) {}

    /** Al volver de Wompi llega el id de transacción; para la pasarela simulada, la referencia. */
    public record ConfirmRequest(@NotBlank @Size(max = 100) String transactionId) {}

    public record ConfirmResponse(String status, UserView user) {}

    public record SetPlanRequest(@NotNull Plan plan, @Min(1) @Max(3650) int days) {}

    public record SetRoleRequest(@NotNull Role role) {}

    public record SetEnabledRequest(boolean enabled) {}
}
