# SEEK7

SEEK7 is a local-file mini search engine built as a Data Structures and Algorithms project. Version **1.4.0** adds persistent search history, content-based related-document recommendations, a document relationship graph, and breadth-first graph exploration to the JavaFX application while preserving the original command-line engine.

## Requirements

- JDK 25 or later
- Maven 3.9 or later
- Visual Studio Code with the Extension Pack for Java (for VS Code development)

Maven resolves the JavaFX dependencies and native libraries for the current operating system. No separate JavaFX SDK is needed.

## Build and run

From a terminal in the repository root:

```bash
mvn clean compile
mvn test
mvn javafx:run
```

The app indexes regular `.txt` files directly inside `documents/`. If the folder is absent, it starts with an empty index and does not create sample data. Indexing and relationship-graph construction run in the background while the JavaFX window remains responsive. The window opens at 1440 x 900 and can be resized (minimum 1000 x 700).

### VS Code setup

1. Install JDK 25 or later and Maven 3.9 or later.
2. Set `JAVA_HOME` to the JDK installation and ensure Maven is on `PATH`.
3. Open this repository folder in VS Code and install the recommended Extension Pack for Java.
4. Let VS Code import the Maven dependencies, then choose **Terminal > Run Task > SEEK7: Run desktop app**.

The included `.vscode` settings and tasks point Java tooling at `JAVA_HOME` and provide build and run shortcuts. The Maven `javafx:run` goal is also available from the Maven view.

## Search and results

- Type a query and press Enter or click **Search**. Search execution runs outside the JavaFX application thread.
- Choose **Any term** to match at least one query word or **All terms** to require every word. The `all:` query prefix selects All terms automatically.
- As you type a word prefix, up to eight indexed Trie terms appear. Use Up/Down to highlight one, Enter to insert it, click to select it, and Escape to dismiss suggestions.
- The results page preserves the submitted query and selected mode. It displays every hit returned by the current engine in its original ranking order, with the engine's document ID, filename, snippet, and TF-IDF-style relevance score.
- Matching query terms are highlighted for reading. This affects only the snippet presentation; the snippet itself comes from the existing engine.
- Engine-provided spelling suggestions appear only when available. Select a suggested term to run a corrected query in the same search mode.
- No-result searches display the submitted query and a prompt to try different keywords.

## Search history

Open **Search History** in the sidebar to see saved searches, their Any-term or All-term mode, and the time they were run. Select an entry to run it again. **Clear history** removes all saved entries.

History is stored locally at `~/.seek7/search-history.tsv` (on Windows, `%USERPROFILE%\.seek7\search-history.tsv`). The versioned, UTF-8 file stores timestamps, modes, and Base64-encoded query text. Missing files appear as an empty history; malformed rows are skipped so one damaged entry does not prevent the remaining valid searches from loading. The store retains the 100 newest searches and avoids adding the same query and mode twice in a row.

## Document viewer and related documents

Select a result or an item in **Documents** to open the complete indexed text. Text line breaks are retained, and long files can be scrolled. Use the back button to return to the page that opened the document; search results and their scroll position are retained.

The **Related documents** section is built from the actual contents of the indexed collection. SEEK7 removes common stop words, creates TF-IDF term vectors, and ranks documents by cosine similarity. A recommendation must share at least two meaningful terms and reach a cosine score of 0.10. The viewer shows up to five highest-scoring connected documents, the shared terms, and the score. Select a recommendation to open that document.

The same qualifying similarities create an undirected document graph. Every indexed document is a node, including documents with no qualifying edges. The adjacency list is rebuilt whenever the search service loads a collection, keeping its nodes and edges synchronized with the indexed documents.

## Breadth-first graph exploration

From a document viewer, choose **Explore relationships with BFS**. SEEK7 starts at that document, visits connected documents level by level, and shows the start node separately from discovered documents. Select any row to open the document. The traversal runs on a background worker and visits each node at most once.

## Data structures and algorithms

| Structure or algorithm | Purpose and implementation | Time complexity | Space complexity |
| --- | --- | --- | --- |
| `ArrayDeque` search-history deque | Holds up to 100 entries newest-first. Adding a new entry and removing the oldest entry are constant-time; a new entry is compared only with the current newest search to avoid consecutive duplicates. | O(1) per in-memory update; O(H + S) to persist H records and S query characters. | O(H + S), with H capped at 100. |
| Term-frequency and TF-IDF vectors | Hash maps count non-stopword terms and store normalized `(1 + ln(tf)) * idf` weights. Cosine similarity measures overlap while reducing the weight of terms found in many documents. | O(T) expected for tokenization and vector creation over T tokens; pair comparisons take O(sum min(Vi, Vj)) expected. | O(sum Vi), where Vi is the distinct-term count for document i. |
| Adjacency-list graph | A map stores one node per indexed document and a list of weighted, symmetric edges for similarities meeting both thresholds. Edges include the actual shared keywords. | O(N^2 * V log V) worst case for N documents with up to V terms each, including shared-keyword ordering; adjacency ranking is O(E log E). | O(sum Vi + N + E). |
| `ArrayDeque` queue and visited `HashSet` for BFS | The queue processes the start node and then its neighbors in level order. The visited set prevents cycles and repeated results. | O(Nc + Ec) for the connected component, with Nc visited nodes and Ec scanned edges. | O(Nc) for the queue, visited set, and traversal result. |

The original engine continues to provide its custom inverted index, Trie autocomplete, ranked search, spelling suggestions, and CLI graph commands. The JavaFX layer consumes those through `SearchEngineService`; it does not replace those algorithms with library search implementations.

## Run the original command-line search engine

The original CLI remains runnable from the repository root with Java 11 or later:

```bash
java MiniSearchEngine.java
```

Run its scripted example with:

```bash
java MiniSearchEngine.java --demo
```

Or compile and run it explicitly:

```bash
javac MiniSearchEngine.java
java MiniSearchEngine
```

The CLI indexes `.txt` files in `documents/` and creates its 50 sample documents when that folder is missing or contains no text files. Its search implementation, commands, history stack, and legacy graph behavior are preserved. The desktop adapter uses a separate overload to skip building that CLI graph.

## Repository structure

```text
MiniSearchEngine.java                        Original CLI search engine and algorithms
documents/                                   Local text document collection
src/main/java/seek7/Seek7Application.java    JavaFX entry point and background indexing
src/main/java/seek7/service/                 Search API, persistent history, and graph
src/main/java/seek7/ui/                      Search, results, viewer, and history views
src/main/java/MiniSearchEngineServiceProvider.java
                                              Adapter for the default-package engine
src/main/resources/seek7/ui/search-home.fxml Main application shell and home view
src/main/resources/seek7/styles/theme.css    SEEK7 dark theme and control states
src/main/resources/META-INF/services/         Search service provider registration
src/test/java/seek7/service/                 Service, history, and graph tests
.vscode/                                     Java tooling settings and tasks
pom.xml                                      Maven project version and JavaFX setup
```

## Search engine integration

`MiniSearchEngine.java` remains in the default package so its CLI command continues to work. Maven copies that source into a generated source folder at build time. The default-package `MiniSearchEngineServiceProvider` calls the existing engine and exposes ranked hits, engine-generated snippets and spelling hints, autocomplete suggestions, and full indexed document text through `SearchEngineService`. The desktop adapter skips the CLI's legacy graph build and builds its cosine-scored graph from those same indexed documents after each load; the original `loadFolder(Path)` method and CLI graph remain unchanged.

The application retains the SEEK7 dark palette, sidebar, navigation, and shared search controls. New history, related-document, library, and BFS views extend the existing theme without replacing the search and results pages.

## License

This project is distributed under the MIT License. See [LICENSE](LICENSE).
