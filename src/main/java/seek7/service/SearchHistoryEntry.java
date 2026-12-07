package seek7.service;

import java.time.Instant;
import java.util.Objects;

/** One locally persisted search, ordered from newest to oldest by the history store. */
public record SearchHistoryEntry(String query, Instant searchedAt, SearchEngineService.Mode mode) {
    public SearchHistoryEntry {
        query = Objects.requireNonNull(query, "query").trim();
        searchedAt = Objects.requireNonNull(searchedAt, "searchedAt");
        mode = Objects.requireNonNull(mode, "mode");
        if (query.isEmpty()) {
            throw new IllegalArgumentException("Search history queries cannot be empty.");
        }
    }
}
