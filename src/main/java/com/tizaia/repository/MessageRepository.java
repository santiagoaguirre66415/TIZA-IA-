package com.tizaia.repository;

import com.tizaia.model.Message;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface MessageRepository extends JpaRepository<Message, Long> {
    List<Message> findByConversationIdOrderByCreatedAtAscIdAsc(Long conversationId);
    void deleteByConversationId(Long conversationId);
}
