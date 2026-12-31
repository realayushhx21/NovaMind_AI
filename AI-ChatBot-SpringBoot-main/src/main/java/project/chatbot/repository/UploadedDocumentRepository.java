package project.chatbot.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import project.chatbot.entity.UploadedDocumentEntity;

import java.util.List;
import java.util.Optional;

public interface UploadedDocumentRepository extends JpaRepository<UploadedDocumentEntity, Long> {

    List<UploadedDocumentEntity> findByConversationIdAndUserIdOrderByUploadedAtAsc(String conversationId, Long userId);

    Optional<UploadedDocumentEntity> findByConversationIdAndUserIdAndFileName(String conversationId, Long userId, String fileName);

    boolean existsByConversationIdAndFileName(String conversationId, String fileName);

    void deleteByConversationId(String conversationId);
}
