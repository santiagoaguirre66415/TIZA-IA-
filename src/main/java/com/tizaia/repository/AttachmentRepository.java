package com.tizaia.repository;

import com.tizaia.model.Attachment;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;

public interface AttachmentRepository extends JpaRepository<Attachment, Long> {
    Optional<Attachment> findByIdAndOwnerId(Long id, Long ownerId);
    List<Attachment> findByMessageIdIn(Collection<Long> messageIds);
    List<Attachment> findByOwnerIdAndMessageIdIsNull(Long ownerId);
    long countByOwnerIdAndMessageIdIsNull(Long ownerId);

    @Query("select coalesce(sum(a.sizeBytes), 0) from Attachment a where a.ownerId = :ownerId")
    long totalBytes(Long ownerId);

    @Modifying
    @Transactional
    @Query("delete from Attachment a where a.messageId in (select m.id from Message m where m.conversation.id = :conversationId)")
    int deleteByConversation(Long conversationId);

    @Modifying
    @Transactional
    @Query("delete from Attachment a where a.messageId is null and a.createdAt < :before")
    int deleteOrphans(Instant before);

    @Modifying
    @Transactional
    @Query("delete from Attachment a where a.ownerId = :ownerId")
    int deleteAllFor(Long ownerId);
}
