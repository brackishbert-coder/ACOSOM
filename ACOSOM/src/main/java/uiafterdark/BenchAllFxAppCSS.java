package uiafterdark;



import javafx.application.Application;
import javafx.application.Platform;
import javafx.beans.property.*;
import javafx.collections.*;
import javafx.concurrent.Task;
import javafx.geometry.Insets;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.control.cell.CheckBoxTableCell;
import javafx.scene.layout.*;
import javafx.stage.Stage;
import ui.BuiltInRunnerSchemas;

import java.awt.Desktop;
import java.nio.file.*;
import java.util.*;
import java.util.stream.Collectors;

import base.BenchAllMain2;
import base.RunnerSchema;

public class BenchAllFxAppCSS extends Application {

    // UI model for runner selection
    public static class RunnerRow {
        private final BooleanProperty selected = new SimpleBooleanProperty(true);
        private final StringProperty name = new SimpleStringProperty();
        private final BooleanProperty isEpoch = new SimpleBooleanProperty(false);

        final RunnerSchema run;

        RunnerRow(RunnerSchema schema) {
            this.run = schema;
            this.name.set(schema.displayName());
            this.isEpoch.set(schema.isEpoch());
        }

        public boolean isSelected() { return selected.get(); }
        public BooleanProperty selectedProperty() { return selected; }

        public String getName() { return name.get(); }
        public StringProperty nameProperty() { return name; }

        public boolean getIsEpoch() { return isEpoch.get(); }
        public BooleanProperty isEpochProperty() { return isEpoch; }
    }

    @Override
    public void start(Stage stage) throws Exception {
    	
        // Pull base runs from BenchAllMain2 (you’ll add buildBaseRuns() below)
        List<RunnerSchema> baseRuns = BuiltInRunnerSchemas.all();
        Map<String, ParamState> paramStateBySchemaId = new HashMap<>();
    	for (RunnerSchema s : baseRuns) {
    	    paramStateBySchemaId.put(s.id(), new ParamState(s));
    	}
        ObservableList<RunnerRow> rows = FXCollections.observableArrayList(
                baseRuns.stream().map(RunnerRow::new).collect(Collectors.toList())
        );
        VBox paramEditorContainer = new VBox();
        paramEditorContainer.setSpacing(10);
        paramEditorContainer.setPadding(new Insets(10));
        paramEditorContainer.setPrefWidth(350);
        // --- Controls: ExperimentPlan ---
        TextField seedsField = new TextField("1,2,3,4,5"); // comma separated
        TextField cityCountsField = new TextField("100");  // comma separated
        TextField alignedPointsField = new TextField("500");
        TextField threadsField = new TextField(String.valueOf(Math.max(1, Runtime.getRuntime().availableProcessors() - 1)));
        TextField outDirField = new TextField("bench_out");

        Button selectAllBtn = new Button("Select all");
        Button selectNoneBtn = new Button("Select none");
        Button runBtn = new Button("Run batch");
        runBtn.setId("runBtn");
        Button openPlotsBtn = new Button("Open plots.html");
        openPlotsBtn.setDisable(true);

        ProgressBar progress = new ProgressBar(0);
        progress.setMaxWidth(Double.MAX_VALUE);

        TextArea log = new TextArea();
        log.setEditable(false);
        log.setWrapText(false);

        // --- Runners table ---
        TableView<RunnerRow> table = new TableView<>(rows);
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY);
        table.getSelectionModel().selectedItemProperty().addListener((obs, oldSel, newSel) -> {
            paramEditorContainer.getChildren().clear();

            if (newSel != null) {
                RunnerSchema schema = newSel.run;
                ParamState st = paramStateBySchemaId.get(schema.id());

                Label title = new Label("Parameters: " + schema.displayName());
                title.setStyle("-fx-font-weight: bold; -fx-font-size: 14;");

                Node editor = buildParamEditor(st);

                paramEditorContainer.getChildren().addAll(title, editor);
            }
        });
        
        
        TableColumn<RunnerRow, Boolean> colSel = new TableColumn<>("Run");
        colSel.setCellValueFactory(c -> c.getValue().selectedProperty());
        colSel.setCellFactory(CheckBoxTableCell.forTableColumn(colSel));
        colSel.setMaxWidth(80);

        TableColumn<RunnerRow, String> colName = new TableColumn<>("Runner");
        colName.setCellValueFactory(c -> c.getValue().nameProperty());

        TableColumn<RunnerRow, Boolean> colType = new TableColumn<>("Epoch?");
        colType.setCellValueFactory(c -> c.getValue().isEpochProperty());
        colType.setMaxWidth(90);
        table.setEditable(true);

        colSel.setEditable(true);
        colSel.setSortable(false);   // optional, but nice for a selection column
        colSel.setReorderable(false); // optional
        table.getColumns().addAll(colSel, colName, colType);

        selectAllBtn.setOnAction(e -> rows.forEach(r -> r.selectedProperty().set(true)));
        selectNoneBtn.setOnAction(e -> rows.forEach(r -> r.selectedProperty().set(false)));

        // --- Layout ---
        GridPane controls = new GridPane();
        controls.setHgap(10);
        controls.setVgap(8);

        int r = 0;
        controls.add(new Label("Seeds (comma-separated)"), 0, r);
        controls.add(seedsField, 1, r++);

        controls.add(new Label("City counts (comma-separated)"), 0, r);
        controls.add(cityCountsField, 1, r++);

        controls.add(new Label("Aligned points"), 0, r);
        controls.add(alignedPointsField, 1, r++);

        controls.add(new Label("Threads"), 0, r);
        controls.add(threadsField, 1, r++);

        controls.add(new Label("Out dir"), 0, r);
        controls.add(outDirField, 1, r++);

        HBox buttons = new HBox(10, selectAllBtn, selectNoneBtn, runBtn, openPlotsBtn);
        VBox left = new VBox(12, new Label("Runners"), table);
        VBox right = new VBox(12, new Label("Batch settings"), controls, buttons, new Label("Progress"), progress);

        left.setPrefWidth(520);

        SplitPane split = new SplitPane(left, paramEditorContainer, right);
        split.setDividerPositions(0.5, 0.75);

        BorderPane root = new BorderPane();
        root.setPadding(new Insets(12));
        root.setCenter(split);

        VBox bottom = new VBox(8, new Label("Log"), log);
        bottom.setPadding(new Insets(12, 0, 0, 0));
        root.setBottom(bottom);

        // --- Run action ---
        runBtn.setOnAction(e -> {
        	List<BenchAllMain2.Run> selectedBaseRuns = rows.stream()
        	        .filter(RunnerRow::isSelected)
        	        .map(rr -> {
        	            RunnerSchema s = rr.run;
        	            ParamState st = paramStateBySchemaId.get(s.id());
        	            String[] args = s.apply(st.values); // st.values may be empty -> defaults
        	            return new BenchAllMain2.Run(
        	                    s.displayName(),
        	                    s.mainClass(),
        	                    s.isEpoch(),
        	                    args
        	            );
        	        })
        	        .collect(Collectors.toList());

            if (selectedBaseRuns.isEmpty()) {
                append(log, "No runners selected.\n");
                return;
            }

            BenchAllMain2.ExperimentPlan plan = new BenchAllMain2.ExperimentPlan();
            plan.seeds = parseLongList(seedsField.getText(), List.of(42L));
            plan.cityCounts = parseIntList(cityCountsField.getText(), List.of(BenchAllMain2.N));
            plan.alignedPoints = parseInt(alignedPointsField.getText(), BenchAllMain2.ITERS);
            plan.threads = parseInt(threadsField.getText(), plan.threads);

            Path outDir = Paths.get(outDirField.getText().trim().isEmpty() ? "bench_out" : outDirField.getText().trim());

            // background task so UI stays responsive
            Task<Path> task = new Task<Path>() {
                @Override
                protected Path call() throws Exception {
                    updateProgress(0, 1);
                    appendFx(log, "Expanding run matrix...\n");

                    List<BenchAllMain2.Run> expanded = BenchAllMain2.expandRunsForPlan(selectedBaseRuns, plan);
                    appendFx(log, "Expanded to " + expanded.size() + " runs.\n");

                    // Optional: progress approximation (each run counts equally)
                    int total = expanded.size();
                    int[] done = {0};

                    // A tiny progress hook: BenchAllMain2 will accept a callback
                    BenchAllMain2.ProgressCallback cb = (name) -> {
                        done[0]++;
                        updateProgress(done[0], total);
                        appendFx(log, "Finished: " + name + " (" + done[0] + "/" + total + ")\n");
                    };

                    appendFx(log, "Running batch (parallel=" + plan.threads + " threads)...\n");

                    Path plots = BenchAllMain2.runBatch(expanded, plan, outDir, cb, (s) -> appendFx(log, s));

                    appendFx(log, "DONE. plots.html: " + plots.toAbsolutePath() + "\n");
                    return plots;
                }
            };

            progress.progressProperty().bind(task.progressProperty());
            runBtn.setDisable(true);
            openPlotsBtn.setDisable(true);

            task.setOnSucceeded(ev -> {
                runBtn.setDisable(false);
                openPlotsBtn.setDisable(false);

                Path plots = task.getValue();
                openPlotsBtn.setOnAction(ae -> openInBrowser(plots));
            });

            task.setOnFailed(ev -> {
                runBtn.setDisable(false);
                progress.progressProperty().unbind();
                progress.setProgress(0);

                Throwable ex = task.getException();
                append(log, "\nERROR: " + (ex == null ? "(unknown)" : ex.toString()) + "\n");
            });

            Thread t = new Thread(task, "bench-batch-task");
            t.setDaemon(true);
            t.start();
        });

        Scene scene = new Scene(root, 1100, 720);
        // 25002500 Dark research theme 25002500250025002500250025002500250025002500250025002500250025002500250025002500250025002500250025002500250025002500250025002500250025002500
        var cssRes = BenchAllFxAppCSS.class.getResource("/MM.css");
        if (cssRes != null) {
            scene.getStylesheets().add(cssRes.toExternalForm());
        } else {
            var cssPath = java.nio.file.Path.of("MM.css").toAbsolutePath();
            if (java.nio.file.Files.exists(cssPath))
                scene.getStylesheets().add(cssPath.toUri().toString());
        }
        stage.setTitle("BenchAllMain2 — Batch Runner UI");
        stage.setScene(scene);
        stage.show();
    }

    private static void append(TextArea ta, String s) { ta.appendText(s); }

    private static void appendFx(TextArea ta, String s) {
        Platform.runLater(() -> ta.appendText(s));
    }

    private static List<Long> parseLongList(String text, List<Long> def) {
        try {
            String t = text == null ? "" : text.trim();
            if (t.isEmpty()) return def;
            String[] parts = t.split("[,\\s]+");
            List<Long> out = new ArrayList<>();
            for (String p : parts) if (!p.isBlank()) out.add(Long.parseLong(p.trim()));
            return out.isEmpty() ? def : out;
        } catch (Exception e) {
            return def;
        }
    }

    private static List<Integer> parseIntList(String text, List<Integer> def) {
        try {
            String t = text == null ? "" : text.trim();
            if (t.isEmpty()) return def;
            String[] parts = t.split("[,\\s]+");
            List<Integer> out = new ArrayList<>();
            for (String p : parts) if (!p.isBlank()) out.add(Integer.parseInt(p.trim()));
            return out.isEmpty() ? def : out;
        } catch (Exception e) {
            return def;
        }
    }

    private static int parseInt(String text, int def) {
        try { return Integer.parseInt(text.trim()); }
        catch (Exception e) { return def; }
    }

    private static void openInBrowser(Path html) {
        try {
            if (Desktop.isDesktopSupported()) {
                Desktop.getDesktop().browse(html.toUri());
            }
        } catch (Exception ignored) { }
    }
    private static class ParamState {
        final RunnerSchema schema;
        final java.util.Map<String, Object> values = new java.util.HashMap<>();
        ParamState(RunnerSchema s) { this.schema = s; }
    }

    private static javafx.scene.Node buildParamEditor(ParamState st) {
        javafx.scene.layout.GridPane gp = new javafx.scene.layout.GridPane();
        gp.setHgap(10); gp.setVgap(8);

        int row = 0;
        for (RunnerSchema.Param<?> p : st.schema.params()) {
            gp.add(new javafx.scene.control.Label(p.label), 0, row);

            if (p instanceof RunnerSchema.IntParam ip) {
                var tf = new javafx.scene.control.TextField(String.valueOf(ip.defaultValue));
                tf.textProperty().addListener((obs, ov, nv) -> {
                    try { st.values.put(ip.key, Integer.parseInt(nv.trim())); } catch (Exception ignored) {}
                });
                gp.add(tf, 1, row);

            } else if (p instanceof RunnerSchema.DoubleParam dp) {
                var tf = new javafx.scene.control.TextField(String.valueOf(dp.defaultValue));
                tf.textProperty().addListener((obs, ov, nv) -> {
                    try { st.values.put(dp.key, Double.parseDouble(nv.trim())); } catch (Exception ignored) {}
                });
                gp.add(tf, 1, row);

            } else if (p instanceof RunnerSchema.BoolParam bp) {
                var cb = new javafx.scene.control.CheckBox();
                cb.setSelected(bp.defaultValue);
                cb.selectedProperty().addListener((obs, ov, nv) -> st.values.put(bp.key, nv));
                gp.add(cb, 1, row);

            } else if (p instanceof RunnerSchema.ChoiceParam cp) {
                var combo = new javafx.scene.control.ComboBox<String>(javafx.collections.FXCollections.observableArrayList(cp.choices));
                combo.setValue(cp.defaultValue);
                combo.valueProperty().addListener((obs, ov, nv) -> st.values.put(cp.key, nv));
                gp.add(combo, 1, row);
            }
            row++;
        }
        return gp;
    }
    public static void main(String[] args) {
        launch(args);
    }
}