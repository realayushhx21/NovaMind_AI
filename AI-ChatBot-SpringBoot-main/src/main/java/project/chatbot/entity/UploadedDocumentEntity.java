package project.chatbot.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(
    name = "uploaded_documents",
    uniqueConstraints = {
        @UniqueConstraint(name = "uk_doc_conv_filename", columnNames = {"conversation_id", "file_name"})
    },
    indexes = {
        @Index(name = "idx_uploaded_docs_conv_user", columnList = "conversation_id, user_id")
    }
)
public class UploadedDocumentEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "conversation_id", nullable = false)
    private ConversationEntity conversation;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private UserEntity user;

    @Column(name = "file_name", nullable = false, length = 255)
    private String fileName;

    @Column(name = "uploaded_at", nullable = false)
    private LocalDateTime uploadedAt;

    public UploadedDocumentEntity(ConversationEntity conversation, UserEntity user, String fileName) {
        this.conversation = conversation;
        this.user = user;
        this.fileName = fileName;
        this.uploadedAt = LocalDateTime.now();
    }
}
