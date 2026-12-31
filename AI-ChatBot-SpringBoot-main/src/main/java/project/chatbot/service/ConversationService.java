package project.chatbot.service;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import project.chatbot.controller.MessageResponse;
import project.chatbot.controller.SessionSummary;
import project.chatbot.entity.ConversationEntity;
import project.chatbot.entity.UserEntity;
import project.chatbot.exception.BadRequestException;
import project.chatbot.exception.ResourceNotFoundException;
import project.chatbot.repository.ChatMessageRepository;
import project.chatbot.repository.ConversationRepository;
import project.chatbot.repository.UploadedDocumentRepository;
import project.chatbot.repository.UserRepository;

import java.time.LocalDateTime;
import java.util.List;

@Service
public class ConversationService {

    private final ConversationRepository conversationRepository;
    private final ChatMessageRepository chatMessageRepository;
    private final UploadedDocumentRepository uploadedDocumentRepository;
    private final UserRepository userRepository;
    private final RagService ragService;

    public ConversationService(ConversationRepository conversationRepository,
                               ChatMessageRepository chatMessageRepository,
                               UploadedDocumentRepository uploadedDocumentRepository,
                               UserRepository userRepository,
                               RagService ragService) {
        this.conversationRepository = conversationRepository;
        this.chatMessageRepository = chatMessageRepository;
        this.uploadedDocumentRepository = uploadedDocumentRepository;
        this.userRepository = userRepository;
        this.ragService = ragService;
    }

    public String validateSessionId(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            throw new BadRequestException("sessionId cannot be blank.");
        }
        String trimmed = sessionId.trim();
        if (trimmed.length() > 80) {
            throw new BadRequestException("sessionId cannot exceed 80 characters.");
        }
        return trimmed;
    }

    @Transactional
    public ConversationEntity getOrCreateOwnedConversation(String rawSessionId, Long userId) {
        String sessionId = validateSessionId(rawSessionId);
        return conversationRepository.findById(sessionId)
                .map(existing -> {
                    if (!existing.getUser().getId().equals(userId)) {
                        throw new AccessDeniedException("You do not have access to this conversation.");
                    }
                    return existing;
                })
                .orElseGet(() -> {
                    UserEntity user = userRepository.findById(userId)
                            .orElseThrow(() -> new ResourceNotFoundException("User not found."));
                    return conversationRepository.save(new ConversationEntity(sessionId, user, null));
                });
    }

    @Transactional(readOnly = true)
    public ConversationEntity getOwnedConversation(String rawSessionId, Long userId) {
        String sessionId = validateSessionId(rawSessionId);
        ConversationEntity conversation = conversationRepository.findById(sessionId)
                .orElseThrow(() -> new ResourceNotFoundException("Conversation not found."));
        if (!conversation.getUser().getId().equals(userId)) {
            throw new AccessDeniedException("You do not have access to this conversation.");
        }
        return conversation;
    }

    @Transactional(readOnly = true)
    public List<SessionSummary> listUserConversations(Long userId) {
        return conversationRepository.findByUserIdOrderByUpdatedAtDesc(userId).stream()
                .map(conv -> new SessionSummary(
                        conv.getId(),
                        (conv.getTitle() != null && !conv.getTitle().isBlank()) ? conv.getTitle() : "New conversation",
                        conv.getUpdatedAt()
                ))
                .toList();
    }

    @Transactional(readOnly = true)
    public List<MessageResponse> getMessages(String sessionId, Long userId) {
        getOwnedConversation(sessionId, userId);
        return chatMessageRepository.findByConversationIdOrderByTimestampAscIdAsc(sessionId.trim()).stream()
                .map(m -> new MessageResponse(m.getId(), m.getRole(), m.getContent(), m.getTimestamp()))
                .toList();
    }

    @Transactional
    public void renameConversation(String sessionId, Long userId, String newTitle) {
        ConversationEntity conversation = getOwnedConversation(sessionId, userId);
        conversation.setTitle(newTitle.trim());
        conversation.setUpdatedAt(LocalDateTime.now());
        conversationRepository.save(conversation);
    }

    @Transactional
    public void deleteConversation(String sessionId, Long userId) {
        ConversationEntity conversation = getOwnedConversation(sessionId, userId);
        if (!uploadedDocumentRepository
                .findByConversationIdAndUserIdOrderByUploadedAtAsc(conversation.getId(), userId)
                .isEmpty()) {
            ragService.clearDocuments(userId, conversation.getId());
        }
        uploadedDocumentRepository.deleteByConversationId(conversation.getId());
        chatMessageRepository.deleteByConversationId(conversation.getId());
        conversationRepository.delete(conversation);
    }
}
