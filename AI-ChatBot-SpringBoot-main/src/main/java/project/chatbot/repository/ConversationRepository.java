package project.chatbot.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import project.chatbot.entity.ConversationEntity;

import java.util.List;

public interface ConversationRepository extends JpaRepository<ConversationEntity, String> {

    List<ConversationEntity> findByUserIdOrderByUpdatedAtDesc(Long userId);
}
