package seek7.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.ServiceLoader;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SearchEngineServiceIntegrationTest {
    @TempDir
    Path documents;

    private SearchEngineService service;

    @BeforeEach
    void loadFixtureDocuments() throws IOException {
        Files.writeString(documents.resolve("01-both.txt"),
                "rocket orbit rocketry rocketship rockman rockstar rockfall rockhouse rockbase rockpath rockpool rockgarden\nsecond paragraph");
        Files.writeString(documents.resolve("02-rocket.txt"), "rocket engine launch");
        Files.writeString(documents.resolve("03-orbit.txt"), "orbit satellite station");
        Files.writeString(documents.resolve("04-other.txt"), "cooking garlic olive");

        service = ServiceLoader.load(SearchEngineService.class)
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("Search engine provider was not registered."));
        service.load(documents);
    }

    @Test
    void anyAndAllModesUseTheExistingEngineSemantics() {
        SearchEngineService.SearchResponse any = service.search(
                "rocket orbit", SearchEngineService.Mode.ANY_TERM, 5);
        SearchEngineService.SearchResponse all = service.search(
                "rocket orbit", SearchEngineService.Mode.ALL_TERMS, 5);

        assertEquals(3, any.totalMatches());
        assertEquals(1, all.totalMatches());
        assertEquals("01-both.txt", all.hits().getFirst().fileName());
    }

    @Test
    void autocompleteUsesIndexedTrieTermsAndNeverExceedsEight() {
        SearchEngineService.AutocompleteResult result = service.autocomplete("rock", 20);
        Set<String> indexedFixtureTerms = Set.of(
                "rocket", "rocketry", "rocketship", "rockman", "rockstar", "rockfall",
                "rockhouse", "rockbase", "rockpath", "rockpool", "rockgarden");

        assertEquals(8, result.suggestions().size());
        assertTrue(result.suggestions().stream().allMatch(indexedFixtureTerms::contains));
        assertTrue(result.suggestions().stream().allMatch(term -> term.startsWith("rock")));
        assertTrue(service.autocomplete("missing", 8).suggestions().isEmpty());
        assertTrue(service.autocomplete("rock ", 8).suggestions().isEmpty());
    }

    @Test
    void typoHintsComeFromTheExistingSearchEngine() {
        SearchEngineService.SearchResponse response = service.search(
                "roket", SearchEngineService.Mode.ANY_TERM, 5);

        assertTrue(response.spellingHints().stream()
                .anyMatch(hint -> hint.typedTerm().equals("roket") && hint.suggestion().equals("rocket")));
        assertTrue(response.hits().isEmpty());
    }

    @Test
    void returnsEveryRankedHitWithEngineMetadataAndSnippet() {
        SearchEngineService.SearchResponse response = service.search(
                "rocket orbit", SearchEngineService.Mode.ANY_TERM, Integer.MAX_VALUE);

        assertEquals(3, response.totalMatches());
        assertEquals(3, response.hits().size());
        assertEquals("02-rocket.txt", response.hits().getFirst().fileName());
        assertTrue(response.hits().getFirst().score() > 0.0);
        SearchEngineService.SearchHit combined = response.hits().stream()
                .filter(hit -> hit.documentId() == 0)
                .findFirst()
                .orElseThrow();
        assertTrue(combined.snippet().contains("rocket orbit"));
        assertTrue(response.hits().get(0).score() >= response.hits().get(1).score());
        assertTrue(response.hits().get(1).score() >= response.hits().get(2).score());
    }

    @Test
    void retrievesOriginalIndexedDocumentTextAndRejectsInvalidIds() {
        Optional<SearchEngineService.IndexedDocument> document = service.documentById(0);

        assertTrue(document.isPresent());
        assertEquals("01-both.txt", document.get().fileName());
        assertEquals("rocket orbit rocketry rocketship rockman rockstar rockfall rockhouse rockbase rockpath rockpool rockgarden\nsecond paragraph",
                document.get().content());
        assertTrue(service.documentById(-1).isEmpty());
        assertTrue(service.documentById(4).isEmpty());
    }

    @Test
    void relatedRecommendationsCanBeOpenedThroughTheExistingDocumentService() throws IOException {
        Files.writeString(documents.resolve("05-related.txt"), "rocket orbit satellite signals mission control");
        service.load(documents);

        List<SearchEngineService.RelatedDocument> related = service.relatedDocuments(0, 5);

        assertTrue(related.stream().anyMatch(item -> item.document().fileName().equals("05-related.txt")));
        SearchEngineService.RelatedDocument recommendation = related.stream()
                .filter(item -> item.document().fileName().equals("05-related.txt"))
                .findFirst()
                .orElseThrow();
        assertEquals(recommendation.document(), service.documentById(recommendation.document().documentId()).orElseThrow());
    }

    @Test
    void rebuildingTheServiceSynchronizesTheRelationshipGraphWithTheCurrentCollection() throws IOException {
        Path relatedFile = documents.resolve("05-related.txt");
        Files.writeString(relatedFile, "rocket orbit satellite signals mission control");
        service.load(documents);

        assertTrue(service.relatedDocuments(0, 5).stream()
                .anyMatch(item -> item.document().fileName().equals("05-related.txt")));

        Files.delete(relatedFile);
        service.load(documents);

        assertEquals(4, service.documentCount());
        assertTrue(service.relatedDocuments(0, 5).isEmpty());
    }

    @Test
    void respectsExplicitResultLimitWhileKeepingMatchCount() {
        SearchEngineService.SearchResponse response = service.search(
                "rocket orbit", SearchEngineService.Mode.ANY_TERM, 1);
        SearchEngineService.SearchResponse none = service.search(
                "rocket orbit", SearchEngineService.Mode.ANY_TERM, 0);

        assertEquals(3, response.totalMatches());
        assertEquals(1, response.hits().size());
        assertEquals(3, none.totalMatches());
        assertTrue(none.hits().isEmpty());
    }

    @Test
    void queryNormalizationRejectsBlankTextAndSupportsAllPrefix() {
        SearchRequest blank = SearchRequest.parse(" \t  ", SearchEngineService.Mode.ANY_TERM);
        SearchRequest normalized = SearchRequest.parse("  rocket\t  orbit  ", SearchEngineService.Mode.ANY_TERM);
        SearchRequest all = SearchRequest.parse(" ALL: garlic\n olive ", SearchEngineService.Mode.ANY_TERM);

        assertFalse(blank.isValid());
        assertEquals("rocket orbit", normalized.query());
        assertEquals(SearchEngineService.Mode.ANY_TERM, normalized.mode());
        assertTrue(all.isValid());
        assertEquals("garlic olive", all.query());
        assertEquals(SearchEngineService.Mode.ALL_TERMS, all.mode());
    }

    @Test
    void missingAndEmptyDocumentDirectoriesProduceAnEmptySearchIndex() throws IOException {
        Path emptyFolder = Files.createDirectory(documents.resolve("empty-index"));
        service.load(emptyFolder);

        assertEquals(0, service.documentCount());
        assertEquals(0, service.uniqueTermCount());
        assertTrue(service.indexedDocuments().isEmpty());
        assertTrue(service.search("rocket", SearchEngineService.Mode.ANY_TERM, 10).hits().isEmpty());
        assertTrue(service.breadthFirstTraversal(0).isEmpty());

        service.load(documents.resolve("missing-index"));
        assertEquals(0, service.documentCount());
        assertTrue(service.indexedDocuments().isEmpty());
    }

    @Test
    void indexesAndSearchesLargeDocumentCollectionWithLimitedResponse() throws IOException {
        for (int id = 0; id < 250; id++) {
            Files.writeString(documents.resolve(String.format("large-%03d.txt", id)),
                    "collection quasar" + id);
        }
        service.load(documents);

        SearchEngineService.SearchResponse response = service.search(
                "collection", SearchEngineService.Mode.ANY_TERM, 5);

        assertEquals(254, service.documentCount());
        assertEquals(250, response.totalMatches());
        assertEquals(5, response.hits().size());
        assertEquals(254, service.indexedDocuments().size());
    }
}
