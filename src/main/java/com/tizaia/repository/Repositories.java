package com.tizaia.repository;

import com.tizaia.model.*;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

/** Interfaces de acceso a datos (Spring Data JPA). Se agrupan en un archivo por brevedad. */
public final class Repositories {
    private Repositories() {}

    public interface UserRepository extends JpaRepository<AppUser, Long> {
        Optional<AppUser> findByEmail(String email);
        boolean existsByEmail(String email);
        boolean existsByRole(Role role);

        /** Reserva atómica de 1 consulta: no hace nada (0 filas) si el cupo ya se agotó, aun con peticiones simultáneas. */
        @Modifying
        @org.springframework.transaction.annotation.Transactional
        @Query("update AppUser u set u.periodUsed = u.periodUsed + 1 where u.id = :id and u.periodUsed < :quota")
        int reserveQuery(Long id, int quota);

        @Modifying
        @org.springframework.transaction.annotation.Transactional
        @Query("update AppUser u set u.periodUsed = u.periodUsed - 1 where u.id = :id and u.periodUsed > 0")
        int refundQuery(Long id);
    }

    public interface PlanRepository extends JpaRepository<Plan, String> {
        List<Plan> findByActiveTrueAndCodeNotOrderBySortOrderAsc(String excludedCode);
        List<Plan> findByCodeNotOrderBySortOrderAsc(String excludedCode);
    }

    public interface ConversationRepository extends JpaRepository<Conversation, Long> {
        List<Conversation> findByOwnerIdOrderByUpdatedAtDesc(Long ownerId);
        /** Siempre se filtra por propietario: aislamiento entre usuarios (RNF-04). */
        Optional<Conversation> findByIdAndOwnerId(Long id, Long ownerId);
    }

    public interface MessageRepository extends JpaRepository<Message, Long> {
        List<Message> findByConversationIdOrderByCreatedAtAscIdAsc(Long conversationId);
        void deleteByConversationId(Long conversationId);
    }

    public interface PaymentRepository extends JpaRepository<Payment, Long> {
        Optional<Payment> findByReference(String reference);

        /** Bloqueo de fila: webhook y retorno del navegador pueden llegar a la vez y no deben acreditar dos veces. */
        @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
        @Query("select p from Payment p where p.reference = :reference")
        Optional<Payment> lockByReference(String reference);
        Optional<Payment> findByReferenceAndUserId(String reference, Long userId);
        List<Payment> findTop20ByUserIdOrderByIdDesc(Long userId);
    }

    public interface KnowledgeRepository extends JpaRepository<KnowledgeEntry, Long> {
        List<KnowledgeEntry> findByActiveTrue();
        List<KnowledgeEntry> findAllByOrderByIdDesc();
    }

    public interface RefreshTokenRepository extends JpaRepository<RefreshToken, Long> {
        Optional<RefreshToken> findByTokenHash(String tokenHash);

        @Modifying
        @Query("update RefreshToken t set t.revoked = true where t.familyId = :family")
        int revokeFamily(String family);

        @Modifying
        @Query("update RefreshToken t set t.revoked = true where t.userId = :userId")
        int revokeAllForUser(Long userId);

        @Modifying
        @Query("delete from RefreshToken t where t.expiresAt < :now")
        int deleteExpired(Instant now);
    }

    public interface AttachmentRepository extends JpaRepository<Attachment, Long> {
        Optional<Attachment> findByIdAndOwnerId(Long id, Long ownerId);
        List<Attachment> findByMessageIdIn(java.util.Collection<Long> messageIds);
        List<Attachment> findByOwnerIdAndMessageIdIsNull(Long ownerId);
        long countByOwnerIdAndMessageIdIsNull(Long ownerId);

        @Query("select coalesce(sum(a.sizeBytes), 0) from Attachment a where a.ownerId = :ownerId")
        long totalBytes(Long ownerId);

        @Modifying
        @org.springframework.transaction.annotation.Transactional
        @Query("delete from Attachment a where a.messageId in (select m.id from Message m where m.conversation.id = :conversationId)")
        int deleteByConversation(Long conversationId);

        @Modifying
        @org.springframework.transaction.annotation.Transactional
        @Query("delete from Attachment a where a.messageId is null and a.createdAt < :before")
        int deleteOrphans(Instant before);
    }

    public interface EmailTokenRepository extends JpaRepository<EmailToken, Long> {
        Optional<EmailToken> findByTokenHash(String tokenHash);

        @Modifying
        @org.springframework.transaction.annotation.Transactional
        @Query("delete from EmailToken t where t.userId = :userId and t.purpose = :purpose and t.usedAt is null")
        int deleteUnused(Long userId, EmailToken.Purpose purpose);

        @Modifying
        @org.springframework.transaction.annotation.Transactional
        @Query("delete from EmailToken t where t.expiresAt < :now")
        int deleteExpired(Instant now);
    }

    public interface AuditRepository extends JpaRepository<AuditEvent, Long> {
        List<AuditEvent> findTop100ByOrderByIdDesc();
    }
}
