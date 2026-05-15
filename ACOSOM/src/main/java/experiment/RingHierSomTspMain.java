package experiment;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.text.SimpleDateFormat;
import java.util.*;

/**
 * RingHierSomTspMain
 *
 * Writes data compatible with:
 *  - ACO_visualizer.html: expects index.json, <run>/metadata.json, <run>/summary.json, <run>/snapshots/snapshot_00000.json...
 *  - BenchAllMain2: parses stdout with:
 *      [epoch N] ... L~(01)=X
 *      FINAL best length: X
 *
 * Snapshot schema fields used by ACO_visualizer:
 *  - iteration (number)
 *  - best_length (number)
 *  - avg_length (number)
 *  - best_tour (int[])
 *  - epoch_series (optional; object-of-series OR {x:[],y:[]} etc.)
 *
 * Pheromone is optional. This runner omits it (visualizer handles “none”).
 */
public class RingHierSomTspMain {

    // -----------------------------
    // CLI config
    // -----------------------------
    static final class Cfg {
        Path csv = Paths.get("cities.csv");      // expected header x,y
        int ringNodes = 800;                     // neurons in ring SOM
        int epochs = 60000;
        double lr0 = 0.8, lr1 = 0.05;
        double sigma0 = 12.0, sigmaMin = 0.7;    // sigma in neuron units (like your SOM runner args)
        long seed = 42;

        // Level-2 “rearrange ring topology”
        int metaIters = 800;
        int candidatesPerIter = 60;
        int blockMin = 3;
        int blockMax = 40;
        long metaSeed = 123;

        // snapshot cadence
        int snapEveryEpoch = 200;    // snapshot interval during L1
        int snapEveryMeta = 10;      // snapshot interval during L2

        Path vizDir = Paths.get("viz_data", "ringHier"); // this is the “RUN_ID” folder in ACO_visualizer
        String label = "Ring Hier SOM";
        boolean updateIndexJson = true; // write/update viz_data/index.json entry
    }

    public static void main(String[] args) throws Exception {
        Cfg cfg = parseArgs(args);

        List<double[]> cities = loadCities(cfg.csv);
        if (cities.isEmpty()) throw new IllegalArgumentException("No cities loaded from: " + cfg.csv.toAbsolutePath());

        // Prepare viz folders
        Files.createDirectories(cfg.vizDir);
        Path snapsDir = cfg.vizDir.resolve("snapshots");
        Files.createDirectories(snapsDir);

        if (cfg.updateIndexJson) {
            // index.json is typically at viz_data/index.json (your repo shows one). :contentReference[oaicite:3]{index=3}
            Path indexPath = cfg.vizDir.getParent().resolve("index.json");
            upsertIndexJson(indexPath, cfg.vizDir.getFileName().toString(), cfg.label);
        }

        writeMetadataJson(cfg.vizDir.resolve("metadata.json"), cfg, cities);

        // -----------------------------
        // Level 1: Ring SOM ordering
        // -----------------------------
        RingSOM ring = new RingSOM(cfg.ringNodes, 2, cfg.seed);
        ring.initFromCities(cities);

        List<Integer> traceX = new ArrayList<>();
        List<Double> traceY = new ArrayList<>();

        int snapshotIndex = 0;

        for (int e = 0; e < cfg.epochs; e++) {
            double t = (cfg.epochs <= 1) ? 1.0 : (e / (double)(cfg.epochs - 1));
            double lr = lerp(cfg.lr0, cfg.lr1, t);
            double sigma = lerp(cfg.sigma0, cfg.sigmaMin, t);

            ring.trainOneEpoch(cities, lr, sigma);

            // Extract tour from BMU ordering
            int[] tour = ring.extractPermutation(cities);
            double len = tourLength(cities, tour);

            // stdout compatible with BenchAllMain2 EPOCH_P :contentReference[oaicite:4]{index=4}
            if (e % 200 == 0 || e == cfg.epochs - 1) {
                System.out.printf(Locale.US, "[epoch %d] L~(01)=%.6f%n", e, len);
            }

            // keep trace for visualizer “lower runner plot”
            if (e % cfg.snapEveryEpoch == 0 || e == cfg.epochs - 1) {
                traceX.add(e);
                traceY.add(len);

                writeSnapshot(snapsDir.resolve(snapshotName(snapshotIndex)),
                        e,
                        len,
                        len,   // avg_length (we don’t have population avg; keep consistent)
                        tour,
                        buildEpochSeries("RingSOM L~", traceX, traceY));

                snapshotIndex++;
            }
        }

        // Start from last L1 tour
        int[] tour1 = ring.extractPermutation(cities);

        // -----------------------------
        // Level 2: “topology of topology” reordering
        // -----------------------------
        MetaReorder meta = new MetaReorder(cfg.metaSeed);
        int[] bestTour = Arrays.copyOf(tour1, tour1.length);
        double bestLen = tourLength(cities, bestTour);

        for (int it = 0; it < cfg.metaIters; it++) {
            Move mv = meta.bestMove(cities, bestTour, cfg.blockMin, cfg.blockMax, cfg.candidatesPerIter);
            if (mv == null) continue;

            int[] cand = meta.apply(bestTour, mv);
            double candLen = tourLength(cities, cand);

            if (candLen < bestLen) {
                bestTour = cand;
                bestLen = candLen;
            }

            // Optionally snapshot L2 progress into the same timeline
            if (it % cfg.snapEveryMeta == 0 || it == cfg.metaIters - 1) {
                // we keep epoch_series as the same L1 trace (stable), but you can also add meta trace if you want
                writeSnapshot(snapsDir.resolve(snapshotName(snapshotIndex)),
                        cfg.epochs + it,
                        bestLen,
                        bestLen,
                        bestTour,
                        buildEpochSeries("RingSOM L~", traceX, traceY));
                snapshotIndex++;
            }
        }

        // stdout compatible with BenchAllMain2 FINAL1 :contentReference[oaicite:5]{index=5}
        System.out.printf(Locale.US, "FINAL best length: %.6f%n", bestLen);

        // summary.json expected by visualizer :contentReference[oaicite:6]{index=6}
        writeSummaryJson(cfg.vizDir.resolve("summary.json"), snapshotIndex, false);
    }

    // ============================================================
    // Viz-data writers (ACO_visualizer contract)
    // ============================================================

    static void writeMetadataJson(Path path, Cfg cfg, List<double[]> cities) throws IOException {
        StringBuilder sb = new StringBuilder();
        sb.append("{\n");
        sb.append("  \"created\": ").append(q(isoNow())).append(",\n");
        sb.append("  \"run_id\": ").append(q(cfg.vizDir.getFileName().toString())).append(",\n");
        sb.append("  \"label\": ").append(q(cfg.label)).append(",\n");
        sb.append("  \"config\": {\n");
        sb.append("    \"ringNodes\": ").append(cfg.ringNodes).append(",\n");
        sb.append("    \"epochs\": ").append(cfg.epochs).append(",\n");
        sb.append("    \"lr0\": ").append(fmt(cfg.lr0)).append(",\n");
        sb.append("    \"lr1\": ").append(fmt(cfg.lr1)).append(",\n");
        sb.append("    \"sigma0\": ").append(fmt(cfg.sigma0)).append(",\n");
        sb.append("    \"sigmaMin\": ").append(fmt(cfg.sigmaMin)).append(",\n");
        sb.append("    \"seed\": ").append(cfg.seed).append(",\n");
        sb.append("    \"metaIters\": ").append(cfg.metaIters).append(",\n");
        sb.append("    \"metaSeed\": ").append(cfg.metaSeed).append("\n");
        sb.append("  },\n");
        sb.append("  \"cities\": [\n");
        for (int i = 0; i < cities.size(); i++) {
            double[] c = cities.get(i);
            sb.append("    [").append(fmt(c[0])).append(", ").append(fmt(c[1])).append("]");
            sb.append(i + 1 < cities.size() ? ",\n" : "\n");
        }
        sb.append("  ]\n");
        sb.append("}\n");
        Files.writeString(path, sb.toString(), StandardCharsets.UTF_8);
    }

    static void writeSummaryJson(Path path, int snapshotCount, boolean compressed) throws IOException {
        String json = "{\n" +
                "  \"snapshot_count\": " + snapshotCount + ",\n" +
                "  \"compressed\": " + (compressed ? "true" : "false") + "\n" +
                "}\n";
        Files.writeString(path, json, StandardCharsets.UTF_8);
    }

    static void writeSnapshot(Path path,
                              int iteration,
                              double bestLength,
                              double avgLength,
                              int[] bestTour,
                              String epochSeriesJson) throws IOException {

        StringBuilder sb = new StringBuilder();
        sb.append("{\n");
        sb.append("  \"iteration\": ").append(iteration).append(",\n");
        sb.append("  \"best_length\": ").append(fmt(bestLength)).append(",\n");
        sb.append("  \"avg_length\": ").append(fmt(avgLength)).append(",\n");
        sb.append("  \"best_tour\": ").append(intArray(bestTour)).append(",\n");
        // Optional: epoch trace for lower plot (ACO_visualizer extracts epoch_series) :contentReference[oaicite:7]{index=7}
        sb.append("  \"epoch_series\": ").append(epochSeriesJson).append("\n");
        sb.append("}\n");

        Files.writeString(path, sb.toString(), StandardCharsets.UTF_8);
    }

    static String buildEpochSeries(String name, List<Integer> xs, List<Double> ys) {
        // Format accepted by renderEpochTrace(): object-of-series: { name: {x:[...], y:[...]} } :contentReference[oaicite:8]{index=8}
        StringBuilder sb = new StringBuilder();
        sb.append("{\n");
        sb.append("    ").append(q(name)).append(": { \"x\": ").append(intList(xs)).append(", \"y\": ").append(doubleList(ys)).append(" }\n");
        sb.append("  }");
        return sb.toString();
    }

    static String snapshotName(int idx) {
        return "snapshot_" + String.format(Locale.US, "%05d", idx) + ".json";
    }

    // ============================================================
    // Index.json updater (viz_data/index.json)
    // ============================================================

    static void upsertIndexJson(Path indexPath, String runId, String label) throws IOException {
        // Minimal, safe updater:
        //  - if index.json missing: create with single run
        //  - if present: if runId exists, leave it; else append
        if (!Files.exists(indexPath)) {
            String json = "{\n  \"runs\": [\n    { \"id\": " + q(runId) + ", \"label\": " + q(label) + " }\n  ]\n}\n";
            Files.createDirectories(indexPath.getParent());
            Files.writeString(indexPath, json, StandardCharsets.UTF_8);
            return;
        }

        String text = Files.readString(indexPath, StandardCharsets.UTF_8);
        if (text.contains("\"id\"") && text.contains("\"" + runId + "\"")) {
            return; // already listed
        }

        // naive append: insert before last closing ] of runs array
        int runsIdx = text.indexOf("\"runs\"");
        int closeArr = text.lastIndexOf("]");
        if (runsIdx < 0 || closeArr < 0) {
            // fallback: overwrite with fresh structure
            String json = "{\n  \"runs\": [\n    { \"id\": " + q(runId) + ", \"label\": " + q(label) + " }\n  ]\n}\n";
            Files.writeString(indexPath, json, StandardCharsets.UTF_8);
            return;
        }

        // determine if array already has entries
        boolean hasEntry = text.substring(runsIdx, closeArr).contains("{");
        String insert = (hasEntry ? ",\n    " : "\n    ") + "{ \"id\": " + q(runId) + ", \"label\": " + q(label) + " }\n";
        String updated = text.substring(0, closeArr) + insert + text.substring(closeArr);
        Files.writeString(indexPath, updated, StandardCharsets.UTF_8);
    }

    // ============================================================
    // Level-1 Ring SOM
    // ============================================================

    static final class RingSOM {
        final int m;
        final int dim;
        final double[][] w;
        final Random rnd;

        RingSOM(int m, int dim, long seed) {
            this.m = m;
            this.dim = dim;
            this.w = new double[m][dim];
            this.rnd = new Random(seed);
        }

        void initFromCities(List<double[]> cities) {
            for (int i = 0; i < m; i++) {
                double[] c = cities.get(rnd.nextInt(cities.size()));
                w[i][0] = c[0] + 1e-3 * rnd.nextGaussian();
                w[i][1] = c[1] + 1e-3 * rnd.nextGaussian();
            }
        }

        void trainOneEpoch(List<double[]> cities, double lr, double sigma) {
            // sigma in neuron units (not fraction), so we can match your SOM arg semantics
            double inv2s2 = 1.0 / (2.0 * Math.max(1e-9, sigma * sigma));

            // shuffle indices for stable deterministic training
            int n = cities.size();
            int[] order = new int[n];
            for (int i = 0; i < n; i++) order[i] = i;
            for (int i = n - 1; i > 0; i--) {
                int j = rnd.nextInt(i + 1);
                int tmp = order[i]; order[i] = order[j]; order[j] = tmp;
            }

            for (int k = 0; k < n; k++) {
                double[] x = cities.get(order[k]);
                int bmu = argmin(x);

                for (int i = 0; i < m; i++) {
                    int d = circDist(i, bmu, m);
                    double h = Math.exp(-(d * d) * inv2s2);
                    double step = lr * h;
                    if (step < 1e-12) continue;

                    w[i][0] += step * (x[0] - w[i][0]);
                    w[i][1] += step * (x[1] - w[i][1]);
                }
            }
        }

        int[] extractPermutation(List<double[]> cities) {
            // Assign each city to BMU index, then sort by BMU index (ties by distance)
            class A { int city; int neuron; double d2; A(int c,int n,double d2){this.city=c;this.neuron=n;this.d2=d2;} }
            A[] as = new A[cities.size()];
            for (int i = 0; i < cities.size(); i++) {
                double[] x = cities.get(i);
                int b = argmin(x);
                double d2 = sqDist(w[b], x);
                as[i] = new A(i, b, d2);
            }
            Arrays.sort(as, Comparator.comparingInt((A a)->a.neuron).thenComparingDouble(a->a.d2));
            int[] perm = new int[as.length];
            for (int i = 0; i < as.length; i++) perm[i] = as[i].city;
            return perm;
        }

        int argmin(double[] x) {
            int best = 0;
            double bestD = Double.POSITIVE_INFINITY;
            for (int i = 0; i < m; i++) {
                double d = sqDist(w[i], x);
                if (d < bestD) { bestD = d; best = i; }
            }
            return best;
        }
    }

    // ============================================================
    // Level-2 Meta reorder (“rearrange the ring topology”)
    // ============================================================

    static final class Move {
        final String type; // CUT_INSERT or REVERSE
        final int a, b, k;
        Move(String type, int a, int b, int k) { this.type = type; this.a = a; this.b = b; this.k = k; }
    }

    static final class MetaReorder {
        final Random rnd;
        MetaReorder(long seed) { this.rnd = new Random(seed); }

        Move bestMove(List<double[]> cities, int[] tour, int blockMin, int blockMax, int candidates) {
            double base = tourLength(cities, tour);
            Move best = null;
            double bestLen = base;

            int n = tour.length;
            for (int c = 0; c < candidates; c++) {
                int size = blockMin + rnd.nextInt(Math.max(1, blockMax - blockMin + 1));
                size = Math.min(size, Math.max(2, n - 1));

                int a = rnd.nextInt(n);
                int b = (a + size - 1) % n;

                boolean rev = rnd.nextBoolean();
                Move mv;
                if (rev) mv = new Move("REVERSE", a, b, -1);
                else mv = new Move("CUT_INSERT", a, b, rnd.nextInt(n));

                int[] cand = apply(tour, mv);
                double len = tourLength(cities, cand);
                if (len < bestLen) {
                    bestLen = len;
                    best = mv;
                }
            }
            return best;
        }

        int[] apply(int[] tour, Move mv) {
            int n = tour.length;

            // Build block index list in circular space
            List<Integer> idx = new ArrayList<>();
            int i = mv.a;
            while (true) {
                idx.add(i);
                if (i == mv.b) break;
                i = (i + 1) % n;
                if (idx.size() > n) break;
            }

            boolean[] in = new boolean[n];
            for (int k : idx) in[k] = true;

            List<Integer> block = new ArrayList<>(idx.size());
            for (int k : idx) block.add(tour[k]);

            if ("REVERSE".equals(mv.type)) Collections.reverse(block);

            List<Integer> rest = new ArrayList<>(n - block.size());
            for (int k = 0; k < n; k++) if (!in[k]) rest.add(tour[k]);

            if ("REVERSE".equals(mv.type)) {
                // Put reversed block back into original positions
                int[] out = new int[n];
                int rp = 0, bp = 0;
                for (int pos = 0; pos < n; pos++) {
                    if (in[pos]) out[pos] = block.get(bp++);
                    else out[pos] = rest.get(rp++);
                }
                return out;
            }

            // CUT_INSERT: insert block at position k in the remaining ring (linearized)
            int ins = Math.floorMod(mv.k, rest.size() + 1);
            List<Integer> outL = new ArrayList<>(n);
            outL.addAll(rest.subList(0, ins));
            outL.addAll(block);
            outL.addAll(rest.subList(ins, rest.size()));
            int[] out = new int[n];
            for (int t = 0; t < n; t++) out[t] = outL.get(t);
            return out;
        }
    }

    // ============================================================
    // City I/O + metrics
    // ============================================================

    static List<double[]> loadCities(Path csv) throws IOException {
        List<double[]> out = new ArrayList<>();
        List<String> lines = Files.readAllLines(csv, StandardCharsets.UTF_8);
        for (String line : lines) {
            line = line.trim();
            if (line.isEmpty()) continue;
            if (line.toLowerCase(Locale.ROOT).startsWith("x")) continue; // header x,y
            String[] p = line.split(",");
            if (p.length < 2) continue;
            double x = Double.parseDouble(p[0].trim());
            double y = Double.parseDouble(p[1].trim());
            out.add(new double[]{x, y});
        }
        return out;
    }

    static double tourLength(List<double[]> cities, int[] tour) {
        double s = 0.0;
        for (int i = 0; i < tour.length; i++) {
            double[] a = cities.get(tour[i]);
            double[] b = cities.get(tour[(i + 1) % tour.length]);
            double dx = a[0] - b[0], dy = a[1] - b[1];
            s += Math.sqrt(dx*dx + dy*dy);
        }
        return s;
    }

    static int circDist(int i, int j, int m) {
        int d = Math.abs(i - j);
        return Math.min(d, m - d);
    }

    static double sqDist(double[] a, double[] b) {
        double dx = a[0] - b[0], dy = a[1] - b[1];
        return dx*dx + dy*dy;
    }

    // ============================================================
    // CLI + JSON helpers
    // ============================================================

    static Cfg parseArgs(String[] args) {
        Cfg c = new Cfg();
        for (int i = 0; i < args.length; i++) {
            String a = args[i];
            switch (a) {
                case "--csv": c.csv = Paths.get(args[++i]); break;
                case "--neurons":
                case "--ringNodes": c.ringNodes = Integer.parseInt(args[++i]); break;
                case "--epochs": c.epochs = Integer.parseInt(args[++i]); break;
                case "--lr0": c.lr0 = Double.parseDouble(args[++i]); break;
                case "--lr1": c.lr1 = Double.parseDouble(args[++i]); break;
                case "--sigma0": c.sigma0 = Double.parseDouble(args[++i]); break;
                case "--sigmaMin": c.sigmaMin = Double.parseDouble(args[++i]); break;
                case "--seed": c.seed = Long.parseLong(args[++i]); break;

                case "--metaIters": c.metaIters = Integer.parseInt(args[++i]); break;
                case "--metaSeed": c.metaSeed = Long.parseLong(args[++i]); break;
                case "--candidates": c.candidatesPerIter = Integer.parseInt(args[++i]); break;
                case "--blockMin": c.blockMin = Integer.parseInt(args[++i]); break;
                case "--blockMax": c.blockMax = Integer.parseInt(args[++i]); break;

                case "--snapEveryEpoch": c.snapEveryEpoch = Integer.parseInt(args[++i]); break;
                case "--snapEveryMeta": c.snapEveryMeta = Integer.parseInt(args[++i]); break;

                case "--vizDir": c.vizDir = Paths.get(args[++i]); break;
                case "--label": c.label = args[++i]; break;
                case "--noIndex": c.updateIndexJson = false; break;
                default: /* ignore */ break;
            }
        }
        return c;
    }

    static double lerp(double a, double b, double t) { return a + (b - a) * t; }

    static String q(String s) {
        return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }

    static String fmt(double x) {
        return String.format(Locale.US, "%.6f", x);
    }

    static String isoNow() {
        return new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'").format(new Date());
    }

    static String intArray(int[] xs) {
        StringBuilder sb = new StringBuilder();
        sb.append("[");
        for (int i = 0; i < xs.length; i++) {
            if (i > 0) sb.append(",");
            sb.append(xs[i]);
        }
        sb.append("]");
        return sb.toString();
    }

    static String intList(List<Integer> xs) {
        StringBuilder sb = new StringBuilder();
        sb.append("[");
        for (int i = 0; i < xs.size(); i++) {
            if (i > 0) sb.append(",");
            sb.append(xs.get(i));
        }
        sb.append("]");
        return sb.toString();
    }

    static String doubleList(List<Double> xs) {
        StringBuilder sb = new StringBuilder();
        sb.append("[");
        for (int i = 0; i < xs.size(); i++) {
            if (i > 0) sb.append(",");
            sb.append(fmt(xs.get(i)));
        }
        sb.append("]");
        return sb.toString();
    }
}