package seek7.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SearchHistoryStoreTest {
    @TempDir
    Path directory;

    @Test
    void savesAndLoadsSearchTimeAndModeWithoutDuplicateConsecutiveEntries() throws IOException {
        Path file = directory.resolve("history.tsv");
        SearchHistoryStore store = new SearchHistoryStore(file);

        store.record("ROCKET ORBIT", SearchEngineService.Mode.ANY_TERM);
        store.record("rocket orbit", SearchEngineService.Mode.ANY_TERM);
        store.record("rocket orbit", SearchEngineService.Mode.ALL_TERMS);

        List<SearchHistoryEntry> loaded = new SearchHistoryStore(file).load();
        assertEquals(2, loaded.size());
        assertEquals(SearchEngineService.Mode.ALL_TERMS, loaded.getFirst().mode());
        assertEquals("rocket orbit", loaded.getFirst().query());
        assertEquals(SearchEngineService.Mode.ANY_TERM, loaded.get(1).mode());
        assertTrue(loaded.getFirst().searchedAt().isAfter(Instant.EPOCH));
    }

    @Test
    void clearRemovesEntriesFromMemoryAndDisk() throws IOException {
        Path file = directory.resolve("history.tsv");
        SearchHistoryStore store = new SearchHistoryStore(file);
        store.record("garlic olive", SearchEngineService.Mode.ANY_TERM);

        store.clear();

        assertTrue(store.entries().isEmpty());
        assertTrue(new SearchHistoryStore(file).load().isEmpty());
    }

    @Test
    void missingAndCorruptedHistoryFilesLoadAsEmptyAndSkipInvalidRows() throws IOException {
        Path file = directory.resolve("history.tsv");
        SearchHistoryStore store = new SearchHistoryStore(file);

        assertTrue(store.load().isEmpty());
        Files.writeString(file, "");
        assertTrue(store.load().isEmpty());
        Files.writeString(file, "not a SEEK7 history file\ninvalid\n");
        assertTrue(store.load().isEmpty());
        Files.writeString(file, "SEEK7_HISTORY_V1\n");
        assertTrue(store.load().isEmpty());

        Files.writeString(file, "SEEK7_HISTORY_V1\nnot-a-row\n"
                + "2026-01-01T10:00:00Z\tNOT_A_MODE\tdGVzdA==\n"
                + "2026-01-01T10:00:00Z\tANY_TERM\tdGVzdA==\n");
        List<SearchHistoryEntry> valid = store.load();
        assertEquals(1, valid.size());
        assertEquals("test", valid.getFirst().query());
    }
}
