package seek7.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

class DocumentRelationshipGraphTest {
    private static SearchEngineService.IndexedDocument document(int id, String content) {
        return new SearchEngineService.IndexedDocument(id, "doc-" + id + ".txt", content);
    }

    @Test
    void usesMeaningfulContentOverlapForSimilarityAndGraphEdges() {
        DocumentRelationshipGraph graph = new DocumentRelationshipGraph(List.of(
                document(0, "nebula comet orbit astronomy galaxy telescope"),
                document(1, "nebula comet orbit astronomy starlight observatory"),
                document(2, "coffee beans roasting espresso grinder"),
                document(3, "the and this are common words only"),
                document(4, "nebula violin oboe clarinet viola cello")));

        assertEquals(5, graph.nodeCount());
        assertEquals(1, graph.edgeCount());
        assertEquals(List.of(1), graph.neighborsOf(0));
        assertEquals(List.of(0), graph.neighborsOf(1));
        assertTrue(graph.neighborsOf(2).isEmpty());
        assertTrue(graph.neighborsOf(3).isEmpty());
        assertTrue(graph.neighborsOf(4).isEmpty());

        SearchEngineService.RelatedDocument related = graph.relatedDocuments(0, 5).getFirst();
        assertEquals(1, related.document().documentId());
        assertTrue(related.similarity() >= DocumentRelationshipGraph.MIN_SIMILARITY);
        assertTrue(related.sharedKeywords().containsAll(List.of("nebula", "comet", "orbit", "astronomy")));
        assertFalse(related.sharedKeywords().contains("the"));
    }

    @Test
    void breadthFirstTraversalKeepsLevelOrderAndVisitsEachNodeOnce() {
        DocumentRelationshipGraph graph = new DocumentRelationshipGraph(List.of(
                document(0, "nebula comet orbit astronomy"),
                document(1, "nebula comet quasar pulsar"),
                document(2, "nebula comet quasar pulsar"),
                document(3, "coffee beans roasting espresso")));

        List<SearchEngineService.TraversalDocument> traversal = graph.breadthFirstTraversal(0);

        assertEquals(List.of(0, 1, 2), traversal.stream()
                .map(item -> item.document().documentId()).toList());
        assertEquals(List.of(0, 1, 1), traversal.stream()
                .map(SearchEngineService.TraversalDocument::distance).toList());
        assertTrue(traversal.getFirst().startingDocument());
        assertTrue(traversal.subList(1, traversal.size()).stream().noneMatch(
                SearchEngineService.TraversalDocument::startingDocument));
        assertTrue(graph.breadthFirstTraversal(99).isEmpty());
    }

    @Test
    void emptyAndLargeSparseCollectionsKeepAllNodesWithoutInventingEdges() {
        DocumentRelationshipGraph empty = new DocumentRelationshipGraph(List.of());
        assertEquals(0, empty.nodeCount());
        assertEquals(0, empty.edgeCount());
        assertTrue(empty.breadthFirstTraversal(0).isEmpty());

        List<SearchEngineService.IndexedDocument> documents = new ArrayList<>();
        for (int id = 0; id < 1_000; id++) {
            documents.add(document(id, uniqueTerm(id)));
        }
        DocumentRelationshipGraph large = new DocumentRelationshipGraph(documents);

        assertEquals(1_000, large.nodeCount());
        assertEquals(0, large.edgeCount());
        assertTrue(large.relatedDocuments(0, 5).isEmpty());
        assertEquals(List.of(0), large.breadthFirstTraversal(0).stream()
                .map(item -> item.document().documentId()).toList());
    }

    @Test
    void rejectsDuplicateDocumentIdsInsteadOfCreatingSelfEdges() {
        assertThrows(IllegalArgumentException.class, () -> new DocumentRelationshipGraph(List.of(
                document(4, "nebula comet orbit"),
                document(4, "nebula comet galaxy"))));
    }

    private static String uniqueTerm(int value) {
        StringBuilder letters = new StringBuilder();
        do {
            letters.append((char) ('a' + value % 26));
            value /= 26;
        } while (value > 0);
        return "quasar" + letters.reverse();
    }
}
