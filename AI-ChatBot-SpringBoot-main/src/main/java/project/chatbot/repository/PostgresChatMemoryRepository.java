package project.chatbot.repository;

import org.springframework.ai.chat.memory.ChatMemoryRepository;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.MessageType;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import project.chatbot.entity.ChatMessageEntity;
import project.chatbot.entity.ConversationEntity;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

@Component
public class PostgresChatMemoryRepository implements ChatMemoryRepository {

    private static final String METADATA_DB_ID = "dbId";

    private final ChatMessageRepository chatMessageRepository;
    private final ConversationRepository conversationRepository;

    public PostgresChatMemoryRepository(ChatMessageRepository chatMessageRepository,
                                        ConversationRepository conversationRepository) {
        this.chatMessageRepository = chatMessageRepository;
        this.conversationRepository = conversationRepository;
    }

    @Override
    @Transactional(readOnly = true)
    public List<Message> findByConversationId(String conversationId) {
        return chatMessageRepository
                .findByConversationIdOrderByTimestampAscIdAsc(conversationId)
                .stream()
                .map(this::toMessage)
                .toList();
    }

    @Override
    @Transactional
    public void saveAll(String conversationId, List<Message> messages) {
        ConversationEntity conversation = conversationRepository.findById(conversationId)
                .orElseThrow(() -> new IllegalStateException("Conversation not found: " + conversationId));

        LocalDateTime now = LocalDateTime.now();
        for (Message message : messages) {
            if (message.getMetadata() != null && message.getMetadata().containsKey(METADATA_DB_ID)) {
                continue;
            }
            String role = message.getMessageType().getValue();
            String content = message.getText() != null ? message.getText() : "";
            ChatMessageEntity entity = new ChatMessageEntity(conversation, role, content, now);
            chatMessageRepository.save(entity);

            if ((conversation.getTitle() == null || conversation.getTitle().isBlank())
                    && MessageType.USER.getValue().equals(role)
                    && !content.isBlank()) {
                String trimmed = content.trim();
                conversation.setTitle(trimmed.length() > 40 ? trimmed.substring(0, 40) + "..." : trimmed);
            }
            now = now.plusNanos(1);
        }

        conversation.setUpdatedAt(LocalDateTime.now());
        conversationRepository.save(conversation);
    }

    @Override
    @Transactional
    public void deleteByConversationId(String conversationId) {
        chatMessageRepository.deleteByConversationId(conversationId);
    }

    @Override
    public List<String> findConversationIds() {
        return conversationRepository.findAll()
                .stream()
                .map(ConversationEntity::getId)
                .toList();
    }

    private Message toMessage(ChatMessageEntity entity) {
        Map<String, Object> metadata = Map.of(METADATA_DB_ID, entity.getId());
        if (MessageType.USER.getValue().equals(entity.getRole())) {
            return UserMessage.builder()
                    .text(entity.getContent())
                    .metadata(metadata)
                    .build();
        }
        return AssistantMessage.builder()
                .content(entity.getContent())
                .properties(metadata)
                .build();
    }
}
