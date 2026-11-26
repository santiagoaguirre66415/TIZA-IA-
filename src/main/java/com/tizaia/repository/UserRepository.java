package com.tizaia.repository;

import com.tizaia.model.AppUser;
import com.tizaia.model.Role;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;

public interface UserRepository extends JpaRepository<AppUser, Long> {
    Optional<AppUser> findByEmail(String email);
    boolean existsByEmail(String email);
    Optional<AppUser> findByOidcSubject(String oidcSubject);
    boolean existsByRole(Role role);

    /** Reserva atómica de 1 consulta: no hace nada (0 filas) si el cupo ya se agotó, aun con peticiones simultáneas. */
    @Modifying
    @Transactional
    @Query("update AppUser u set u.periodUsed = u.periodUsed + 1 where u.id = :id and u.periodUsed < :quota")
    int reserveQuery(Long id, int quota);

    @Modifying
    @Transactional
    @Query("update AppUser u set u.periodUsed = u.periodUsed - 1 where u.id = :id and u.periodUsed > 0")
    int refundQuery(Long id);
}
