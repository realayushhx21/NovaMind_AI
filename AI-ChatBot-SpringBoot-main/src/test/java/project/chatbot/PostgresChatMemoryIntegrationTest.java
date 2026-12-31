package project.chatbot;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.google.genai.GoogleGenAiChatModel;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import project.chatbot.entity.ChatMessageEntity;
import project.chatbot.entity.ConversationEntity;
import project.chatbot.entity.UserEntity;
import project.chatbot.repository.ChatMessageRepository;
import project.chatbot.repository.ConversationRepository;
import project.chatbot.repository.UserRepository;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

@SpringBootTest
class PostgresChatMemoryIntegrationTest {

    @MockitoBean
    private GoogleGenAiChatModel googleGenAiChatModel;

    @MockitoBean
    private EmbeddingModel embeddingModel;

    @MockitoBean
    private VectorStore vectorStore;

    @Autowired
    private ChatMemory chatMemory;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private ConversationRepository conversationRepository;

    @Autowired
    private ChatMessageRepository chatMessageRepository;

    @BeforeEach
    void setup() {
        chatMessageRepository.deleteAll();
        conversationRepository.deleteAll();
        userRepository.deleteAll();
    }

    @Test
    void doesNotDuplicateMessagesAcrossWindowAndPreservesFullHistory() {
        UserEntity user = userRepository.save(new UserEntity("Tester", "tester@example.com", "hashed"));
        conversationRepository.save(new ConversationEntity("conv-1", user, null));

        // 3 turns = 6 messages; test chatbot.memory.max-messages=4
        chatMemory.add("conv-1", List.of(new UserMessage("hello")));
        chatMemory.add("conv-1", List.of(new AssistantMessage("hi there")));
        chatMemory.add("conv-1", List.of(new UserMessage("hello"))); // identical user text
        chatMemory.add("conv-1", List.of(new AssistantMessage("hi again")));
        chatMemory.add("conv-1", List.of(new UserMessage("third question")));
        chatMemory.add("conv-1", List.of(new AssistantMessage("third answer")));

        List<ChatMessageEntity> persisted = chatMessageRepository.findByConversationIdOrderByTimestampAscIdAsc("conv-1");
        assertEquals(6, persisted.size(), "Each turn should be stored exactly once without window duplication");
        assertEquals("hello", persisted.get(0).getContent());
        assertEquals("hello", persisted.get(2).getContent());
        assertEquals("third answer", persisted.get(5).getContent());

        List<Message> memoryMessages = chatMemory.get("conv-1");
        assertEquals(6, memoryMessages.size());

        ConversationEntity updatedConv = conversationRepository.findById("conv-1").orElseThrow();
        assertEquals("hello", updatedConv.getTitle());
    }
}
