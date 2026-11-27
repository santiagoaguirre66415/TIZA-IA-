package com.tizaia.repository;

import com.tizaia.model.Message;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface MessageRepository extends JpaRepository<Message, Long> {
    List<Message> findByConversationIdOrderByCreatedAtAscIdAsc(Long conversationId);
    void deleteByConversationId(Long conversationId);

    @org.springframework.data.jpa.repository.Modifying
    @org.springframework.transaction.annotation.Transactional
    @org.springframework.data.jpa.repository.Query("delete from Message m where m.conversation.id in (select c.id from Conversation c where c.owner.id = :ownerId)")
    int deleteAllFor(Long ownerId);

    @org.springframework.data.jpa.repository.Query("select m.createdAt from Message m where m.author = :author and m.createdAt >= :since")
    List<java.time.Instant> times(com.tizaia.model.Message.Author author, java.time.Instant since);

    @org.springframework.data.jpa.repository.Query("select count(distinct m.conversation.owner.id) from Message m where m.author = :author and m.createdAt >= :since")
    long distinctUsers(com.tizaia.model.Message.Author author, java.time.Instant since);

    long countByFeedback(Short feedback);
}
