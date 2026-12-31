package project.chatbot.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.advisor.MessageChatMemoryAdvisor;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.document.Document;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;

import java.util.List;
import java.util.stream.Collectors;

@Service
public class ChatService {

    private static final Logger log = LoggerFactory.getLogger(ChatService.class);

    private final ChatClient geminiClient;
    private final ChatMemory chatMemory;
    private final RagService ragService;
    private final ConversationService conversationService;

    public ChatService(ChatClient geminiClient,
                       ChatMemory chatMemory,
                       RagService ragService,
                       ConversationService conversationService) {
        this.geminiClient = geminiClient;
        this.chatMemory = chatMemory;
        this.ragService = ragService;
        this.conversationService = conversationService;
    }

    public ChatResult chat(String message, Long userId, String sessionId, List<String> selectedFiles) {
        String validSessionId = conversationService.getOrCreateOwnedConversation(sessionId, userId).getId();
        List<Document> docs = ragService.search(message, userId, validSessionId, selectedFiles);
        String systemContext = buildRagSystemPrompt(docs);

        ChatClient.ChatClientRequestSpec request = geminiClient.prompt()
                .user(message)
                .advisors(a -> a
                        .advisors(MessageChatMemoryAdvisor.builder(chatMemory).build())
                        .param(ChatMemory.CONVERSATION_ID, validSessionId));

        if (systemContext != null) {
            request = request.system(systemContext);
            log.info("RAG context added — {} chunks found.", docs.size());
        } else {
            log.info("No RAG context found. Answering from model knowledge.");
        }

        ChatResponse response = request.call().chatResponse();
        return toChatResult(response);
    }

    public StreamChatResult streamChat(String message, Long userId, String sessionId, List<String> selectedFiles) {
        String validSessionId = conversationService.getOrCreateOwnedConversation(sessionId, userId).getId();
        List<Document> docs = ragService.search(message, userId, validSessionId, selectedFiles);
        List<String> sourceFiles = ragService.getSourceFiles(docs);
        String systemContext = buildRagSystemPrompt(docs);

        ChatClient.ChatClientRequestSpec request = geminiClient.prompt()
                .user(message)
                .advisors(a -> a
                        .advisors(MessageChatMemoryAdvisor.builder(chatMemory).build())
                        .param(ChatMemory.CONVERSATION_ID, validSessionId));

        if (systemContext != null) {
            request = request.system(systemContext);
            log.info("RAG context added for streaming — {} chunks found.", docs.size());
        } else {
            log.info("No RAG context found for streaming.");
        }

        Flux<String> tokens = request.stream().content();
        return new StreamChatResult(sourceFiles, tokens);
    }

    private String buildRagSystemPrompt(List<Document> docs) {
        if (docs == null || docs.isEmpty()) {
            return null;
        }
        String context = docs.stream()
                .map(Document::getText)
                .collect(Collectors.joining("\n\n"));
        return """
                You are NovaMind AI, a helpful assistant. Always respond in clean, well-structured markdown.
                Use ## for section headings, - for bullet points, **text** for bold, and fenced code blocks with language tags for code.
                Use the following retrieved document context to answer the user's question accurately. If the context does not contain the answer, say so clearly.

                Context:
                """ + context;
    }

    private ChatResult toChatResult(ChatResponse response) {
        String text = response.getResult().getOutput().getText();
        long promptTokens = 0;
        long completionTokens = 0;
        long totalTokens = 0;
        try {
            var usage = response.getMetadata().getUsage();
            if (usage != null) {
                promptTokens = usage.getPromptTokens() != null ? usage.getPromptTokens() : 0;
                completionTokens = usage.getCompletionTokens() != null ? usage.getCompletionTokens() : 0;
                totalTokens = usage.getTotalTokens() != null ? usage.getTotalTokens() : 0;
                log.info("Tokens used — prompt: {}, completion: {}, total: {}",
                        promptTokens, completionTokens, totalTokens);
            }
        } catch (Exception e) {
            log.warn("Could not read token usage.");
        }
        return new ChatResult(text, promptTokens, completionTokens, totalTokens);
    }

    public record StreamChatResult(List<String> sourceFiles, Flux<String> tokens) {}
}
