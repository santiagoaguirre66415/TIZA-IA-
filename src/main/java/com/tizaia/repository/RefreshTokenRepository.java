package com.tizaia.repository;

import com.tizaia.model.RefreshToken;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface RefreshTokenRepository extends JpaRepository<RefreshToken, Long> {
    Optional<RefreshToken> findByTokenHash(String tokenHash);

    /** El "token vigente" de cada sesión: el último emitido de la familia (no usado, no revocado, no vencido). */
    List<RefreshToken> findByUserIdAndRevokedFalseAndUsedAtIsNullAndExpiresAtAfterOrderByCreatedAtDesc(Long userId, Instant now);

    boolean existsByFamilyIdAndRevokedFalseAndUsedAtIsNullAndExpiresAtAfter(String familyId, Instant now);

    @Modifying
    @Query("update RefreshToken t set t.revoked = true where t.familyId = :family")
    int revokeFamily(String family);

    /** Cierra una sesión solo si pertenece al usuario (devuelve 0 si no es suya o no existe). */
    @Modifying
    @Query("update RefreshToken t set t.revoked = true where t.familyId = :family and t.userId = :userId")
    int revokeFamilyOf(String family, Long userId);

    @Modifying
    @Query("update RefreshToken t set t.revoked = true where t.userId = :userId and t.familyId <> :keep and t.revoked = false")
    int revokeOthers(Long userId, String keep);

    @Modifying
    @Query("update RefreshToken t set t.revoked = true where t.userId = :userId")
    int revokeAllForUser(Long userId);

    @Modifying
    @Query("delete from RefreshToken t where t.expiresAt < :now")
    int deleteExpired(Instant now);

    @Modifying
    @org.springframework.transaction.annotation.Transactional
    @Query("delete from RefreshToken t where t.userId = :userId")
    int deleteAllFor(Long userId);
}
