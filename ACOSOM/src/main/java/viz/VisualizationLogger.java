package viz;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.GZIPOutputStream;

/**
 * VisualizationLogger - Captures algorithm state for playback visualization.
 *
 * IMPORTANT FIX:
 *  - Previous version attempted to read/merge metadata.json via parseJsonObject(),
 *    but parseJsonObject() returned an empty map, so later metadata writes
 *    overwrote earlier keys (e.g., cities disappeared after logConfig()).
 *  - This version keeps metadata in memory and rewrites metadata.json each time.
 */
public class VisualizationLogger {

    private final String outputDir;
    private final int snapshotEvery;
    private final boolean compress;
    private int snapshotCount = 0;

    private final Map<String, Object> metadata = new LinkedHashMap<>();

    private StringBuilder currentSnapshot = null;
    private boolean inSnapshot = false;

    public VisualizationLogger(String outputDir, int snapshotEvery, boolean compress) {
        this.outputDir = outputDir;
        this.snapshotEvery = Math.max(1, snapshotEvery);
        this.compress = compress;

        try {
            Files.createDirectories(Paths.get(outputDir));
            Files.createDirectories(Paths.get(outputDir, "snapshots"));
        } catch (IOException e) {
            throw new RuntimeException("Failed to create viz output directory", e);
        }
    }

    public VisualizationLogger(String outputDir, int snapshotEvery) {
        this(outputDir, snapshotEvery, true);
    }

    // ============ Metadata (algorithm config, cities, etc.) ============

    public void logMetadata(String key, Object value) {
        metadata.put(key, value);
        Path metaPath = Paths.get(outputDir, "metadata.json");
        writeJsonFile(metaPath, metadata);
    }

    public void logCities(double[][] cities) {
        logMetadata("cities", cities);
    }

    public void logConfig(Map<String, Object> config) {
        logMetadata("config", config);
    }

    // ============ Snapshot Building ============

    public void startSnapshot(int iteration) {
        if (iteration % snapshotEvery != 0) {
            inSnapshot = false;
            return;
        }

        inSnapshot = true;
        currentSnapshot = new StringBuilder();
        currentSnapshot.append("{\n");
        currentSnapshot.append("  \"iteration\": ").append(iteration).append(",\n");
        currentSnapshot.append("  \"timestamp\": ").append(System.currentTimeMillis()).append(",\n");
    }

    public void add(String key, Object value) {
        if (!inSnapshot) return;
        currentSnapshot.append("  \"").append(key).append("\": ");
        appendJson(currentSnapshot, value);
        currentSnapshot.append(",\n");
    }

    /**
     * Sparse pheromone: stores edges above threshold as [i,j,scaledTauInt]
     * under key "pheromone_sparse". This matches your HTML visualizer expectations. :contentReference[oaicite:6]{index=6}
     */
    public void addPheromone(double[][] tau, double threshold) {
        if (!inSnapshot) return;

        List<int[]> edges = new ArrayList<>();
        for (int i = 0; i < tau.length; i++) {
            for (int j = i + 1; j < tau[i].length; j++) {
                if (tau[i][j] >= threshold) {
                    edges.add(new int[]{i, j, (int) (tau[i][j] * 1000)});
                }
            }
        }
        add("pheromone_edges", edges);
    }

    public void addPheromoneMatrix(double[][] tau) {
        if (!inSnapshot) return;
        add("pheromone", tau);
    }

    public void addBestTour(int[] tour, double length) {
        if (!inSnapshot) return;
        add("best_tour", tour);
        add("best_length", length);
    }

    public void addStats(double bestLen, double avgLen) {
        if (!inSnapshot) return;
        add("best_length", bestLen);
        add("avg_length", avgLen);
    }

    public void endSnapshot() {
        if (!inSnapshot) return;

        // Remove trailing comma
        if (currentSnapshot.length() >= 2 && currentSnapshot.charAt(currentSnapshot.length() - 2) == ',') {
            currentSnapshot.setLength(currentSnapshot.length() - 2);
            currentSnapshot.append("\n");
        }

        currentSnapshot.append("}\n");

        String filename = String.format("snapshot_%05d.json", snapshotCount++);
        Path path = Paths.get(outputDir, "snapshots", filename);

        try {
            if (compress) {
                try (GZIPOutputStream gzip = new GZIPOutputStream(new FileOutputStream(path + ".gz"))) {
                    gzip.write(currentSnapshot.toString().getBytes(StandardCharsets.UTF_8));
                }
            } else {
                Files.writeString(path, currentSnapshot.toString(), StandardCharsets.UTF_8);
            }
        } catch (IOException e) {
            System.err.println("Failed to write snapshot: " + e.getMessage());
        }

        inSnapshot = false;
    }

    public void close() {
        // Write summary file
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("snapshot_count", snapshotCount);
        summary.put("compressed", compress);

        Path summaryPath = Paths.get(outputDir, "summary.json");
        writeJsonFile(summaryPath, summary);
    }

    // ============ JSON Helpers ============

    private void appendJson(StringBuilder sb, Object value) {
        if (value == null) {
            sb.append("null");
        } else if (value instanceof String) {
            sb.append("\"").append(escape((String) value)).append("\"");
        } else if (value instanceof Number || value instanceof Boolean) {
            sb.append(value);
        } else if (value instanceof int[]) {
            int[] arr = (int[]) value;
            sb.append("[");
            for (int i = 0; i < arr.length; i++) {
                if (i > 0) sb.append(",");
                sb.append(arr[i]);
            }
            sb.append("]");
        } else if (value instanceof int[][]) {
            int[][] arr = (int[][]) value;
            sb.append("[\n");
            for (int i = 0; i < arr.length; i++) {
                if (i > 0) sb.append(",\n");
                sb.append("    ");
                appendJson(sb, arr[i]);
            }
            sb.append("\n  ]");
        } else if (value instanceof double[]) {
            double[] arr = (double[]) value;
            sb.append("[");
            for (int i = 0; i < arr.length; i++) {
                if (i > 0) sb.append(",");
                sb.append(String.format(Locale.US, "%.6f", arr[i]));
            }
            sb.append("]");
        } else if (value instanceof double[][]) {
            double[][] arr = (double[][]) value;
            sb.append("[\n");
            for (int i = 0; i < arr.length; i++) {
                if (i > 0) sb.append(",\n");
                sb.append("    ");
                appendJson(sb, arr[i]);
            }
            sb.append("\n  ]");
        } else if (value instanceof List) {
            List<?> list = (List<?>) value;
            sb.append("[");
            for (int i = 0; i < list.size(); i++) {
                if (i > 0) sb.append(",");
                appendJson(sb, list.get(i));
            }
            sb.append("]");
        } else if (value instanceof Map) {
            @SuppressWarnings("unchecked")
            Map<String, Object> m = (Map<String, Object>) value;
            sb.append("{");
            boolean first = true;
            for (Map.Entry<String, Object> e : m.entrySet()) {
                if (!first) sb.append(",");
                first = false;
                sb.append("\"").append(escape(e.getKey())).append("\":");
                appendJson(sb, e.getValue());
            }
            sb.append("}");
        } else if (value instanceof int[]) {
            appendJson(sb, (int[]) value);
        } else if (value instanceof int[]) {
            appendJson(sb, (int[]) value);
        } else if (value instanceof int[]) {
            appendJson(sb, (int[]) value);
        } else if (value instanceof int[]) {
            appendJson(sb, (int[]) value);
        } else if (value instanceof int[]) {
            appendJson(sb, (int[]) value);
        } else if (value instanceof int[]) {
            appendJson(sb, (int[]) value);
        } else if (value instanceof int[]) {
            appendJson(sb, (int[]) value);
        } else {
            // Fallback: string
            sb.append("\"").append(escape(String.valueOf(value))).append("\"");
        }
    }

    private void writeJsonFile(Path path, Map<String, Object> obj) {
        StringBuilder sb = new StringBuilder();
        sb.append("{\n");
        int i = 0;
        for (Map.Entry<String, Object> e : obj.entrySet()) {
            sb.append("  \"").append(escape(e.getKey())).append("\": ");
            appendJson(sb, e.getValue());
            if (i++ < obj.size() - 1) sb.append(",");
            sb.append("\n");
        }
        sb.append("}\n");
        try {
            Files.writeString(path, sb.toString(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            System.err.println("Failed to write JSON file " + path + ": " + e.getMessage());
        }
    }

    private String escape(String s) {
        return s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\r", "\\r");
    }
}