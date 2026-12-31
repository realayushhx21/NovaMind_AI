package project.chatbot.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.document.Document;
import org.springframework.ai.reader.pdf.PagePdfDocumentReader;
import org.springframework.ai.transformer.splitter.TokenTextSplitter;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.ai.vectorstore.filter.Filter;
import org.springframework.ai.vectorstore.filter.FilterExpressionBuilder;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Service
public class RagService {

    private static final Logger log = LoggerFactory.getLogger(RagService.class);

    private final VectorStore vectorStore;
    private final double similarityThreshold;

    public RagService(
            VectorStore vectorStore,
            @Value("${chatbot.rag.similarity-threshold:0.5}") double similarityThreshold) {
        this.vectorStore = vectorStore;
        this.similarityThreshold = similarityThreshold;
    }

    public void ingest(Resource pdfResource, Long userId, String sessionId) {
        String fileName = pdfResource.getFilename();
        log.info("Starting PDF ingestion: {} for user: {}, session: {}", fileName, userId, sessionId);

        PagePdfDocumentReader reader = new PagePdfDocumentReader(pdfResource);
        List<Document> documents = reader.read();

        TokenTextSplitter splitter = TokenTextSplitter.builder()
                .withChunkSize(512)
                .withMinChunkSizeChars(50)
                .withMinChunkLengthToEmbed(50)
                .withMaxNumChunks(10000)
                .withKeepSeparator(true)
                .build();
        List<Document> chunks = splitter.apply(documents);

        String userIdStr = String.valueOf(userId);
        List<Document> taggedChunks = chunks.stream()
                .map(doc -> {
                    Map<String, Object> metadata = new HashMap<>(doc.getMetadata());
                    metadata.put("userId", userIdStr);
                    metadata.put("sessionId", sessionId);
                    metadata.put("fileName", fileName);
                    return new Document(doc.getId(), doc.getText(), metadata);
                })
                .toList();

        if (taggedChunks.isEmpty()) {
            throw new IllegalArgumentException("No readable text content found in PDF: " + fileName);
        }

        log.info("Split into {} chunks. Storing in Chroma...", taggedChunks.size());
        vectorStore.add(taggedChunks);
        log.info("Ingestion complete for {}.", fileName);
    }

    public List<String> getSourceFiles(List<Document> docs) {
        if (docs == null || docs.isEmpty()) {
            return List.of();
        }
        return docs.stream()
                .map(doc -> (String) doc.getMetadata().get("fileName"))
                .filter(name -> name != null && !name.isBlank())
                .distinct()
                .toList();
    }

    public List<Document> search(String query, Long userId, String sessionId, List<String> selectedFiles) {
        // Explicit empty list means the user deselected all uploaded files -> skip RAG
        if (selectedFiles != null && selectedFiles.isEmpty()) {
            return List.of();
        }

        Filter.Expression filter = buildSearchFilter(String.valueOf(userId), sessionId, selectedFiles);
        SearchRequest request = SearchRequest.builder()
                .query(query)
                .topK(4)
                .similarityThreshold(similarityThreshold)
                .filterExpression(filter)
                .build();

        return vectorStore.similaritySearch(request);
    }

    public void deleteDocument(Long userId, String sessionId, String fileName) {
        log.info("Deleting document: {} for user: {}, session: {}", fileName, userId, sessionId);
        FilterExpressionBuilder b = new FilterExpressionBuilder();
        Filter.Expression filter = b.and(
                b.and(b.eq("userId", String.valueOf(userId)), b.eq("sessionId", sessionId)),
                b.eq("fileName", fileName)
        ).build();
        vectorStore.delete(filter);
    }

    public void clearDocuments(Long userId, String sessionId) {
        log.info("Clearing all documents for user: {}, session: {}", userId, sessionId);
        FilterExpressionBuilder b = new FilterExpressionBuilder();
        Filter.Expression filter = b.and(
                b.eq("userId", String.valueOf(userId)),
                b.eq("sessionId", sessionId)
        ).build();
        vectorStore.delete(filter);
    }

    private Filter.Expression buildSearchFilter(String userId, String sessionId, List<String> selectedFiles) {
        FilterExpressionBuilder b = new FilterExpressionBuilder();
        FilterExpressionBuilder.Op baseOp = b.and(
                b.eq("userId", userId),
                b.eq("sessionId", sessionId)
        );
        if (selectedFiles != null && !selectedFiles.isEmpty()) {
            List<Object> fileValues = selectedFiles.stream()
                    .filter(f -> f != null && !f.isBlank())
                    .<Object>map(f -> f)
                    .toList();
            if (!fileValues.isEmpty()) {
                return b.and(baseOp, b.in("fileName", fileValues)).build();
            }
        }
        return baseOp.build();
    }
}
