package project.chatbot.controller;

public class UserInfoResponse {

    private final Long userId;
    private final String name;
    private final String email;

    public UserInfoResponse(Long userId, String name, String email) {
        this.userId = userId;
        this.name = name;
        this.email = email;
    }

    public Long getUserId() { return userId; }
    public String getName() { return name; }
    public String getEmail() { return email; }
}
