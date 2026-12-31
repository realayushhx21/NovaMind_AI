package project.chatbot;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.memory.MessageWindowChatMemory;
import org.springframework.ai.google.genai.GoogleGenAiChatModel;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import project.chatbot.repository.PostgresChatMemoryRepository;

@Configuration
public class AppConfig {

    @Value("${chatbot.memory.max-messages:10}")
    private int maxMessages;

    @Bean
    public ChatMemory chatMemory(PostgresChatMemoryRepository postgresRepo) {
        return MessageWindowChatMemory.builder()
                .chatMemoryRepository(postgresRepo)
                .maxMessages(maxMessages)
                .build();
    }

    @Bean
    public ChatClient geminiClient(GoogleGenAiChatModel model) {
        return ChatClient.builder(model)
                .defaultSystem("""
                        You are NovaMind AI, a helpful assistant. Always respond in clean, well-structured markdown.
                        Use ## for section headings, - for bullet points, **text** for bold, and fenced code blocks with language tags for code.
                        """)
                .build();
    }
}
