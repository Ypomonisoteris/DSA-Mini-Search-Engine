# SEEK7

**Version 1.5.1 — Search Dashboard & History Integration**

SEEK7 is a local-file mini search engine developed as a Data Structures and Algorithms academic project. The JavaFX desktop app combines the original inverted-index search engine with autocomplete, ranked results, spelling hints, persistent search history, a document library and viewer, content-based related-document recommendations, and breadth-first graph exploration. The original command-line interface and its commands remain available.

## Requirements

- JDK 25 or later for the JavaFX desktop app and Maven build.
- Maven 3.9 or later.
- Visual Studio Code with the Extension Pack for Java for the included VS Code tasks.

Maven downloads the JavaFX dependencies and platform libraries. A separate JavaFX SDK is not needed.

## Build and run the desktop app

From the repository root:

```bash
mvn clean compile
mvn test
mvn clean package
mvn javafx:run
```

The desktop app indexes regular `.txt` files directly inside `documents/`. A missing or empty folder produces an empty index; the desktop app does not create sample files. Indexing and relationship-graph construction run on a background worker. Searches, document retrieval, and BFS traversal also run off the JavaFX application thread. The window opens at 1440 × 900 and can be resized (minimum 1000 × 700).

### VS Code setup

1. Install JDK 25 or later and Maven 3.9 or later.
2. Set `JAVA_HOME` to the JDK installation and make Maven available on `PATH`.
3. Open this repository in VS Code and install the recommended Extension Pack for Java.
4. Choose **Terminal > Run Task > SEEK7: Run desktop app**.

The included `.vscode` settings and tasks provide Java tooling and build/run shortcuts. The Maven `javafx:run` goal is also available in the Maven view.

## Search

- Enter a query and press Enter or select **Search**.
- **Any term** returns documents matching at least one query term. **All terms** requires every term. The `all:` prefix selects All terms automatically.
- As you type, the Trie supplies up to eight indexed term suggestions. Use Up/Down to move through them, Enter to apply one, click to select, or Escape to dismiss the list.
- Results retain the engine's relevance order and show the document ID, filename, snippet, and score. Query terms are highlighted in the snippet.
- The engine supplies spelling suggestions when a query term is absent from the index.
- The desktop results list renders up to 200 ranked hits to keep large result sets responsive; the result summary reports the full match count. The service API can return any requested limit.
- Blank queries are rejected. No-match queries show an empty state with the submitted query and a prompt to try other terms.

## Search history

Open **Search History** to review recent queries, their search mode, and their timestamp. Select an entry to run it again; **Clear history** removes all stored entries.

History is saved locally at `~/.seek7/search-history.tsv` (Windows: `%USERPROFILE%\.seek7\search-history.tsv`). The UTF-8, versioned file stores ISO timestamps, modes, and Base64-encoded query text. The store keeps the 100 newest searches and omits a query when it duplicates the newest query and mode, ignoring letter case. Missing files load as empty history, malformed rows are skipped, and updates are written through a temporary file before replacing the saved file.

## Documents and related-document recommendations

Choose a result or an item in **Documents** to open the complete indexed text. Line breaks are retained, long text can be scrolled, and the back button returns to the page that opened the document. Returning to search results preserves the submitted query, mode, result ranking, and scroll position.

The viewer recommends up to five documents based on the indexed content. The desktop graph builder removes common stop words and terms shorter than three characters, calculates logarithmic TF-IDF weights, and L2-normalizes each document vector. Two documents receive an undirected edge when they share at least two meaningful terms and their cosine similarity is at least `0.10`. Recommendations are ranked by similarity, then by document ID; each displays its similarity and shared keywords. The graph includes every indexed document, including isolated nodes, and is rebuilt from the current collection whenever it is loaded.

To explore the graph, open a document and choose **Explore relationships with BFS**. The starting document appears first, followed by connected documents in breadth-first order. Each document appears once, and selecting a row opens it. Neighbor order is deterministic: highest similarity first, then document ID.

## Original command-line application

Run the existing interactive CLI from the repository root:

```bash
java MiniSearchEngine.java
```

Run the scripted example:

```bash
java MiniSearchEngine.java --demo
```

The CLI indexes `.txt` files in `documents/`. If that folder is missing or contains no text files, it creates 50 sample documents for its demonstration. The CLI's Any/All search, history stack, spelling hints, ranking, and legacy graph commands are preserved. Its original `loadFolder(Path)` still builds the legacy graph; the desktop adapter calls a separate overload to skip that graph and build the content-based recommendation graph instead.

## Data structures and algorithms

The CLI and desktop app share the custom search index, Trie, ranking, spelling, and legacy CLI graph code in `MiniSearchEngine.java`. The desktop relationship graph and persistent history are separate implementations in the JavaFX service layer. The table distinguishes custom structures from Java library collections and describes costs for the operations SEEK7 performs.

| Structure or algorithm | Implementation and role | Time complexity | Space complexity |
| --- | --- | --- | --- |
| Document, token, and posting arrays | Java `ArrayList` stores documents, tokens, and intermediate values. Custom posting lists become sorted document-ID and term-frequency arrays, which support compact iteration and binary search. | Amortized O(1) append; O(df) to materialize one posting list of document frequency `df`. | O(B + D + T + P), for indexed text bytes, documents, tokens, and posting entries. |
| Inverted index and linked posting lists | The custom hash table uses a resizable bucket array and separate-chaining linked `Entry` nodes. Each term maps to a custom singly linked posting list with a tail pointer; repeated terms in one document increment its term frequency. Hashing a term of length `L` costs O(L); lookup/insert is expected O(L), worst O(L + U × Lmax) for a chain of `U` terms, where `Lmax` is the longest key in that bucket. Posting append is O(1). | O(B + P) expected to index `B` text characters and `P` posting entries; resizing rehashes all unique terms. | O(U + P), for term entries and posting nodes, in addition to term strings. |
| Trie autocomplete | Each custom Trie node has a fixed 36-child array for digits and lowercase letters. Prefix descent is iterative; recursive term collection stops at the suggestion limit, so queries avoid scanning the full vocabulary. | O(L) to insert or reach a prefix of length `L`; collection depends on the Trie nodes visited before the limit is reached. | O(A) nodes, each with 36 child references, where `A` is the total number of distinct term-prefixes. |
| Top-K min-heap | A custom binary min-heap retains only the best `K` search hits as scores are consumed, which bounds the ranking buffer. | O(M log min(K, M)) for `M` matching documents when `K > 1`; O(M) when `K` is one and O(1) when `K` is zero. | O(min(K, M)). |
| Merge sort | Custom recursive merge sort stably orders retained hits and sorts posting lists by length before All-terms intersection. | O(K log K) for final result ordering; O(q log q) to order `q` query posting lists. | O(K) peak temporary references for result sorting, or O(q) for posting-list sorting. |
| Binary search and All-terms intersection | Custom binary search checks each candidate in the shortest sorted posting array against the remaining arrays, reducing membership checks by starting with the rarest query term. | For `q` query terms with posting lengths `Pᵢ`, O(q log q + Pmin × Σ log Pᵢ), plus result collection. | O(q) temporary references for merge-sort copies, plus the result set. |
| Search-history stack | Custom `Stack<T>` wraps a Java `ArrayList`; `/back` pushes and removes the newest query, matching last-in-first-out history behavior. | Amortized O(1) push and O(1) pop; O(H) to return a newest-first snapshot of `H` entries. | O(H). |
| File-loading and CLI BFS queue | The custom FIFO queue uses a Java `ArrayList` plus a head index. It preserves file and breadth-first processing order without shifting remaining elements on each dequeue; consumed references remain until the queue is discarded. | O(1) amortized enqueue and O(1) dequeue. | O(Q) for the maximum number of queued items. |
| Legacy CLI document graph | Java lists hold adjacency lists. The CLI selects up to five TF-IDF keywords per document and compares each document pair; this compact graph is preserved for the legacy CLI. BFS explores the requested depth (the CLI command uses depth two). | O(T + N² + Vc + Ec), including keyword extraction and BFS, with the keyword limit fixed at five. | O(N + E) for `N` nodes and `E` undirected edges. |
| Desktop TF-IDF graph | Java hash maps build per-document term frequencies and normalized vectors; adjacency lists store symmetric weighted edges. Inverted term postings generate only candidate pairs that share a term, avoiding comparisons between unrelated documents in sparse collections. | O(T + Σₜ df(t)² + Σₑ sₑ log sₑ + Σᵥ dᵥ log dᵥ), where `df(t)` is term document frequency, `sₑ` is the shared-term count for edge `e`, and `dᵥ` is a node's degree. A dense/common term can still produce quadratic candidates. | O(Σ Vᵢ + C + S + N + E), where `Vᵢ` is the unique-term count in document `i`, `C` is the number of candidate pairs, and `S` is their accumulated shared-term metadata. |
| Desktop graph BFS | Java `ArrayDeque`, `HashSet`, and `HashMap` implement the queue, visited set, and distance map. Their standard-library implementations give straightforward level-order traversal with cycle protection. | O(Vc + Ec) for the connected component reached. | O(Vc). |
| Persistent search-history deque | Java `ArrayDeque` keeps at most 100 entries newest-first, with constant-time front insertion and oldest-entry eviction. Updates serialize to a temporary UTF-8 file and replace the stored file. | O(H + Q) to write `H` rows and `Q` total saved query characters; deque insertion/eviction is O(1). | O(H + Q) while persisting, with `H ≤ 100`. |
| Spelling suggestions | Custom Levenshtein dynamic programming compares a missing term with indexed terms within a two-character length difference. The full matrix keeps the recurrence direct and easy to review. | O(mn) per candidate comparison for term lengths `m` and `n`. | O(mn) per comparison. |

Here `B` is the total indexed text size, `D` the document count, `T` the number of indexed tokens, `P` the number of posting entries, `U` the unique indexed terms, `N` the document count, and `E` the number of graph edges. `C` is the number of document pairs that share at least one term, `S` is the shared-term metadata stored for those candidates, `Vᵢ` is the unique-term count for document `i`, and `df(t)` is the number of documents containing term `t`. Hash maps and sets in the service layer use Java standard-library implementations; the inverted-index hash table, Trie, heap, merge sort, binary search, stack, queue, and CLI posting lists are custom-built.

## Project structure

```text
MiniSearchEngine.java                          Original CLI and shared search algorithms
documents/                                     Local text document collection
src/main/java/seek7/Seek7Application.java     JavaFX entry point and background indexing
src/main/java/seek7/service/                  Search API, history, and desktop relationship graph
src/main/java/seek7/ui/                       Search, results, viewer, library, and history views
src/main/java/MiniSearchEngineServiceProvider.java
                                                Adapter for the default-package engine
src/main/resources/seek7/ui/search-home.fxml  Main application shell and home view
src/main/resources/seek7/styles/theme.css     SEEK7 dark theme and control states
src/main/resources/META-INF/services/          Search service provider registration
src/test/java/seek7/service/                  Service, history, and graph tests
.vscode/                                       Java tooling settings and tasks
pom.xml                                        Maven version, dependencies, and JavaFX setup
```

## License

This project is distributed under the MIT License. See [LICENSE](LICENSE).
