package project.chatbot;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.ai.vectorstore.filter.Filter;
import project.chatbot.service.RagService;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class RagServiceTest {

    @Mock
    private VectorStore vectorStore;

    @Test
    void whenSelectedFilesIsEmptyList_thenSkipsVectorSearch() {
        RagService ragService = new RagService(vectorStore, 0.5);

        List<Document> result = ragService.search("question", 42L, "session-1", List.of());

        assertTrue(result.isEmpty());
        verifyNoInteractions(vectorStore);
    }

    @Test
    void whenSelectedFilesProvided_thenSearchesWithThresholdAndUserSessionFilter() {
        RagService ragService = new RagService(vectorStore, 0.55);
        Document doc = new Document("chunk text", Map.of("fileName", "guide.pdf"));
        when(vectorStore.similaritySearch(any(SearchRequest.class))).thenReturn(List.of(doc));

        List<Document> result = ragService.search("spring ai", 7L, "session-abc", List.of("guide.pdf"));

        assertEquals(1, result.size());
        assertEquals(List.of("guide.pdf"), ragService.getSourceFiles(result));

        ArgumentCaptor<SearchRequest> captor = ArgumentCaptor.forClass(SearchRequest.class);
        verify(vectorStore).similaritySearch(captor.capture());
        SearchRequest captured = captor.getValue();
        assertEquals(0.55, captured.getSimilarityThreshold());
        assertEquals(4, captured.getTopK());
        assertNotNull(captured.getFilterExpression());
    }

    @Test
    void deleteAndClearDocumentsUseFilterExpressionWithoutFakeSearch() {
        RagService ragService = new RagService(vectorStore, 0.5);

        ragService.deleteDocument(7L, "session-abc", "guide.pdf");
        ragService.clearDocuments(7L, "session-abc");

        verify(vectorStore, times(2)).delete(any(Filter.Expression.class));
        verify(vectorStore, never()).similaritySearch(any(SearchRequest.class));
    }
}
