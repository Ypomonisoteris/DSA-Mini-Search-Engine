package seek7;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ServiceLoader;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import javafx.application.Application;
import javafx.concurrent.Task;
import javafx.fxml.FXMLLoader;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.stage.Stage;
import seek7.service.SearchEngineService;
import seek7.ui.SearchHomeController;

/** JavaFX entry point for the SEEK7 desktop application. */
public final class Seek7Application extends Application {
    private static final double INITIAL_WIDTH = 1440;
    private static final double INITIAL_HEIGHT = 900;
    private ExecutorService indexingExecutor;

    @Override
    public void start(Stage stage) throws IOException {
        FXMLLoader loader = new FXMLLoader(
                Seek7Application.class.getResource("/seek7/ui/search-home.fxml"));
        Parent root = loader.load();

        SearchHomeController controller = loader.getController();
        SearchEngineService searchEngineService = ServiceLoader.load(SearchEngineService.class)
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("SEEK7 search engine provider is unavailable."));

        Scene scene = new Scene(root, INITIAL_WIDTH, INITIAL_HEIGHT);
        scene.getStylesheets().add(
                Seek7Application.class.getResource("/seek7/styles/theme.css").toExternalForm());

        stage.setTitle("SEEK7 — Local Search");
        stage.setMinWidth(1000);
        stage.setMinHeight(700);
        stage.setOnHidden(event -> {
            controller.close();
            if (indexingExecutor != null) {
                indexingExecutor.shutdownNow();
            }
        });
        stage.setScene(scene);
        stage.show();

        controller.setIndexingStatus("Indexing local documents and building relationships...", false);
        indexingExecutor = Executors.newSingleThreadExecutor(runnable -> {
            Thread thread = new Thread(runnable, "seek7-indexing");
            thread.setDaemon(true);
            return thread;
        });
        Task<Void> loadTask = new Task<>() {
            @Override
            protected Void call() throws Exception {
                searchEngineService.load(Path.of("documents"));
                return null;
            }
        };
        loadTask.setOnSucceeded(event -> {
            if (stage.isShowing()) {
                controller.setSearchEngineService(searchEngineService);
            }
        });
        loadTask.setOnFailed(event -> {
            if (stage.isShowing()) {
                controller.setIndexingStatus(
                        "The local index could not be loaded. Check documents/ and restart SEEK7.", true);
            }
        });
        indexingExecutor.execute(loadTask);
    }

    public static void main(String[] args) {
        launch(args);
    }
}
