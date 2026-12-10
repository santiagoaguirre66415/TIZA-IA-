package com.tizaia.repository;

import com.tizaia.model.AppUser;
import com.tizaia.model.Role;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;

public interface UserRepository extends JpaRepository<AppUser, Long> {
    @Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from AppUser u where u.id = :id")
    Optional<AppUser> findByIdForUpdate(Long id);

    Optional<AppUser> findByEmail(String email);
    boolean existsByEmail(String email);
    java.util.List<AppUser> findByPlanExpiresAtBetween(java.time.Instant from, java.time.Instant to);

    /** Usuarios con plan activo por nombre de plan, contados en la base (mismo criterio que AppUser.planActive). */
    @Query("select u.plan.label, count(u) from AppUser u where u.plan.code <> :none and u.planExpiresAt > :cutoff group by u.plan.label order by u.plan.label")
    java.util.List<Object[]> activePlanCounts(String none, java.time.Instant cutoff);

    /**
     * Reclama el envío del aviso de vencimiento: marca el vencimiento como avisado solo si nadie lo había marcado. Devuelve 1
     * a quien lo consigue y 0 a los demás, así dos réplicas que corren la tarea a la vez no envían el aviso dos veces.
     */
    @Modifying
    @Transactional
    @Query("update AppUser u set u.expiryNoticeFor = :exp where u.id = :id and (u.expiryNoticeFor is null or u.expiryNoticeFor <> :exp)")
    int claimExpiryNotice(Long id, java.time.Instant exp);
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
