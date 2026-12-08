package seek7.ui;

import java.io.IOException;
import java.nio.file.Path;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import javafx.application.Platform;
import javafx.collections.FXCollections;
import javafx.concurrent.Task;
import javafx.fxml.FXML;
import javafx.geometry.Pos;
import javafx.scene.AccessibleRole;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ContentDisplay;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.ToggleGroup;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Pane;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.text.Text;
import javafx.scene.text.TextFlow;
import seek7.service.SearchEngineService;
import seek7.service.SearchHistoryEntry;
import seek7.service.SearchHistoryStore;
import seek7.service.SearchRequest;
import seek7.ui.components.IconFactory;

/** Controls search, results, and document reading views. */
public final class SearchHomeController {
    private static final int MAX_VISIBLE_SUGGESTIONS = 8;
    private static final int MAX_VISIBLE_RESULTS = 200;
    private static final int MAX_RELATED_DOCUMENTS = 5;
    private static final int MAX_RECENT_SEARCHES = 5;
    private static final DateTimeFormatter HISTORY_TIME_FORMAT = DateTimeFormatter
            .ofPattern("MMM d, yyyy · h:mm a")
            .withZone(ZoneId.systemDefault());

    @FXML private Button searchNavigation;
    @FXML private Button documentsNavigation;
    @FXML private Button historyNavigation;
    @FXML private Button settingsNavigation;
    @FXML private Button searchButton;
    @FXML private ToggleButton anyTermToggle;
    @FXML private ToggleButton allTermsToggle;
    @FXML private TextField searchInput;
    @FXML private Label pageName;
    @FXML private Label documentCount;
    @FXML private Label feedbackLabel;
    @FXML private Label recentSearchCount;
    @FXML private VBox recentSearchList;
    @FXML private StackPane searchIcon;
    @FXML private StackPane folderIcon;
    @FXML private StackPane pageHost;
    @FXML private HBox searchFieldShell;
    @FXML private ScrollPane contentScroll;
    @FXML private VBox searchPage;
    @FXML private VBox heroSection;
    @FXML private VBox searchBlock;
    @FXML private VBox suggestionPanel;
    @FXML private VBox suggestionList;

    private final ExecutorService searchExecutor = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "seek7-search");
        thread.setDaemon(true);
        return thread;
    });

    private List<Button> navigationItems;
    private final List<Button> suggestionButtons = new ArrayList<>();
    private final SearchHistoryStore historyStore = new SearchHistoryStore(Path.of(
            System.getProperty("user.home", "."), ".seek7", "search-history.tsv"));
    private SearchEngineService searchEngineService;
    private List<SearchHistoryEntry> historyEntries = List.of();
    private String historyStatusMessage = "";
    private SearchEngineService.AutocompleteResult autocompleteResult;
    private SearchEngineService.SearchResponse lastSearchResponse;
    private String lastSubmittedQuery;
    private SearchEngineService.Mode lastSubmittedMode;
    private VBox resultsPage;
    private VBox documentPage;
    private VBox documentsPage;
    private VBox historyPage;
    private VBox traversalPage;
    private Node documentReturnPage;
    private Button documentReturnNavigation;
    private String documentReturnSection = "Results";
    private double documentReturnScrollPosition;
    private Node traversalReturnPage;
    private Button traversalReturnNavigation;
    private Button selectedNavigation;
    private double resultsScrollPosition;
    private int selectedSuggestionIndex = -1;
    private boolean autocompleteDismissed;
    private boolean suppressAutocompleteRefresh;
    private boolean searchInProgress;
    private boolean historyLoading = true;
    private boolean closed;
    private long navigationGeneration;
    private long historyLoadGeneration;
    private Task<SearchExecution> activeSearchTask;
    private Task<List<SearchHistoryEntry>> activeHistoryLoadTask;
    private Task<Optional<SearchEngineService.IndexedDocument>> activeDocumentTask;
    private Task<List<SearchEngineService.TraversalDocument>> activeTraversalTask;

    @FXML
    private void initialize() {
        searchNavigation.setGraphic(IconFactory.create("search", 16));
        documentsNavigation.setGraphic(IconFactory.create("documents", 16));
        historyNavigation.setGraphic(IconFactory.create("history", 16));
        settingsNavigation.setGraphic(IconFactory.create("settings", 16));
        searchIcon.getChildren().setAll(IconFactory.create("search", 24));
        folderIcon.getChildren().setAll(IconFactory.create("folder", 16));
        searchButton.setGraphic(IconFactory.create("search", 16));
        navigationItems = List.of(searchNavigation, documentsNavigation, historyNavigation, settingsNavigation);
        selectedNavigation = searchNavigation;
        updateRecentSearchCard();

        ToggleGroup modeGroup = new ToggleGroup();
        anyTermToggle.setToggleGroup(modeGroup);
        allTermsToggle.setToggleGroup(modeGroup);
        anyTermToggle.setSelected(true);

        searchInput.textProperty().addListener((observable, previous, current) -> {
            if (!suppressAutocompleteRefresh) {
                autocompleteDismissed = false;
                hideFeedback();
            }
            updateAutocomplete();
        });
        searchInput.focusedProperty().addListener((observable, wasFocused, isFocused) -> {
            searchFieldShell.getStyleClass().remove("focused");
            if (isFocused) {
                searchFieldShell.getStyleClass().add("focused");
                updateAutocomplete();
            } else {
                hideSuggestions();
            }
        });
        searchInput.setOnKeyPressed(this::handleSearchKeyPressed);
        refreshSearchHistory();
    }

    public void setSearchEngineService(SearchEngineService service) {
        if (closed) {
            return;
        }
        searchEngineService = service;
        documentCount.setText(Integer.toString(service.documentCount()));
        hideFeedback();
        if (selectedNavigation == documentsNavigation) {
            showDocuments();
        }
    }

    public void setIndexingStatus(String message, boolean failed) {
        if (closed) {
            return;
        }
        showFeedback(message, failed ? "feedback-error" : "feedback-working");
    }

    public String getLastSubmittedQuery() {
        return lastSubmittedQuery;
    }

    public SearchEngineService.Mode getLastSubmittedMode() {
        return lastSubmittedMode;
    }

    public SearchEngineService.SearchResponse getLastSearchResponse() {
        return lastSearchResponse;
    }

    public void close() {
        closed = true;
        if (activeSearchTask != null) {
            activeSearchTask.cancel(true);
            activeSearchTask = null;
        }
        if (activeDocumentTask != null) {
            activeDocumentTask.cancel(true);
        }
        if (activeTraversalTask != null) {
            activeTraversalTask.cancel(true);
        }
        searchExecutor.shutdownNow();
    }

    @FXML
    private void showSearch() {
        navigationGeneration++;
        cancelPageTasks();
        setActiveNavigation(searchNavigation, "Search");
        moveSearchBlockTo(heroSection);
        pageHost.getChildren().setAll(searchPage);
        contentScroll.setVvalue(0.0);
        refreshSearchHistory();
    }

    @FXML
    private void showDocuments() {
        navigationGeneration++;
        cancelPageTasks();
        setActiveNavigation(documentsNavigation, "Documents");
        documentsPage = createDocumentsPage();
        pageHost.getChildren().setAll(documentsPage);
        contentScroll.setVvalue(0.0);
    }

    @FXML
    private void showHistory() {
        navigationGeneration++;
        cancelPageTasks();
        setActiveNavigation(historyNavigation, "Search History");
        refreshSearchHistory();
        renderHistoryPage();
        contentScroll.setVvalue(0.0);
    }

    private void renderHistoryPage() {
        historyPage = createHistoryPage();
        pageHost.getChildren().setAll(historyPage);
    }

    @FXML
    private void showSettings() {
        navigationGeneration++;
        cancelPageTasks();
        setActiveNavigation(settingsNavigation, "Settings");
        VBox page = new VBox(22);
        page.getStyleClass().add("results-page");
        page.setMaxWidth(1040);

        Label eyebrow = new Label("WORKSPACE");
        eyebrow.getStyleClass().add("eyebrow");
        Label title = new Label("SEEK7 preferences");
        title.getStyleClass().add("page-heading");
        Label description = new Label("Local search settings and storage locations for this workspace.");
        description.getStyleClass().add("page-description");
        VBox header = new VBox(8, eyebrow, title, description);

        VBox details = new VBox(12,
                createSettingsCard("Appearance", "Dark Professional theme"),
                createSettingsCard("Search history", historyStore.file().toString()),
                createSettingsCard("Document relationships", "At least "
                        + seek7.service.DocumentRelationshipGraph.MIN_SHARED_KEYWORDS
                        + " shared terms and cosine similarity of "
                        + String.format(Locale.ROOT, "%.2f",
                                seek7.service.DocumentRelationshipGraph.MIN_SIMILARITY)));
        page.getChildren().addAll(header, details);
        pageHost.getChildren().setAll(page);
        contentScroll.setVvalue(0.0);
    }

    private VBox createSettingsCard(String name, String value) {
        Label title = new Label(name);
        title.getStyleClass().add("card-title");
        Label detail = new Label(value);
        detail.getStyleClass().add("empty-copy");
        detail.setWrapText(true);
        VBox card = new VBox(8, title, detail);
        card.getStyleClass().add("overview-card");
        return card;
    }

    private VBox createHistoryPage() {
        VBox page = new VBox(22);
        page.getStyleClass().add("results-page");
        page.setMaxWidth(1040);

        Button backToSearch = new Button("Back to search");
        backToSearch.getStyleClass().add("back-button");
        backToSearch.setOnAction(event -> showSearch());
        Button clear = new Button("Clear history");
        clear.getStyleClass().add("secondary-button");
        clear.setDisable(historyEntries.isEmpty());
        clear.setOnAction(event -> clearSearchHistory(clear));
        HBox topRow = new HBox(12, backToSearch, flexibleSpace(), clear);
        topRow.setAlignment(Pos.CENTER_LEFT);

        Label eyebrow = new Label("SEARCH HISTORY");
        eyebrow.getStyleClass().add("eyebrow");
        Label title = new Label("Your recent searches");
        title.getStyleClass().add("page-heading");
        Label description = new Label("Saved on this device with the search mode and time.");
        description.getStyleClass().add("page-description");
        VBox header = new VBox(8, eyebrow, title, description);
        header.getStyleClass().add("results-page-heading");

        VBox list = new VBox(10);
        list.getStyleClass().add("history-entry-list");
        if (historyLoading) {
            Label notice = new Label("Loading search history...");
            notice.getStyleClass().add("history-notice");
            list.getChildren().add(notice);
        } else if (!historyStatusMessage.isBlank()) {
            Label notice = new Label(historyStatusMessage);
            notice.getStyleClass().add("history-notice");
            notice.setWrapText(true);
            list.getChildren().add(notice);
        }
        if (!historyLoading && historyEntries.isEmpty() && historyStatusMessage.isBlank()) {
            Label emptyTitle = new Label("No saved searches");
            emptyTitle.getStyleClass().add("empty-title");
            Label emptyCopy = new Label("Searches will appear here after you search your local documents.");
            emptyCopy.getStyleClass().add("empty-copy");
            emptyCopy.setWrapText(true);
            VBox empty = new VBox(10, emptyTitle, emptyCopy);
            empty.getStyleClass().add("results-empty-state");
            list.getChildren().add(empty);
        }
        if (!historyLoading && !historyEntries.isEmpty()) {
            for (SearchHistoryEntry entry : historyEntries) {
                list.getChildren().add(createSearchEntryButton(entry, "history-entry-card"));
            }
        }
        page.getChildren().addAll(topRow, header, list);
        return page;
    }

    private Button createSearchEntryButton(SearchHistoryEntry entry, String styleClass) {
        Label query = new Label(entry.query());
        query.getStyleClass().add("history-query");
        query.setWrapText(true);
        Label details = new Label(HISTORY_TIME_FORMAT.format(entry.searchedAt()));
        details.getStyleClass().add("history-details");
        Label mode = new Label(entry.mode() == SearchEngineService.Mode.ALL_TERMS ? "ALL TERMS" : "ANY TERM");
        mode.getStyleClass().add("history-mode");
        VBox text = new VBox(6, query, details);
        HBox content = new HBox(14, text, flexibleSpace(), mode);
        content.setAlignment(Pos.CENTER_LEFT);
        content.setMaxWidth(Double.MAX_VALUE);

        Button item = new Button();
        item.setGraphic(content);
        item.setAccessibleText("Search again for " + entry.query());
        item.setMaxWidth(Double.MAX_VALUE);
        item.getStyleClass().add(styleClass);
        if ("recent-search-entry".equals(styleClass)) {
            item.setMinHeight(72.0);
            item.setPrefHeight(72.0);
            item.setMaxHeight(72.0);
        }
        item.setOnAction(event -> runHistorySearch(entry));
        return item;
    }

    private void runHistorySearch(SearchHistoryEntry entry) {
        showSearch();
        setSearchInput(entry.query());
        setSelectedMode(entry.mode());
        submitSearch();
    }

    private void clearSearchHistory(Button clearButton) {
        clearButton.setDisable(true);
        historyLoadGeneration++;
        activeHistoryLoadTask = null;
        historyLoading = true;
        historyStatusMessage = "";
        updateRecentSearchCard();
        Task<List<SearchHistoryEntry>> task = new Task<>() {
            @Override
            protected List<SearchHistoryEntry> call() throws IOException {
                return historyStore.clear();
            }
        };
        task.setOnSucceeded(event -> {
            if (closed) {
                return;
            }
            historyLoadGeneration++;
            activeHistoryLoadTask = null;
            historyEntries = task.getValue();
            historyLoading = false;
            historyStatusMessage = "";
            updateRecentSearchCard();
            if (selectedNavigation == historyNavigation) {
                renderHistoryPage();
            }
        });
        task.setOnFailed(event -> {
            if (closed) {
                return;
            }
            activeHistoryLoadTask = null;
            historyLoading = false;
            historyStatusMessage = "Search history could not be cleared from local storage.";
            updateRecentSearchCard();
            if (selectedNavigation == historyNavigation) {
                renderHistoryPage();
            }
        });
        searchExecutor.execute(task);
    }

    private VBox createDocumentsPage() {
        VBox page = new VBox(22);
        page.getStyleClass().add("results-page");
        page.setMaxWidth(1040);

        Button backToSearch = new Button("Back to search");
        backToSearch.getStyleClass().add("back-button");
        backToSearch.setOnAction(event -> showSearch());
        HBox topRow = new HBox(backToSearch);

        Label eyebrow = new Label("LOCAL LIBRARY");
        eyebrow.getStyleClass().add("eyebrow");
        Label title = new Label("Indexed documents");
        title.getStyleClass().add("page-heading");
        Label description = new Label("Open any document to read it and explore content-based connections.");
        description.getStyleClass().add("page-description");
        VBox header = new VBox(8, eyebrow, title, description);

        List<SearchEngineService.IndexedDocument> documents = searchEngineService == null
                ? List.of() : searchEngineService.indexedDocuments();
        if (searchEngineService == null) {
            Label loading = new Label("The local index is still loading.");
            loading.getStyleClass().add("viewer-loading");
            page.getChildren().addAll(topRow, header, loading);
            return page;
        }
        if (documents.isEmpty()) {
            Label empty = new Label("No indexed text documents are available.");
            empty.getStyleClass().add("empty-copy");
            VBox emptyState = new VBox(10, empty);
            emptyState.getStyleClass().add("results-empty-state");
            page.getChildren().addAll(topRow, header, emptyState);
        } else {
            ListView<SearchEngineService.IndexedDocument> list = new ListView<>(
                    FXCollections.observableArrayList(documents));
            list.getStyleClass().add("virtual-list");
            list.setCellFactory(view -> new ListCell<>() {
                @Override
                protected void updateItem(SearchEngineService.IndexedDocument document, boolean empty) {
                    super.updateItem(document, empty);
                    setText(null);
                    setGraphic(empty || document == null ? null : createDocumentButton(document));
                }
            });
            list.setPrefHeight(Math.min(700.0, Math.max(240.0, documents.size() * 72.0)));
            page.getChildren().addAll(topRow, header, list);
        }
        return page;
    }

    private Button createDocumentButton(SearchEngineService.IndexedDocument document) {
        Label fileName = new Label(document.fileName());
        fileName.getStyleClass().add("related-document-title");
        fileName.setWrapText(true);
        Label id = new Label("Document ID " + document.documentId());
        id.getStyleClass().add("related-document-detail");
        HBox graphic = new HBox(12, fileName, flexibleSpace(), id);
        graphic.setAlignment(Pos.CENTER_LEFT);
        graphic.setMaxWidth(Double.MAX_VALUE);
        Button item = new Button();
        item.setGraphic(graphic);
        item.setAccessibleText("Open " + document.fileName());
        item.setMaxWidth(Double.MAX_VALUE);
        item.getStyleClass().add("related-document-button");
        item.setOnAction(event -> openDocument(document.documentId(), document.fileName(),
                documentsPage, documentsNavigation, "Documents", contentScroll.getVvalue()));
        return item;
    }

    @FXML
    private void submitSearch() {
        if (searchInProgress) {
            return;
        }
        if (searchEngineService == null) {
            showFeedback("The local search index is not available.", "feedback-error");
            return;
        }

        SearchEngineService.Mode selectedMode = selectedMode();
        SearchRequest parsed = SearchRequest.parse(searchInput.getText(), selectedMode);
        if (!parsed.isValid()) {
            autocompleteDismissed = true;
            hideSuggestions();
            showFeedback("Enter a word or phrase to search.", "feedback-error");
            searchInput.requestFocus();
            return;
        }

        autocompleteDismissed = true;
        setSearchInput(parsed.query());
        setSelectedMode(parsed.mode());
        hideSuggestions();
        hideFeedback();

        searchInProgress = true;
        setBusy(true);
        showFeedback("Searching local documents...", "feedback-working");

        SearchEngineService service = searchEngineService;
        long submittedNavigationGeneration = navigationGeneration;
        Task<SearchExecution> task = new Task<>() {
            @Override
            protected SearchExecution call() {
                SearchEngineService.SearchResponse response = service.search(
                        parsed.query(), parsed.mode(), MAX_VISIBLE_RESULTS);
                if (isCancelled()) {
                    return null;
                }
                String historyError = "";
                List<SearchHistoryEntry> currentHistory;
                try {
                    currentHistory = historyStore.record(parsed.query(), parsed.mode());
                } catch (IOException exception) {
                    currentHistory = historyStore.entries();
                    historyError = "The search completed, but its history could not be saved.";
                }
                return new SearchExecution(response, currentHistory, historyError);
            }
        };
        activeSearchTask = task;
        task.setOnSucceeded(event -> {
            if (closed || activeSearchTask != task) {
                return;
            }
            activeSearchTask = null;
            searchInProgress = false;
            setBusy(false);
            SearchExecution execution = task.getValue();
            lastSearchResponse = execution.response();
            historyLoadGeneration++;
            activeHistoryLoadTask = null;
            historyEntries = execution.historyEntries();
            historyLoading = false;
            lastSubmittedQuery = parsed.query();
            lastSubmittedMode = parsed.mode();
            if (!execution.historyError().isEmpty()) {
                historyStatusMessage = execution.historyError();
            } else {
                historyStatusMessage = "";
            }
            hideFeedback();
            if (navigationGeneration == submittedNavigationGeneration) {
                showResultsPage(parsed.query(), parsed.mode(), lastSearchResponse);
            } else if (selectedNavigation == historyNavigation) {
                renderHistoryPage();
            }
            updateRecentSearchCard();
        });
        task.setOnFailed(event -> {
            if (closed || activeSearchTask != task) {
                return;
            }
            activeSearchTask = null;
            searchInProgress = false;
            setBusy(false);
            if (navigationGeneration == submittedNavigationGeneration) {
                showFeedback("Search could not be completed. Please try again.", "feedback-error");
            }
        });
        searchExecutor.execute(task);
    }

    private SearchEngineService.Mode selectedMode() {
        return allTermsToggle.isSelected()
                ? SearchEngineService.Mode.ALL_TERMS
                : SearchEngineService.Mode.ANY_TERM;
    }

    private void setSelectedMode(SearchEngineService.Mode mode) {
        anyTermToggle.setSelected(mode == SearchEngineService.Mode.ANY_TERM);
        allTermsToggle.setSelected(mode == SearchEngineService.Mode.ALL_TERMS);
    }

    private void setSearchInput(String query) {
        suppressAutocompleteRefresh = true;
        searchInput.setText(query);
        searchInput.positionCaret(query.length());
        suppressAutocompleteRefresh = false;
    }

    private void handleSearchKeyPressed(KeyEvent event) {
        if (event.getCode() == KeyCode.DOWN && suggestionPanel.isVisible()) {
            moveSuggestionSelection(1);
            event.consume();
        } else if (event.getCode() == KeyCode.UP && suggestionPanel.isVisible()) {
            moveSuggestionSelection(-1);
            event.consume();
        } else if (event.getCode() == KeyCode.ESCAPE && suggestionPanel.isVisible()) {
            autocompleteDismissed = true;
            hideSuggestions();
            event.consume();
        } else if (event.getCode() == KeyCode.ENTER
                && suggestionPanel.isVisible()
                && selectedSuggestionIndex >= 0) {
            selectSuggestion(selectedSuggestionIndex);
            event.consume();
        }
    }

    private void updateAutocomplete() {
        String query = searchInput.getText();
        if (searchEngineService == null
                || query == null
                || query.isEmpty()
                || !searchInput.isFocused()
                || autocompleteDismissed
                || suppressAutocompleteRefresh
                || searchInProgress) {
            hideSuggestions();
            return;
        }

        autocompleteResult = searchEngineService.autocomplete(query, MAX_VISIBLE_SUGGESTIONS);
        if (autocompleteResult.suggestions().isEmpty()) {
            hideSuggestions();
            return;
        }

        selectedSuggestionIndex = -1;
        suggestionButtons.clear();
        suggestionList.getChildren().clear();
        for (int i = 0; i < autocompleteResult.suggestions().size(); i++) {
            String suggestion = autocompleteResult.suggestions().get(i);
            int index = i;
            Button item = new Button(suggestion);
            item.setGraphic(IconFactory.create("search", 16));
            item.setMaxWidth(Double.MAX_VALUE);
            item.setFocusTraversable(false);
            item.getStyleClass().add("suggestion-item");
            item.setOnMouseEntered(event -> setSelectedSuggestion(index));
            item.setOnAction(event -> selectSuggestion(index));
            suggestionButtons.add(item);
            suggestionList.getChildren().add(item);
        }
        suggestionPanel.setManaged(true);
        suggestionPanel.setVisible(true);
    }

    private void moveSuggestionSelection(int movement) {
        if (suggestionButtons.isEmpty()) {
            return;
        }
        if (selectedSuggestionIndex < 0) {
            setSelectedSuggestion(movement > 0 ? 0 : suggestionButtons.size() - 1);
            return;
        }
        setSelectedSuggestion(Math.max(0, Math.min(suggestionButtons.size() - 1,
                selectedSuggestionIndex + movement)));
    }

    private void setSelectedSuggestion(int index) {
        if (index < 0 || index >= suggestionButtons.size()) {
            return;
        }
        for (Button button : suggestionButtons) {
            button.getStyleClass().remove("selected");
        }
        suggestionButtons.get(index).getStyleClass().add("selected");
        selectedSuggestionIndex = index;
    }

    private void selectSuggestion(int index) {
        if (autocompleteResult == null
                || index < 0
                || index >= autocompleteResult.suggestions().size()) {
            return;
        }

        String suggestion = autocompleteResult.suggestions().get(index);
        String query = searchInput.getText();
        int replacementStart = Math.max(0, Math.min(autocompleteResult.replacementStart(), query.length()));
        String completedQuery = query.substring(0, replacementStart) + suggestion + " ";

        autocompleteDismissed = true;
        setSearchInput(completedQuery);
        hideSuggestions();
        searchInput.requestFocus();
    }

    private void showResultsPage(String query, SearchEngineService.Mode mode,
                                 SearchEngineService.SearchResponse response) {
        if (resultsPage == null) {
            resultsPage = new VBox(22);
            resultsPage.getStyleClass().add("results-page");
            resultsPage.setMaxWidth(1040);
        }
        resultsPage.getChildren().clear();

        Button backToSearch = new Button("Back to search");
        backToSearch.getStyleClass().add("back-button");
        backToSearch.setOnAction(event -> showSearch());

        String countText = resultCountText(response);
        Label count = new Label(countText);
        count.getStyleClass().add("count-pill");
        HBox topRow = new HBox(12, backToSearch, flexibleSpace(), count);
        topRow.setAlignment(Pos.CENTER_LEFT);

        Label eyebrow = new Label("SEARCH RESULTS");
        eyebrow.getStyleClass().add("eyebrow");
        Label heading = new Label("Results for \"" + query + "\"");
        heading.getStyleClass().add("page-heading");
        heading.setWrapText(true);
        Label summary = new Label(resultSummaryText(response, mode));
        summary.getStyleClass().add("page-description");
        VBox pageHeader = new VBox(8, eyebrow, heading, summary);
        pageHeader.getStyleClass().add("results-page-heading");

        VBox suggestions = createSpellingSuggestions(query, mode, response.spellingHints());
        Node resultList;
        if (response.hits().isEmpty()) {
            resultList = createEmptyResultsState(query);
        } else {
            resultList = createResultsList(response.hits(), query);
        }

        moveSearchBlockTo(resultsPage);
        resultsPage.getChildren().addAll(0, List.of(topRow, pageHeader));
        resultsPage.getChildren().addAll(suggestions, resultList);
        hideSuggestions();
        setActiveNavigation(searchNavigation, "Results");
        pageHost.getChildren().setAll(resultsPage);
        contentScroll.setVvalue(0.0);
    }

    private ListView<SearchEngineService.SearchHit> createResultsList(
            List<SearchEngineService.SearchHit> hits, String query) {
        ListView<SearchEngineService.SearchHit> list = new ListView<>(FXCollections.observableArrayList(hits));
        list.getStyleClass().add("virtual-list");
        list.setCellFactory(view -> new ListCell<>() {
            @Override
            protected void updateItem(SearchEngineService.SearchHit hit, boolean empty) {
                super.updateItem(hit, empty);
                setText(null);
                setGraphic(empty || hit == null ? null : createResultCard(getIndex() + 1, hit, query));
            }
        });
        list.setPrefHeight(Math.min(720.0, Math.max(190.0, hits.size() * 150.0)));
        return list;
    }

    private static String resultCountText(SearchEngineService.SearchResponse response) {
        int returned = response.hits().size();
        if (response.totalMatches() > returned) {
            return returned + " shown / " + response.totalMatches() + " matches";
        }
        return returned + (returned == 1 ? " result returned" : " results returned");
    }

    private static String resultSummaryText(SearchEngineService.SearchResponse response,
                                            SearchEngineService.Mode mode) {
        String modeLabel = mode == SearchEngineService.Mode.ALL_TERMS ? "All terms" : "Any term";
        if (response.totalMatches() > response.hits().size()) {
            return "Showing " + response.hits().size() + " of " + response.totalMatches()
                    + " matching documents; the engine limited this result set. " + modeLabel + " mode.";
        }
        return response.hits().size() + (response.hits().size() == 1
                ? " document returned" : " documents returned") + " in " + modeLabel + " mode.";
    }

    private VBox createSpellingSuggestions(String query, SearchEngineService.Mode mode,
                                           List<SearchEngineService.SpellingHint> hints) {
        VBox section = new VBox(8);
        section.getStyleClass().add("spelling-suggestions");
        for (SearchEngineService.SpellingHint hint : hints) {
            Label lead = new Label("Did you mean");
            Button replacement = new Button("\"" + hint.suggestion() + "\"");
            replacement.getStyleClass().add("spelling-suggestion-button");
            replacement.setOnAction(event -> searchWithSpellingSuggestion(query, mode, hint));
            Label context = new Label("instead of \"" + hint.typedTerm() + "\"?");
            HBox row = new HBox(5, lead, replacement, context);
            row.setAlignment(Pos.CENTER_LEFT);
            section.getChildren().add(row);
        }
        section.setVisible(!hints.isEmpty());
        section.setManaged(!hints.isEmpty());
        return section;
    }

    private void searchWithSpellingSuggestion(String query, SearchEngineService.Mode mode,
                                              SearchEngineService.SpellingHint hint) {
        String expression = "(?i)(?<![A-Za-z0-9])" + Pattern.quote(hint.typedTerm())
                + "(?![A-Za-z0-9])";
        String correctedQuery = Pattern.compile(expression)
                .matcher(query)
                .replaceAll(Matcher.quoteReplacement(hint.suggestion()));
        setSearchInput(correctedQuery);
        setSelectedMode(mode);
        submitSearch();
    }

    private VBox createEmptyResultsState(String query) {
        Label title = new Label("No results for \"" + query + "\"");
        title.getStyleClass().add("empty-title");
        Label copy = new Label("Try different keywords or remove a term from your query.");
        copy.getStyleClass().add("empty-copy");
        copy.setWrapText(true);
        VBox empty = new VBox(10, title, copy);
        empty.getStyleClass().add("results-empty-state");
        return empty;
    }

    private Button createResultCard(int rank, SearchEngineService.SearchHit hit, String query) {
        Label ranking = new Label(String.format(Locale.ROOT, "%02d", rank));
        ranking.getStyleClass().add("result-ranking");

        Label fileName = new Label(hit.fileName());
        fileName.getStyleClass().add("result-file-name");
        fileName.setWrapText(true);
        Label documentId = new Label("Document ID " + hit.documentId());
        documentId.getStyleClass().add("result-document-id");
        VBox documentInfo = new VBox(5, fileName, documentId);
        documentInfo.getStyleClass().add("result-document-info");
        HBox.setHgrow(documentInfo, javafx.scene.layout.Priority.ALWAYS);

        Label scoreCaption = new Label("RELEVANCE SCORE");
        scoreCaption.getStyleClass().add("result-score-caption");
        Label score = new Label(String.format(Locale.ROOT, "%.6f", hit.score()));
        score.getStyleClass().add("result-score");
        VBox scoreInfo = new VBox(5, scoreCaption, score);
        scoreInfo.setAlignment(Pos.CENTER_RIGHT);

        HBox top = new HBox(14, ranking, documentInfo, scoreInfo);
        top.setAlignment(Pos.CENTER_LEFT);
        TextFlow snippet = createHighlightedSnippet(hit.snippet(), query);
        snippet.getStyleClass().add("result-snippet-flow");

        VBox content = new VBox(14, top, snippet);
        content.setFillWidth(true);
        Button card = new Button();
        card.setGraphic(content);
        card.setContentDisplay(ContentDisplay.GRAPHIC_ONLY);
        card.setAlignment(Pos.CENTER_LEFT);
        card.setMaxWidth(Double.MAX_VALUE);
        card.setAccessibleRole(AccessibleRole.BUTTON);
        card.setAccessibleText("Open document " + hit.fileName() + ", document ID " + hit.documentId());
        card.getStyleClass().add("result-card");
        card.setOnAction(event -> openDocument(hit));
        return card;
    }

    private TextFlow createHighlightedSnippet(String snippet, String query) {
        TextFlow flow = new TextFlow();
        flow.setMaxWidth(Double.MAX_VALUE);
        List<String> terms = new LinkedHashSet<>(List.of(query.toLowerCase(Locale.ROOT)
                .split("[^a-z0-9]+"))).stream()
                .filter(term -> !term.isBlank())
                .sorted((left, right) -> Integer.compare(right.length(), left.length()))
                .toList();
        if (terms.isEmpty()) {
            addSnippetText(flow, snippet, false);
            return flow;
        }

        String alternatives = terms.stream().map(Pattern::quote).collect(Collectors.joining("|"));
        Pattern pattern = Pattern.compile("(?i)(?<![A-Za-z0-9])(?:" + alternatives + ")(?![A-Za-z0-9])");
        Matcher matcher = pattern.matcher(snippet);
        int cursor = 0;
        while (matcher.find()) {
            addSnippetText(flow, snippet.substring(cursor, matcher.start()), false);
            addSnippetText(flow, matcher.group(), true);
            cursor = matcher.end();
        }
        addSnippetText(flow, snippet.substring(cursor), false);
        return flow;
    }

    private static void addSnippetText(TextFlow flow, String value, boolean match) {
        if (value.isEmpty()) {
            return;
        }
        Text text = new Text(value);
        text.getStyleClass().add(match ? "snippet-match" : "snippet-copy");
        flow.getChildren().add(text);
    }

    private void openDocument(SearchEngineService.SearchHit hit) {
        openDocument(hit.documentId(), hit.fileName(), resultsPage, searchNavigation,
                "Results", contentScroll.getVvalue());
    }

    private void openDocument(int documentId, String fileName, Node returnPage,
                              Button returnNavigation, String returnSection, double returnScrollPosition) {
        if (searchEngineService == null || activeDocumentTask != null) {
            return;
        }

        if (activeTraversalTask != null) {
            activeTraversalTask.cancel(true);
            activeTraversalTask = null;
        }
        if (returnPage == resultsPage) {
            resultsScrollPosition = returnScrollPosition;
        }
        documentReturnPage = returnPage;
        documentReturnNavigation = returnNavigation;
        documentReturnSection = returnSection;
        documentReturnScrollPosition = returnScrollPosition;
        pageName.setText("Document");
        documentPage = createDocumentLoadingPage(fileName, documentId);
        pageHost.getChildren().setAll(documentPage);
        contentScroll.setVvalue(0.0);

        SearchEngineService service = searchEngineService;
        Task<Optional<SearchEngineService.IndexedDocument>> task = new Task<>() {
            @Override
            protected Optional<SearchEngineService.IndexedDocument> call() {
                return service.documentById(documentId);
            }
        };
        activeDocumentTask = task;
        task.setOnSucceeded(event -> {
            if (closed || activeDocumentTask != task) {
                return;
            }
            activeDocumentTask = null;
            Optional<SearchEngineService.IndexedDocument> document = task.getValue();
            documentPage = document.map(value -> createDocumentPage(value))
                    .orElseGet(() -> createDocumentUnavailablePage(fileName, documentId,
                            "This document ID is not available in the current index."));
            pageHost.getChildren().setAll(documentPage);
            contentScroll.setVvalue(0.0);
        });
        task.setOnFailed(event -> {
            if (closed || activeDocumentTask != task) {
                return;
            }
            activeDocumentTask = null;
            documentPage = createDocumentUnavailablePage(fileName, documentId,
                    "The document could not be loaded. Return to the previous page and try again.");
            pageHost.getChildren().setAll(documentPage);
            contentScroll.setVvalue(0.0);
        });
        searchExecutor.execute(task);
    }

    private VBox createDocumentLoadingPage(String fileName, int documentId) {
        VBox page = createDocumentPageShell(fileName, documentId);
        Label loading = new Label("Loading document...");
        loading.getStyleClass().add("viewer-loading");
        VBox content = new VBox(14, loading);
        content.getStyleClass().add("document-reading-card");
        page.getChildren().add(content);
        return page;
    }

    private VBox createDocumentPage(SearchEngineService.IndexedDocument document) {
        VBox page = createDocumentPageShell(document.fileName(), document.documentId());
        TextArea content = new TextArea(document.content());
        content.setEditable(false);
        content.setWrapText(true);
        content.setPrefRowCount(30);
        content.setPrefHeight(600);
        content.setMaxWidth(Double.MAX_VALUE);
        content.getStyleClass().add("document-content");
        VBox readingCard = new VBox(content);
        readingCard.getStyleClass().add("document-reading-card");
        page.getChildren().add(readingCard);
        page.getChildren().add(createRelatedDocumentsSection(document, page));
        return page;
    }

    private VBox createRelatedDocumentsSection(SearchEngineService.IndexedDocument document, VBox sourcePage) {
        VBox section = new VBox(12);
        section.getStyleClass().add("overview-card");

        Label heading = new Label("Related documents");
        heading.getStyleClass().add("card-title");
        Label description = new Label("Ranked by shared keywords and TF-IDF cosine similarity.");
        description.getStyleClass().add("card-description");
        Button explore = new Button("Explore relationships with BFS");
        explore.getStyleClass().add("secondary-button");
        explore.setOnAction(event -> exploreDocumentRelationships(document, sourcePage));
        HBox headingRow = new HBox(12, new VBox(4, heading, description), flexibleSpace(), explore);
        headingRow.setAlignment(Pos.CENTER_LEFT);
        section.getChildren().add(headingRow);

        List<SearchEngineService.RelatedDocument> related = searchEngineService.relatedDocuments(
                document.documentId(), MAX_RELATED_DOCUMENTS);
        if (related.isEmpty()) {
            Label empty = new Label("No documents meet the content similarity threshold.");
            empty.getStyleClass().add("empty-copy");
            section.getChildren().add(empty);
            return section;
        }
        VBox list = new VBox(8);
        for (SearchEngineService.RelatedDocument recommendation : related) {
            list.getChildren().add(createRelatedDocumentButton(recommendation, sourcePage));
        }
        section.getChildren().add(list);
        return section;
    }

    private Button createRelatedDocumentButton(SearchEngineService.RelatedDocument recommendation,
                                               Node returnPage) {
        SearchEngineService.IndexedDocument document = recommendation.document();
        Label title = new Label(document.fileName());
        title.getStyleClass().add("related-document-title");
        title.setWrapText(true);
        List<String> sharedKeywords = recommendation.sharedKeywords();
        int visibleKeywordCount = Math.min(8, sharedKeywords.size());
        String sharedText = String.join(", ", sharedKeywords.subList(0, visibleKeywordCount));
        if (sharedKeywords.size() > visibleKeywordCount) {
            sharedText += " and " + (sharedKeywords.size() - visibleKeywordCount) + " more";
        }
        Label detail = new Label("Shared: " + sharedText);
        detail.getStyleClass().add("related-document-detail");
        detail.setWrapText(true);
        Label score = new Label(String.format(Locale.ROOT, "Similarity %.3f", recommendation.similarity()));
        score.getStyleClass().add("related-document-score");
        HBox graphic = new HBox(12, new VBox(5, title, detail), flexibleSpace(), score);
        graphic.setAlignment(Pos.CENTER_LEFT);
        graphic.setMaxWidth(Double.MAX_VALUE);

        Button button = new Button();
        button.setGraphic(graphic);
        button.setAccessibleText("Open related document " + document.fileName());
        button.setMaxWidth(Double.MAX_VALUE);
        button.getStyleClass().add("related-document-button");
        button.setOnAction(event -> openDocument(document.documentId(), document.fileName(), returnPage,
                selectedNavigation, "Document", contentScroll.getVvalue()));
        return button;
    }

    private void exploreDocumentRelationships(SearchEngineService.IndexedDocument start, Node sourcePage) {
        if (activeTraversalTask != null) {
            activeTraversalTask.cancel(true);
        }
        traversalReturnPage = sourcePage;
        traversalReturnNavigation = selectedNavigation;
        pageName.setText("BFS traversal");
        traversalPage = createTraversalLoadingPage(start);
        pageHost.getChildren().setAll(traversalPage);
        contentScroll.setVvalue(0.0);

        SearchEngineService service = searchEngineService;
        Task<List<SearchEngineService.TraversalDocument>> task = new Task<>() {
            @Override
            protected List<SearchEngineService.TraversalDocument> call() {
                return service.breadthFirstTraversal(start.documentId());
            }
        };
        activeTraversalTask = task;
        task.setOnSucceeded(event -> {
            if (closed || activeTraversalTask != task) {
                return;
            }
            activeTraversalTask = null;
            traversalPage = createTraversalPage(start, task.getValue());
            pageHost.getChildren().setAll(traversalPage);
            contentScroll.setVvalue(0.0);
        });
        task.setOnFailed(event -> {
            if (closed || activeTraversalTask != task) {
                return;
            }
            activeTraversalTask = null;
            traversalPage = createTraversalErrorPage(start);
            pageHost.getChildren().setAll(traversalPage);
            contentScroll.setVvalue(0.0);
        });
        searchExecutor.execute(task);
    }

    private VBox createTraversalLoadingPage(SearchEngineService.IndexedDocument start) {
        VBox page = createTraversalPageShell(start);
        Label loading = new Label("Exploring connected documents with breadth-first search...");
        loading.getStyleClass().add("viewer-loading");
        page.getChildren().add(loading);
        return page;
    }

    private VBox createTraversalPage(SearchEngineService.IndexedDocument start,
                                    List<SearchEngineService.TraversalDocument> traversal) {
        VBox page = createTraversalPageShell(start);
        Label summary = new Label((traversal.size() - 1) + " connected document"
                + (traversal.size() == 2 ? "" : "s") + " discovered in BFS order.");
        summary.getStyleClass().add("page-description");
        page.getChildren().add(summary);
        VBox section = new VBox(10);
        if (traversal.size() == 1) {
            Label empty = new Label("This document has no qualifying graph connections.");
            empty.getStyleClass().add("empty-copy");
            section.getChildren().add(empty);
        }
        ListView<SearchEngineService.TraversalDocument> list = new ListView<>(
                FXCollections.observableArrayList(traversal));
        list.getStyleClass().add("virtual-list");
        list.setCellFactory(view -> new ListCell<>() {
            @Override
            protected void updateItem(SearchEngineService.TraversalDocument item, boolean empty) {
                super.updateItem(item, empty);
                setText(null);
                setGraphic(empty || item == null ? null : createTraversalDocumentButton(item));
            }
        });
        list.setPrefHeight(Math.min(700.0, Math.max(220.0, traversal.size() * 72.0)));
        section.getChildren().add(list);
        page.getChildren().add(section);
        return page;
    }

    private VBox createTraversalPageShell(SearchEngineService.IndexedDocument start) {
        VBox page = new VBox(18);
        page.getStyleClass().add("results-page");
        page.setMaxWidth(1040);
        Button back = new Button("Back to document");
        back.getStyleClass().add("back-button");
        back.setOnAction(event -> returnToPage(traversalReturnPage, traversalReturnNavigation,
                "Document", 0.0));
        Label eyebrow = new Label("DOCUMENT RELATIONSHIP GRAPH");
        eyebrow.getStyleClass().add("eyebrow");
        Label title = new Label("Breadth-first exploration");
        title.getStyleClass().add("page-heading");
        title.setWrapText(true);
        Label startCopy = new Label("Starting document: " + start.fileName()
                + " (ID " + start.documentId() + "). The queue visits each connected node once.");
        startCopy.getStyleClass().add("page-description");
        startCopy.setWrapText(true);
        page.getChildren().addAll(back, eyebrow, title, startCopy);
        return page;
    }

    private Button createTraversalDocumentButton(SearchEngineService.TraversalDocument item) {
        SearchEngineService.IndexedDocument document = item.document();
        Label marker = new Label(item.startingDocument() ? "START" : "LEVEL " + item.distance());
        marker.getStyleClass().add(item.startingDocument() ? "traversal-start-marker" : "traversal-level-marker");
        Label title = new Label(document.fileName());
        title.getStyleClass().add("related-document-title");
        title.setWrapText(true);
        Label id = new Label("Document ID " + document.documentId());
        id.getStyleClass().add("related-document-detail");
        HBox graphic = new HBox(14, marker, new VBox(5, title, id), flexibleSpace());
        graphic.setAlignment(Pos.CENTER_LEFT);
        graphic.setMaxWidth(Double.MAX_VALUE);
        Button button = new Button();
        button.setGraphic(graphic);
        button.setAccessibleText((item.startingDocument() ? "Starting document " : "Discovered document ")
                + document.fileName());
        button.setMaxWidth(Double.MAX_VALUE);
        button.getStyleClass().add("related-document-button");
        button.setOnAction(event -> openDocument(document.documentId(), document.fileName(), traversalPage,
                selectedNavigation, "BFS traversal", contentScroll.getVvalue()));
        return button;
    }

    private VBox createTraversalErrorPage(SearchEngineService.IndexedDocument start) {
        VBox page = createTraversalPageShell(start);
        Label error = new Label("The graph traversal could not be completed. Return to the document and try again.");
        error.getStyleClass().add("empty-copy");
        error.setWrapText(true);
        page.getChildren().add(error);
        return page;
    }

    private VBox createDocumentUnavailablePage(String fileName, int documentId, String message) {
        VBox page = createDocumentPageShell(fileName, documentId);
        Label title = new Label("Document unavailable");
        title.getStyleClass().add("empty-title");
        Label copy = new Label(message);
        copy.getStyleClass().add("empty-copy");
        copy.setWrapText(true);
        VBox error = new VBox(10, title, copy);
        error.getStyleClass().add("results-empty-state");
        page.getChildren().add(error);
        return page;
    }

    private VBox createDocumentPageShell(String fileName, int documentId) {
        VBox page = new VBox(22);
        page.getStyleClass().add("document-page");
        page.setMaxWidth(1040);

        String backText = switch (documentReturnSection) {
            case "Documents" -> "Back to documents";
            case "BFS traversal" -> "Back to BFS traversal";
            case "Document" -> "Back to document";
            default -> "Back to results";
        };
        Button back = new Button(backText);
        back.getStyleClass().add("back-button");
        back.setOnAction(event -> returnToDocumentOrigin());
        Label eyebrow = new Label("DOCUMENT VIEWER");
        eyebrow.getStyleClass().add("eyebrow");
        Label title = new Label(fileName);
        title.getStyleClass().add("page-heading");
        title.setWrapText(true);
        Label id = new Label("Document ID " + documentId);
        id.getStyleClass().add("viewer-document-id");
        VBox heading = new VBox(8, eyebrow, title, id);
        page.getChildren().addAll(back, heading);
        return page;
    }

    private void returnToDocumentOrigin() {
        returnToPage(documentReturnPage, documentReturnNavigation,
                documentReturnSection, documentReturnScrollPosition);
    }

    private void returnToPage(Node page, Button navigation, String section, double scrollPosition) {
        navigationGeneration++;
        cancelPageTasks();
        if (page == null) {
            showSearch();
            return;
        }
        setActiveNavigation(navigation == null ? searchNavigation : navigation, section);
        pageHost.getChildren().setAll(page);
        Platform.runLater(() -> contentScroll.setVvalue(scrollPosition));
    }

    private void cancelPageTasks() {
        if (activeDocumentTask != null) {
            activeDocumentTask.cancel(true);
            activeDocumentTask = null;
        }
        if (activeTraversalTask != null) {
            activeTraversalTask.cancel(true);
            activeTraversalTask = null;
        }
    }

    private void moveSearchBlockTo(VBox destination) {
        if (searchBlock.getParent() instanceof Pane parent) {
            parent.getChildren().remove(searchBlock);
        }
        if (!destination.getChildren().contains(searchBlock)) {
            destination.getChildren().add(searchBlock);
        }
    }

    private static Region flexibleSpace() {
        Region spacer = new Region();
        HBox.setHgrow(spacer, javafx.scene.layout.Priority.ALWAYS);
        return spacer;
    }

    private void updateRecentSearchCard() {
        recentSearchCount.setText(Integer.toString(historyEntries.size()));
        recentSearchList.getChildren().clear();
        if (historyLoading) {
            recentSearchList.getChildren().add(createRecentSearchMessage("Loading recent searches..."));
            return;
        }
        if (!historyStatusMessage.isBlank()) {
            recentSearchList.getChildren().add(createRecentSearchMessage(historyStatusMessage));
        }
        if (historyEntries.isEmpty()) {
            if (historyStatusMessage.isBlank()) {
                recentSearchList.getChildren().add(createRecentSearchEmptyState());
            }
            return;
        }
        for (SearchHistoryEntry entry : historyEntries.stream().limit(MAX_RECENT_SEARCHES).toList()) {
            recentSearchList.getChildren().add(createSearchEntryButton(entry, "recent-search-entry"));
        }
    }

    private VBox createRecentSearchEmptyState() {
        Label title = new Label("No searches yet");
        title.getStyleClass().add("empty-title");
        Label copy = new Label("Your latest saved search will appear here.");
        copy.getStyleClass().add("empty-copy");
        copy.setWrapText(true);
        VBox empty = new VBox(8, title, copy);
        empty.getStyleClass().add("empty-state");
        return empty;
    }

    private Label createRecentSearchMessage(String message) {
        Label notice = new Label(message);
        notice.getStyleClass().add("recent-search-notice");
        notice.setWrapText(true);
        return notice;
    }

    private void refreshSearchHistory() {
        if (closed) {
            return;
        }
        long requestGeneration = ++historyLoadGeneration;
        historyLoading = true;
        historyStatusMessage = "";
        updateRecentSearchCard();

        Task<List<SearchHistoryEntry>> task = new Task<>() {
            @Override
            protected List<SearchHistoryEntry> call() throws IOException {
                return historyStore.load();
            }
        };
        activeHistoryLoadTask = task;
        task.setOnSucceeded(event -> {
            if (closed || requestGeneration != historyLoadGeneration || activeHistoryLoadTask != task) {
                return;
            }
            activeHistoryLoadTask = null;
            historyEntries = task.getValue();
            historyLoading = false;
            historyStatusMessage = "";
            updateRecentSearchCard();
            if (selectedNavigation == historyNavigation) {
                renderHistoryPage();
            }
        });
        task.setOnFailed(event -> {
            if (closed || requestGeneration != historyLoadGeneration || activeHistoryLoadTask != task) {
                return;
            }
            activeHistoryLoadTask = null;
            historyLoading = false;
            historyStatusMessage = "Search history could not be loaded from local storage.";
            updateRecentSearchCard();
            if (selectedNavigation == historyNavigation) {
                renderHistoryPage();
            }
        });
        searchExecutor.execute(task);
    }

    private void setBusy(boolean busy) {
        searchInput.setDisable(busy);
        anyTermToggle.setDisable(busy);
        allTermsToggle.setDisable(busy);
        searchButton.setDisable(busy);
        searchButton.setText(busy ? "Searching" : "Search");
        searchButton.setGraphic(busy ? null : IconFactory.create("search", 16));
    }

    private void showFeedback(String message, String styleClass) {
        feedbackLabel.getStyleClass().removeAll("feedback-error", "feedback-working");
        feedbackLabel.getStyleClass().add(styleClass);
        feedbackLabel.setText(message);
        feedbackLabel.setManaged(true);
        feedbackLabel.setVisible(true);
    }

    private void hideFeedback() {
        feedbackLabel.setVisible(false);
        feedbackLabel.setManaged(false);
    }

    private void hideSuggestions() {
        suggestionPanel.setVisible(false);
        suggestionPanel.setManaged(false);
        selectedSuggestionIndex = -1;
        suggestionButtons.clear();
        suggestionList.getChildren().clear();
    }

    private void setActiveNavigation(Button selected, String section) {
        for (Button item : navigationItems) {
            item.getStyleClass().remove("active");
        }
        selected.getStyleClass().add("active");
        selectedNavigation = selected;
        pageName.setText(section);
    }

    private record SearchExecution(SearchEngineService.SearchResponse response,
                                  List<SearchHistoryEntry> historyEntries,
                                  String historyError) {
    }
}
