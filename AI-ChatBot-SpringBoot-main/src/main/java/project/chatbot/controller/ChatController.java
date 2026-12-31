package project.chatbot.controller;

import jakarta.validation.Valid;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import project.chatbot.security.UserPrincipal;
import project.chatbot.service.ChatResult;
import project.chatbot.service.ChatService;
import project.chatbot.service.ConversationService;
import reactor.core.Disposable;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api")
public class ChatController {

    private static final Logger log = LoggerFactory.getLogger(ChatController.class);

    private final ChatService chatService;
    private final ConversationService conversationService;

    public ChatController(ChatService chatService, ConversationService conversationService) {
        this.chatService = chatService;
        this.conversationService = conversationService;
    }

    @PostMapping("/chat")
    public ChatResponse chat(@Valid @RequestBody ChatRequest request,
                             @RequestParam String sessionId,
                             @AuthenticationPrincipal UserPrincipal principal) {
        LocalDateTime requestTime = LocalDateTime.now();
        ChatResult result = chatService.chat(
                request.getMessage(),
                principal.getId(),
                sessionId,
                request.getSelectedFiles()
        );
        LocalDateTime responseTime = LocalDateTime.now();

        return new ChatResponse(
                result.getText(),
                sessionId.trim(),
                requestTime,
                responseTime,
                result.getPromptTokens(),
                result.getCompletionTokens(),
                result.getTotalTokens()
        );
    }

    @PostMapping(value = "/chat/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter streamChat(@Valid @RequestBody ChatRequest request,
                                 @RequestParam String sessionId,
                                 @AuthenticationPrincipal UserPrincipal principal) {
        ChatService.StreamChatResult streamResult = chatService.streamChat(
                request.getMessage(),
                principal.getId(),
                sessionId,
                request.getSelectedFiles()
        );

        SseEmitter emitter = new SseEmitter(60_000L);

        if (!streamResult.sourceFiles().isEmpty()) {
            try {
                emitter.send(SseEmitter.event()
                        .name("sources")
                        .data(Map.of("sources", streamResult.sourceFiles())));
            } catch (Exception e) {
                emitter.completeWithError(e);
                return emitter;
            }
        }

        Disposable subscription = streamResult.tokens().subscribe(
                token -> {
                    try {
                        emitter.send(SseEmitter.event()
                                .name("token")
                                .data(Map.of("text", token)));
                    } catch (Exception e) {
                        emitter.completeWithError(e);
                    }
                },
                error -> {
                    log.error("SSE streaming error for session {}: {}", sessionId, error.getMessage());
                    try {
                        emitter.send(SseEmitter.event()
                                .name("error")
                                .data(Map.of("error", "Failed to generate AI response. Please try again.")));
                    } catch (Exception ignored) {
                        // Client likely disconnected
                    }
                    emitter.complete();
                },
                () -> {
                    try {
                        emitter.send(SseEmitter.event()
                                .name("done")
                                .data(Map.of("done", true)));
                    } catch (Exception ignored) {
                        // Client likely disconnected
                    }
                    emitter.complete();
                }
        );

        emitter.onCompletion(subscription::dispose);
        emitter.onTimeout(() -> {
            subscription.dispose();
            emitter.complete();
        });
        emitter.onError(ex -> subscription.dispose());

        return emitter;
    }

    @GetMapping("/chat/sessions")
    public List<SessionSummary> getSessions(@AuthenticationPrincipal UserPrincipal principal) {
        return conversationService.listUserConversations(principal.getId());
    }

    @GetMapping("/chat/{sessionId}/messages")
    public List<MessageResponse> getMessages(@PathVariable String sessionId,
                                             @AuthenticationPrincipal UserPrincipal principal) {
        return conversationService.getMessages(sessionId, principal.getId());
    }

    @DeleteMapping("/chat/{sessionId}")
    public ResponseEntity<Void> deleteConversation(@PathVariable String sessionId,
                                                   @AuthenticationPrincipal UserPrincipal principal) {
        conversationService.deleteConversation(sessionId, principal.getId());
        return ResponseEntity.noContent().build();
    }

    @PatchMapping("/chat/{sessionId}/rename")
    public ResponseEntity<Void> renameSession(@PathVariable String sessionId,
                                              @Valid @RequestBody RenameSessionRequest body,
                                              @AuthenticationPrincipal UserPrincipal principal) {
        conversationService.renameConversation(sessionId, principal.getId(), body.getTitle());
        return ResponseEntity.ok().build();
    }
}
