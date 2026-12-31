package project.chatbot.controller;

import java.time.LocalDateTime;

public class MessageResponse {

    private final Long id;
    private final String role;
    private final String content;
    private final LocalDateTime timestamp;

    public MessageResponse(Long id, String role, String content, LocalDateTime timestamp) {
        this.id = id;
        this.role = role;
        this.content = content;
        this.timestamp = timestamp;
    }

    public Long getId() { return id; }
    public String getRole() { return role; }
    public String getContent() { return content; }
    public LocalDateTime getTimestamp() { return timestamp; }
}
