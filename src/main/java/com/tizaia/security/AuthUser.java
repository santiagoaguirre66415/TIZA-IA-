package com.tizaia.security;

import com.tizaia.model.Role;

/** Identidad autenticada extraída del JWT y disponible en los controladores. {@code sid} es el id de su sesión. */
public record AuthUser(Long id, String email, Role role, String sid) {}
