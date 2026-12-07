package seek7.service;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Objects;

/**
 * Persistent, bounded search history. The deque keeps newest entries at the front;
 * the line-based file format safely encodes arbitrary query text as Base64.
 */
public final class SearchHistoryStore {
    private static final String FILE_HEADER = "SEEK7_HISTORY_V1";
    private static final int DEFAULT_CAPACITY = 100;
    private static final int MAX_ROWS_TO_SCAN = 10_000;

    private final Path file;
    private final int capacity;
    private final ArrayDeque<SearchHistoryEntry> entries = new ArrayDeque<>();

    public SearchHistoryStore(Path file) {
        this(file, DEFAULT_CAPACITY);
    }

    public SearchHistoryStore(Path file, int capacity) {
        this.file = Objects.requireNonNull(file, "file").toAbsolutePath();
        if (capacity < 1) {
            throw new IllegalArgumentException("History capacity must be positive.");
        }
        this.capacity = capacity;
    }

    /** Loads valid rows, skipping malformed rows and treating missing files as empty. */
    public synchronized List<SearchHistoryEntry> load() throws IOException {
        if (!Files.exists(file)) {
            entries.clear();
            return List.of();
        }

        ArrayDeque<SearchHistoryEntry> loaded = new ArrayDeque<>();
        var decoder = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPLACE)
                .onUnmappableCharacter(CodingErrorAction.REPLACE);
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(Files.newInputStream(file), decoder))) {
            if (!FILE_HEADER.equals(reader.readLine())) {
                entries.clear();
                return List.of();
            }

            SearchHistoryEntry previous = null;
            for (int rows = 0; rows < MAX_ROWS_TO_SCAN && loaded.size() < capacity; rows++) {
                String line = reader.readLine();
                if (line == null) {
                    break;
                }
                SearchHistoryEntry entry = parseLine(line);
                if (entry == null || sameSearch(entry, previous)) {
                    continue;
                }
                loaded.addLast(entry);
                previous = entry;
            }
        }

        entries.clear();
        entries.addAll(loaded);
        return snapshot();
    }

    /** Adds a search unless it duplicates the newest query and mode. */
    public synchronized List<SearchHistoryEntry> record(String query, SearchEngineService.Mode mode)
            throws IOException {
        SearchHistoryEntry entry = new SearchHistoryEntry(query, Instant.now(), mode);
        if (!entries.isEmpty() && sameSearch(entry, entries.peekFirst())) {
            return snapshot();
        }

        ArrayDeque<SearchHistoryEntry> updated = new ArrayDeque<>(entries);
        updated.addFirst(entry);
        while (updated.size() > capacity) {
            updated.removeLast();
        }
        save(updated);
        entries.clear();
        entries.addAll(updated);
        return snapshot();
    }

    /** Clears memory and disk together; failed writes leave the in-memory history intact. */
    public synchronized List<SearchHistoryEntry> clear() throws IOException {
        save(List.of());
        entries.clear();
        return List.of();
    }

    public synchronized List<SearchHistoryEntry> entries() {
        return snapshot();
    }

    public Path file() {
        return file;
    }

    private List<SearchHistoryEntry> snapshot() {
        return List.copyOf(entries);
    }

    private void save(Iterable<SearchHistoryEntry> rows) throws IOException {
        Path parent = file.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Path temporary = Files.createTempFile(parent, "seek7-history-", ".tmp");
        try {
            List<String> lines = new ArrayList<>();
            lines.add(FILE_HEADER);
            for (SearchHistoryEntry entry : rows) {
                String query = Base64.getEncoder().encodeToString(entry.query().getBytes(StandardCharsets.UTF_8));
                lines.add(entry.searchedAt() + "\t" + entry.mode().name() + "\t" + query);
            }
            Files.write(temporary, lines, StandardCharsets.UTF_8);
            try {
                Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE,
                        StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    private static SearchHistoryEntry parseLine(String line) {
        String[] fields = line.split("\\t", 3);
        if (fields.length != 3) {
            return null;
        }
        try {
            Instant timestamp = Instant.parse(fields[0]);
            SearchEngineService.Mode mode = SearchEngineService.Mode.valueOf(fields[1]);
            byte[] bytes = Base64.getDecoder().decode(fields[2]);
            String query = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes))
                    .toString();
            if (query.isBlank()) {
                return null;
            }
            return new SearchHistoryEntry(query, timestamp, mode);
        } catch (IllegalArgumentException | CharacterCodingException exception) {
            return null;
        }
    }

    private static boolean sameSearch(SearchHistoryEntry left, SearchHistoryEntry right) {
        return left != null && right != null
                && left.mode() == right.mode()
                && left.query().equalsIgnoreCase(right.query());
    }
}
