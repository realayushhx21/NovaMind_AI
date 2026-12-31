package project.chatbot.controller;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import project.chatbot.entity.ConversationEntity;
import project.chatbot.entity.UploadedDocumentEntity;
import project.chatbot.exception.BadRequestException;
import project.chatbot.exception.ResourceNotFoundException;
import project.chatbot.repository.ConversationRepository;
import project.chatbot.repository.UploadedDocumentRepository;
import project.chatbot.security.UserPrincipal;
import project.chatbot.service.ConversationService;
import project.chatbot.service.RagService;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

@RestController
@RequestMapping("/api/documents")
public class DocumentController {

    private static final Logger log = LoggerFactory.getLogger(DocumentController.class);

    private final RagService ragService;
    private final ConversationService conversationService;
    private final ConversationRepository conversationRepository;
    private final UploadedDocumentRepository uploadedDocumentRepository;

    public DocumentController(RagService ragService,
                              ConversationService conversationService,
                              ConversationRepository conversationRepository,
                              UploadedDocumentRepository uploadedDocumentRepository) {
        this.ragService = ragService;
        this.conversationService = conversationService;
        this.conversationRepository = conversationRepository;
        this.uploadedDocumentRepository = uploadedDocumentRepository;
    }

    @GetMapping
    @Transactional(readOnly = true)
    public List<String> listDocuments(@RequestParam String sessionId,
                                      @AuthenticationPrincipal UserPrincipal principal) {
        String validSessionId = conversationService.validateSessionId(sessionId);
        ConversationEntity existing = conversationRepository.findById(validSessionId).orElse(null);
        if (existing == null) {
            return List.of();
        }
        if (!existing.getUser().getId().equals(principal.getId())) {
            throw new AccessDeniedException("You do not have access to this conversation.");
        }
        return uploadedDocumentRepository
                .findByConversationIdAndUserIdOrderByUploadedAtAsc(validSessionId, principal.getId())
                .stream()
                .map(UploadedDocumentEntity::getFileName)
                .toList();
    }

    @PostMapping("/upload")
    @Transactional
    public ResponseEntity<String> upload(@RequestParam("files") List<MultipartFile> files,
                                         @RequestParam("sessionId") String sessionId,
                                         @AuthenticationPrincipal UserPrincipal principal) {
        if (files == null || files.isEmpty()) {
            throw new BadRequestException("Please select at least one PDF file to upload.");
        }

        ConversationEntity conversation = conversationService.getOrCreateOwnedConversation(sessionId, principal.getId());

        List<String> success = new ArrayList<>();
        List<String> failed = new ArrayList<>();

        for (MultipartFile file : files) {
            String originalName = sanitizeFilename(file.getOriginalFilename());
            if (file.isEmpty() || originalName == null) {
                failed.add((originalName != null ? originalName : "unnamed") + " (empty)");
                continue;
            }
            if (!isPdfFile(originalName, file)) {
                failed.add(originalName + " (not a valid PDF)");
                continue;
            }
            try {
                byte[] bytes = file.getBytes();
                ByteArrayResource resource = new ByteArrayResource(bytes) {
                    @Override
                    public String getFilename() {
                        return originalName;
                    }
                };
                ragService.ingest(resource, principal.getId(), conversation.getId());
                if (!uploadedDocumentRepository.existsByConversationIdAndFileName(conversation.getId(), originalName)) {
                    uploadedDocumentRepository.save(
                            new UploadedDocumentEntity(conversation, conversation.getUser(), originalName)
                    );
                }
                success.add(originalName);
            } catch (Exception e) {
                log.error("Failed to process file {}: {}", originalName, e.getMessage());
                failed.add(originalName);
            }
        }

        StringBuilder result = new StringBuilder();
        if (!success.isEmpty()) {
            result.append("Uploaded: ").append(String.join(", ", success));
        }
        if (!failed.isEmpty()) {
            if (!result.isEmpty()) {
                result.append("\n");
            }
            result.append("Failed: ").append(String.join(", ", failed));
        }

        return success.isEmpty()
                ? ResponseEntity.badRequest().body(result.toString())
                : ResponseEntity.ok(result.toString());
    }

    @DeleteMapping("/{sessionId}/{fileName}")
    @Transactional
    public ResponseEntity<String> deleteDocument(@PathVariable String sessionId,
                                                 @PathVariable String fileName,
                                                 @AuthenticationPrincipal UserPrincipal principal) {
        ConversationEntity conversation = conversationService.getOwnedConversation(sessionId, principal.getId());
        UploadedDocumentEntity doc = uploadedDocumentRepository
                .findByConversationIdAndUserIdAndFileName(conversation.getId(), principal.getId(), fileName)
                .orElseThrow(() -> new ResourceNotFoundException("Document not found: " + fileName));

        ragService.deleteDocument(principal.getId(), conversation.getId(), doc.getFileName());
        uploadedDocumentRepository.delete(doc);
        return ResponseEntity.ok("Deleted: " + doc.getFileName());
    }

    private String sanitizeFilename(String rawName) {
        if (rawName == null || rawName.isBlank()) {
            return null;
        }
        // Strip any directory traversal components
        String base = rawName.replace("\\", "/");
        int lastSlash = base.lastIndexOf('/');
        String clean = (lastSlash >= 0 ? base.substring(lastSlash + 1) : base).trim();
        return clean.isEmpty() ? null : clean;
    }

    private boolean isPdfFile(String fileName, MultipartFile file) {
        if (!fileName.toLowerCase().endsWith(".pdf")) {
            return false;
        }
        try {
            byte[] bytes = file.getBytes();
            if (bytes.length < 5) {
                return false;
            }
            String header = new String(bytes, 0, 5, StandardCharsets.US_ASCII);
            return "%PDF-".equals(header);
        } catch (Exception e) {
            return false;
        }
    }
}
