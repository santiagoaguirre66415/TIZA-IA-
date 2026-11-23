package com.tizaia.repository;

import com.tizaia.model.*;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

/** Interfaces de acceso a datos (Spring Data JPA). Se agrupan en un archivo por brevedad. */
public final class Repositories {
    private Repositories() {}

    public interface UserRepository extends JpaRepository<AppUser, Long> {
        Optional<AppUser> findByEmail(String email);
        boolean existsByEmail(String email);
        boolean existsByRole(Role role);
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
        Optional<Payment> findBySessionIdAndUserId(String sessionId, Long userId);
    }

    public interface KnowledgeRepository extends JpaRepository<KnowledgeEntry, Long> {}
}
