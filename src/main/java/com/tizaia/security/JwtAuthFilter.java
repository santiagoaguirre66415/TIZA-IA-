package com.tizaia.security;

import com.tizaia.model.Role;
import com.tizaia.repository.UserRepository;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
public class JwtAuthFilter extends OncePerRequestFilter {

    private final JwtService jwt;
    private final UserRepository users;
    private final RefreshTokenService sessions;
    private final boolean requireAdminTwoFactor;

    public JwtAuthFilter(JwtService jwt, UserRepository users, RefreshTokenService sessions,
                         @Value("${tiza.security.require-admin-2fa:false}") boolean requireAdminTwoFactor) {
        this.jwt = jwt;
        this.users = users;
        this.sessions = sessions;
        this.requireAdminTwoFactor = requireAdminTwoFactor;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        String header = req.getHeader("Authorization");
        if (header != null && header.startsWith("Bearer ")) {
            // Sesión cerrada, versión de tokens vieja o cuenta desactivada = el token deja de servir al instante.
            var parsed = jwt.parse(header.substring(7)).filter(p -> sessions.isActive(p.sessionId())).orElse(null);
            var user = parsed == null ? null : users.findById(parsed.userId())
                    .filter(u -> u.isEnabled() && u.getTokenVersion() == parsed.tokenVersion()).orElse(null);
            if (user != null) {
                // En producción un administrador debe tener la verificación en dos pasos para usar el panel.
                if (requireAdminTwoFactor && user.getRole() == Role.ADMIN && !user.isTwoFactorEnabled()
                        && req.getRequestURI().startsWith("/api/admin")) {
                    res.setStatus(HttpServletResponse.SC_FORBIDDEN);
                    res.setContentType("application/json;charset=UTF-8");
                    res.getOutputStream().write(("{\"error\":\"Activa la verificación en dos pasos en tu cuenta para usar la "
                            + "administración.\",\"code\":\"2FA_REQUIRED\"}").getBytes(StandardCharsets.UTF_8));
                    return;
                }
                var principal = new AuthUser(user.getId(), user.getEmail(), user.getRole(), parsed.sessionId());
                SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                        principal, null, List.of(new SimpleGrantedAuthority("ROLE_" + user.getRole().name()))));
            }
        }
        chain.doFilter(req, res);
    }
}
