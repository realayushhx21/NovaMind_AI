package project.chatbot;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.google.genai.GoogleGenAiChatModel;
import org.springframework.ai.google.genai.GoogleGenAiChatOptions;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import project.chatbot.repository.ChatMessageRepository;
import project.chatbot.repository.ConversationRepository;
import project.chatbot.repository.UploadedDocumentRepository;
import project.chatbot.repository.UserRepository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
class AuthAndOwnershipIntegrationTest {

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

    @BeforeEach
    void setup() {
        uploadedDocumentRepository.deleteAll();
        chatMessageRepository.deleteAll();
        conversationRepository.deleteAll();
        userRepository.deleteAll();

        when(googleGenAiChatModel.getOptions()).thenReturn(mock(GoogleGenAiChatOptions.class));
        when(googleGenAiChatModel.call(any(Prompt.class)))
                .thenReturn(new ChatResponse(List.of(new Generation(new AssistantMessage("Hello from Gemini")))));
    }

    private String registerAndGetToken(String name, String email, String password, String ip) throws Exception {
        String body = objectMapper.writeValueAsString(java.util.Map.of(
                "name", name,
                "email", email,
                "password", password
        ));
        MvcResult result = mockMvc.perform(post("/api/auth/register")
                        .with(req -> { req.setRemoteAddr(ip); return req; })
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.token").isNotEmpty())
                .andReturn();
        JsonNode json = objectMapper.readTree(result.getResponse().getContentAsString());
        return json.get("token").asText();
    }

    @Test
    void registerLoginAndRejectUnauthenticatedRequests() throws Exception {
        String ip = "10.1.0.1";
        String token = registerAndGetToken("Alice", "alice@example.com", "secret123", ip);

        // Password must be BCrypt hashed, never plaintext
        var savedUser = userRepository.findByEmailIgnoreCase("alice@example.com").orElseThrow();
        assertNotEquals("secret123", savedUser.getPasswordHash());
        assertTrue(savedUser.getPasswordHash().startsWith("$2"));

        // Duplicate registration returns 409
        mockMvc.perform(post("/api/auth/register")
                        .with(req -> { req.setRemoteAddr(ip); return req; })
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Alice\",\"email\":\"alice@example.com\",\"password\":\"secret123\"}"))
                .andExpect(status().isConflict());

        // Login succeeds
        mockMvc.perform(post("/api/auth/login")
                        .with(req -> { req.setRemoteAddr(ip); return req; })
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"alice@example.com\",\"password\":\"secret123\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").isNotEmpty());

        // Wrong password returns 401
        mockMvc.perform(post("/api/auth/login")
                        .with(req -> { req.setRemoteAddr(ip); return req; })
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"alice@example.com\",\"password\":\"wrongpass\"}"))
                .andExpect(status().isUnauthorized());

        // Protected endpoints reject missing or invalid token
        mockMvc.perform(get("/api/chat/sessions")
                        .with(req -> { req.setRemoteAddr(ip); return req; }))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/api/chat/sessions")
                        .with(req -> { req.setRemoteAddr(ip); return req; })
                        .header("Authorization", "Bearer invalid.jwt.token"))
                .andExpect(status().isUnauthorized());

        // Valid token accesses /api/auth/me and /api/chat/sessions
        mockMvc.perform(get("/api/auth/me")
                        .with(req -> { req.setRemoteAddr(ip); return req; })
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value("alice@example.com"));
    }

    @Test
    void enforcesOwnershipAcrossConversationsAndDocuments() throws Exception {
        String aliceToken = registerAndGetToken("Alice", "alice2@example.com", "secret123", "10.1.0.2");
        String bobToken = registerAndGetToken("Bob", "bob@example.com", "secret123", "10.1.0.3");
        String sessionA = "session_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);

        // Alice starts a conversation
        mockMvc.perform(post("/api/chat?sessionId=" + sessionA)
                        .with(req -> { req.setRemoteAddr("10.1.0.4"); return req; })
                        .header("Authorization", "Bearer " + aliceToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\":\"Hi NovaMind\",\"selectedFiles\":[]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("Hello from Gemini"));

        // Bob's session list does NOT contain Alice's conversation
        mockMvc.perform(get("/api/chat/sessions")
                        .with(req -> { req.setRemoteAddr("10.1.0.5"); return req; })
                        .header("Authorization", "Bearer " + bobToken))
                .andExpect(status().isOk())
                .andExpect(content().json("[]"));

        // Bob cannot read, chat in, rename, or delete Alice's conversation
        mockMvc.perform(get("/api/chat/" + sessionA + "/messages")
                        .with(req -> { req.setRemoteAddr("10.1.0.5"); return req; })
                        .header("Authorization", "Bearer " + bobToken))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/chat?sessionId=" + sessionA)
                        .with(req -> { req.setRemoteAddr("10.1.0.5"); return req; })
                        .header("Authorization", "Bearer " + bobToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\":\"Hijack attempt\",\"selectedFiles\":[]}"))
                .andExpect(status().isForbidden());

        mockMvc.perform(patch("/api/chat/" + sessionA + "/rename")
                        .with(req -> { req.setRemoteAddr("10.1.0.5"); return req; })
                        .header("Authorization", "Bearer " + bobToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Hacked\"}"))
                .andExpect(status().isForbidden());

        mockMvc.perform(delete("/api/chat/" + sessionA)
                        .with(req -> { req.setRemoteAddr("10.1.0.5"); return req; })
                        .header("Authorization", "Bearer " + bobToken))
                .andExpect(status().isForbidden());

        // Bob cannot list, upload into, or delete documents in Alice's session
        mockMvc.perform(get("/api/documents?sessionId=" + sessionA)
                        .with(req -> { req.setRemoteAddr("10.1.0.6"); return req; })
                        .header("Authorization", "Bearer " + bobToken))
                .andExpect(status().isForbidden());

        MockMultipartFile fakePdf = new MockMultipartFile(
                "files", "secret.pdf", "application/pdf", "%PDF-1.4\n...".getBytes(StandardCharsets.UTF_8));
        mockMvc.perform(multipart("/api/documents/upload")
                        .file(fakePdf)
                        .param("sessionId", sessionA)
                        .with(req -> { req.setRemoteAddr("10.1.0.6"); return req; })
                        .header("Authorization", "Bearer " + bobToken))
                .andExpect(status().isForbidden());

        mockMvc.perform(delete("/api/documents/" + sessionA + "/secret.pdf")
                        .with(req -> { req.setRemoteAddr("10.1.0.6"); return req; })
                        .header("Authorization", "Bearer " + bobToken))
                .andExpect(status().isForbidden());

        // Alice CAN rename and delete her own conversation
        mockMvc.perform(patch("/api/chat/" + sessionA + "/rename")
                        .with(req -> { req.setRemoteAddr("10.1.0.7"); return req; })
                        .header("Authorization", "Bearer " + aliceToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Alice Renamed Chat\"}"))
                .andExpect(status().isOk());

        mockMvc.perform(delete("/api/chat/" + sessionA)
                        .with(req -> { req.setRemoteAddr("10.1.0.7"); return req; })
                        .header("Authorization", "Bearer " + aliceToken))
                .andExpect(status().isNoContent());
    }
}
