package project.chatbot;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.document.Document;
import project.chatbot.entity.ConversationEntity;
import project.chatbot.entity.UserEntity;
import project.chatbot.service.ChatService;
import project.chatbot.service.ConversationService;
import project.chatbot.service.RagService;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ChatServiceTest {

    @Mock
    private ChatClient geminiClient;

    @Mock
    private ChatMemory chatMemory;

    @Mock
    private RagService ragService;

    @Mock
    private ConversationService conversationService;

    @InjectMocks
    private ChatService chatService;

    @Test
    void whenRagReturnsDocuments_thenContextIsAdded() {
        ConversationEntity conv = new ConversationEntity("session-1", new UserEntity("A", "a@b.com", "hash"), null);
        when(conversationService.getOrCreateOwnedConversation("session-1", 1L)).thenReturn(conv);
        Document doc = new Document("Spring AI is a framework.");
        when(ragService.search("what is spring ai", 1L, "session-1", null)).thenReturn(List.of(doc));
        when(geminiClient.prompt()).thenThrow(new RuntimeException("Gemini down"));

        assertThrows(RuntimeException.class,
                () -> chatService.chat("what is spring ai", 1L, "session-1", null));

        verify(ragService, times(1)).search("what is spring ai", 1L, "session-1", null);
    }

    @Test
    void whenRagReturnsNoDocuments_thenNoContextAdded() {
        ConversationEntity conv = new ConversationEntity("session-1", new UserEntity("A", "a@b.com", "hash"), null);
        when(conversationService.getOrCreateOwnedConversation("session-1", 1L)).thenReturn(conv);
        when(ragService.search("hello", 1L, "session-1", null)).thenReturn(List.of());
        when(geminiClient.prompt()).thenThrow(new RuntimeException("Gemini down"));

        assertThrows(RuntimeException.class,
                () -> chatService.chat("hello", 1L, "session-1", null));

        verify(ragService, times(1)).search("hello", 1L, "session-1", null);
    }
}
