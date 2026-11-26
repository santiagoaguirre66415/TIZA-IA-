package com.tizaia.repository;

import com.tizaia.model.Conversation;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ConversationRepository extends JpaRepository<Conversation, Long> {
    List<Conversation> findByOwnerIdOrderByUpdatedAtDesc(Long ownerId);

    /** Siempre se filtra por propietario: aislamiento entre usuarios (RNF-04). */
    Optional<Conversation> findByIdAndOwnerId(Long id, Long ownerId);
}
