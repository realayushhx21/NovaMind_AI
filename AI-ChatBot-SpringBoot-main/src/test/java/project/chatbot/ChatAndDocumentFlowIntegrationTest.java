package project.chatbot;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.google.genai.GoogleGenAiChatModel;
import org.springframework.ai.google.genai.GoogleGenAiChatOptions;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import project.chatbot.entity.ChatMessageEntity;
import project.chatbot.repository.ChatMessageRepository;
import project.chatbot.repository.ConversationRepository;
import project.chatbot.repository.UploadedDocumentRepository;
import project.chatbot.repository.UserRepository;
import reactor.core.publisher.Flux;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
class ChatAndDocumentFlowIntegrationTest {

    @MockitoBean
    private GoogleGenAiChatModel googleGenAiChatModel;

    @MockitoBean
    private EmbeddingModel embeddingModel;

    @MockitoBean
    private VectorStore vectorStore;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private ConversationRepository conversationRepository;

    @Autowired
    private ChatMessageRepository chatMessageRepository;

    @Autowired
    private UploadedDocumentRepository uploadedDocumentRepository;

    private String token;

    @BeforeEach
    void setup() throws Exception {
        uploadedDocumentRepository.deleteAll();
        chatMessageRepository.deleteAll();
        conversationRepository.deleteAll();
        userRepository.deleteAll();

        MvcResult reg = mockMvc.perform(post("/api/auth/register")
                        .with(req -> { req.setRemoteAddr("10.2.0.1"); return req; })
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"FlowUser\",\"email\":\"flow@example.com\",\"password\":\"password123\"}"))
                .andExpect(status().isCreated())
                .andReturn();
        token = objectMapper.readTree(reg.getResponse().getContentAsString()).get("token").asText();
        when(googleGenAiChatModel.getOptions()).thenReturn(mock(GoogleGenAiChatOptions.class));
    }

    @Test
    void standardChatWithRagDoesNotSaveRetrievedChunksIntoHistory() throws Exception {
        when(vectorStore.similaritySearch(any(SearchRequest.class)))
                .thenReturn(List.of(new Document("SECRET_PDF_CHUNK_CONTENT", Map.of("fileName", "notes.pdf"))));
        when(googleGenAiChatModel.call(any(Prompt.class)))
                .thenReturn(new ChatResponse(List.of(new Generation(new AssistantMessage("Answer from context")))));

        mockMvc.perform(post("/api/chat?sessionId=session_rag_1")
                        .with(req -> { req.setRemoteAddr("10.2.0.2"); return req; })
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\":\"What is in my notes?\",\"selectedFiles\":[\"notes.pdf\"]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("Answer from context"));

        List<ChatMessageEntity> saved = chatMessageRepository.findByConversationIdOrderByTimestampAscIdAsc("session_rag_1");
        assertEquals(2, saved.size());
        assertEquals("What is in my notes?", saved.get(0).getContent());
        assertFalse(saved.get(0).getContent().contains("SECRET_PDF_CHUNK_CONTENT"));
        assertEquals("Answer from context", saved.get(1).getContent());
    }

    @Test
    void streamingChatPersistsCleanHistoryAndEmitsJsonEvents() throws Exception {
        when(googleGenAiChatModel.stream(any(Prompt.class)))
                .thenReturn(Flux.just(
                        new ChatResponse(List.of(new Generation(new AssistantMessage("Hello ")))),
                        new ChatResponse(List.of(new Generation(new AssistantMessage("world!"))))
                ));

        MvcResult asyncResult = mockMvc.perform(post("/api/chat/stream?sessionId=session_stream_1")
                        .with(req -> { req.setRemoteAddr("10.2.0.3"); return req; })
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\":\"Say hello\",\"selectedFiles\":[]}"))
                .andExpect(request().asyncStarted())
                .andReturn();

        MvcResult completed = mockMvc.perform(asyncDispatch(asyncResult))
                .andExpect(status().isOk())
                .andReturn();

        String sseBody = completed.getResponse().getContentAsString();
        assertTrue(sseBody.contains("event:token"));
        assertTrue(sseBody.contains("Hello "));
        assertTrue(sseBody.contains("world!"));
        assertTrue(sseBody.contains("event:done"));

        List<ChatMessageEntity> saved = chatMessageRepository.findByConversationIdOrderByTimestampAscIdAsc("session_stream_1");
        assertEquals(2, saved.size());
        assertEquals("Say hello", saved.get(0).getContent());
        assertEquals("Hello world!", saved.get(1).getContent());
    }

    @Test
    void uploadRejectsNonPdfFilesAndReturnsBadRequestValidationError() throws Exception {
        MockMultipartFile nonPdf = new MockMultipartFile(
                "files", "malicious.txt", "text/plain", "not a pdf".getBytes(StandardCharsets.UTF_8));

        mockMvc.perform(multipart("/api/documents/upload")
                        .file(nonPdf)
                        .param("sessionId", "session_doc_1")
                        .with(req -> { req.setRemoteAddr("10.2.0.4"); return req; })
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isBadRequest())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("not a valid PDF")));

        // Blank message validation returns structured 400 ErrorResponse
        mockMvc.perform(post("/api/chat?sessionId=session_doc_1")
                        .with(req -> { req.setRemoteAddr("10.2.0.4"); return req; })
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\":\"   \",\"selectedFiles\":[]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.error").value("Message cannot be blank"));
    }
}
