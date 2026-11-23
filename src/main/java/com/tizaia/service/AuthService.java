package com.tizaia.service;

import com.tizaia.model.AppUser;
import com.tizaia.repository.Repositories.UserRepository;
import com.tizaia.security.JwtService;
import com.tizaia.service.Dto.*;
import com.tizaia.web.ApiException;
import java.util.Locale;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

@Service
public class AuthService {

    private final UserRepository users;
    private final PasswordEncoder encoder;
    private final JwtService jwt;

    public AuthService(UserRepository users, PasswordEncoder encoder, JwtService jwt) {
        this.users = users;
        this.encoder = encoder;
        this.jwt = jwt;
        this.dummyHash = encoder.encode("tiza-dummy-password");
    }

    private final String dummyHash;

    /** RF-06: registro. El rol siempre es USER; los administradores no se crean desde la API pública. */
    public AuthResponse register(RegisterRequest req) {
        String email = req.email().trim().toLowerCase(Locale.ROOT);
        if (users.existsByEmail(email)) throw new ApiException(409, "Ya existe una cuenta con ese correo");
        AppUser u = new AppUser();
        u.setName(req.name().trim());
        u.setInstitution(req.institution().trim());
        u.setEmail(email);
        u.setPasswordHash(encoder.encode(req.password()));
        users.save(u);
        return new AuthResponse(jwt.issue(u), view(u));
    }

    /** RF-07: autenticación. El mismo mensaje para correo o contraseña incorrectos evita enumerar cuentas. */
    public AuthResponse login(LoginRequest req) {
        AppUser u = users.findByEmail(req.email().trim().toLowerCase(Locale.ROOT)).orElse(null);
        // Se compara siempre contra un hash para que el tiempo de respuesta no revele si el correo existe.
        String hash = u != null ? u.getPasswordHash() : dummyHash;
        boolean ok = encoder.matches(req.password(), hash);
        if (u == null || !ok) throw new ApiException(401, "Correo o contraseña incorrectos");
        return new AuthResponse(jwt.issue(u), view(u));
    }

    public UserView me(Long userId) {
        return view(users.findById(userId).orElseThrow(() -> new ApiException(401, "Sesión inválida")));
    }

    public static UserView view(AppUser u) {
        return new UserView(u.getId(), u.getName(), u.getInstitution(), u.getEmail(), u.getRole(),
                u.getPlan(), u.getPlan().label(), u.planActive(), u.getPlanExpiresAt());
    }

}
