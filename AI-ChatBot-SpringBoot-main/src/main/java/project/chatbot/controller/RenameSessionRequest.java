package project.chatbot.controller;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public class RenameSessionRequest {

    @NotBlank(message = "Title cannot be blank")
    @Size(max = 120, message = "Title cannot exceed 120 characters")
    private String title;

    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
}
