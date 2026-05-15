package experiment;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.text.SimpleDateFormat;
import java.util.*;

/**
 * RingGridHierSomTspMain
 *
 * L1: Ring SOM (1D circular lattice) learns an ordering -> tour_1
 * L2: 2D Grid SOM (rectangular lattice) learns over "ring-topology" features per city,
 *     then produces a new tour by scanning the grid and concatenating cities by BMU cell -> tour_2
 *     (optionally followed by a light 2-opt pass to "figure out the path" / remove obvious crossings).
 *
 * Outputs are compatible with:
 *  - ACO_visualizer.html (index.json + <run>/metadata.json + <run>/summary.json + <run>/snapshots/*.json)
 *  - BenchAllMain2 stdout parsing:
 *      [epoch N] L~(01)=<float>
 *      FINAL best length: <float>
 */
public class RingGridHierSomTspMain {

    // -----------------------------
    // CLI config
    // -----------------------------
    static final class Cfg {
        // Input
        Path csv = Paths.get("cities.csv");      // expected header x,y OR raw x,y
        long seed = 42;

        // L1 Ring SOM
        int ringNodes = 800;
        int epochs = 60000;
        double lr0 = 0.8, lr1 = 0.05;
        double sigma0 = 12.0, sigmaMin = 0.7;
        int snapEveryEpoch = 200;

        // L2 Grid SOM
        int gridW = 16, gridH = 16;
        int gridEpochs = 4000;
        double gridLr0 = 0.6, gridLr1 = 0.05;
        double gridSigma0 = 6.0, gridSigmaMin = 0.8;

        // Hier rounds (train grid -> reorder -> 2opt)
        int hierRounds = 8;              // repeat L2 refinement rounds
        int snapEveryRound = 1;
        int twoOptPasses = 2;            // small number keeps it fast

        // Viz output
        Path vizDir = Paths.get("viz_data", "ringGridHier"); // run folder name
        String label = "Ring+Grid Hier SOM";
        boolean updateIndexJson = true;  // updates viz_data/index.json
    }

    // -----------------------------
    // Main
    // -----------------------------
    public static void main(String[] args) throws Exception {
        Cfg cfg = parseArgs(args);

        List<double[]> cities = loadCities(cfg.csv);
        if (cities.size() < 4) throw new IllegalArgumentException("Need >= 4 cities: " + cfg.csv.toAbsolutePath());

        // Prepare viz folders
        Files.createDirectories(cfg.vizDir);
        Path snapsDir = cfg.vizDir.resolve("snapshots");
        Files.createDirectories(snapsDir);

        if (cfg.updateIndexJson) {
            Path indexPath = cfg.vizDir.getParent().resolve("index.json");
            upsertIndexJson(indexPath, cfg.vizDir.getFileName().toString(), cfg.label);
        }
        writeMetadataJson(cfg.vizDir.resolve("metadata.json"), cfg, cities);

        // -----------------------------
        // L1: Ring SOM
        // -----------------------------
        RingSOM ring = new RingSOM(cfg.ringNodes, 2, cfg.seed);
        ring.initFromCities(cities);

        // Traces for viz
        List<Integer> l1x = new ArrayList<>();
        List<Double> l1y = new ArrayList<>();
        List<Integer> l2x = new ArrayList<>();
        List<Double> l2y = new ArrayList<>();

        int snapIdx = 0;

        for (int e = 0; e < cfg.epochs; e++) {
            double t = (cfg.epochs <= 1) ? 1.0 : (e / (double) (cfg.epochs - 1));
            double lr = lerp(cfg.lr0, cfg.lr1, t);
            double sigma = lerp(cfg.sigma0, cfg.sigmaMin, t);

            ring.trainOneEpoch(cities, lr, sigma);

            int[] tour = ring.extractPermutation(cities);
            double len = tourLength(cities, tour);

            // BenchAllMain2-friendly stdout
            if (e % 200 == 0 || e == cfg.epochs - 1) {
                System.out.printf(Locale.US, "[epoch %d] L~(01)=%.6f%n", e, len);
            }

            if (e % cfg.snapEveryEpoch == 0 || e == cfg.epochs - 1) {
                l1x.add(e);
                l1y.add(len);

                writeSnapshot(
                        snapsDir.resolve(snapshotName(snapIdx++)),
                        e,
                        len,
                        len,
                        tour,
                        buildEpochSeries2("RingSOM L~", l1x, l1y, "GridSOM L~", l2x, l2y)
                );
            }
        }

        int[] bestTour = ring.extractPermutation(cities);
        double bestLen = tourLength(cities, bestTour);

        // -----------------------------
        // L2: Grid SOM (NOT a ring)
        // Repeat: compute ring-topology features -> train grid -> reorder -> 2opt
        // -----------------------------
        GridSOM grid = new GridSOM(cfg.gridW, cfg.gridH, featureDim(), cfg.seed ^ 0x9E3779B97F4A7C15L);

        for (int r = 0; r < cfg.hierRounds; r++) {
            // Build “topology of topology” feature vectors per city based on current ring tour
            double[][] feats = buildCityTopologyFeatures(cities, bestTour);

            // Train 2D SOM grid on these features
            grid.train(feats, cfg.gridEpochs, cfg.gridLr0, cfg.gridLr1, cfg.gridSigma0, cfg.gridSigmaMin);

            // Assign each city (in tour order) to a BMU and create a new tour by scanning grid
            int[] reordered = reorderTourByGrid(grid, feats, bestTour, cfg.gridW, cfg.gridH);

            // “Figure out the paths”: apply small 2-opt cleanup to remove obvious crossings
            for (int p = 0; p < cfg.twoOptPasses; p++) {
                twoOptFirstImprovement(cities, reordered);
            }

            double len2 = tourLength(cities, reordered);
            if (len2 < bestLen) {
                bestTour = reordered;
                bestLen = len2;
            }

            // record L2 trace at “epochs + round”
            int step = cfg.epochs + r + 1;
            l2x.add(step);
            l2y.add(bestLen);

            if (r % cfg.snapEveryRound == 0 || r == cfg.hierRounds - 1) {
                writeSnapshot(
                        snapsDir.resolve(snapshotName(snapIdx++)),
                        step,
                        bestLen,
                        bestLen,
                        bestTour,
                        buildEpochSeries2("RingSOM L~", l1x, l1y, "GridSOM L~", l2x, l2y)
                );
            }
        }

        // Final stdout for BenchAllMain2
        System.out.printf(Locale.US, "FINAL best length: %.6f%n", bestLen);

        writeSummaryJson(cfg.vizDir.resolve("summary.json"), snapIdx, false);
    }

    // ============================================================
    // L1 Ring SOM
    // ============================================================
    static final class RingSOM {
        final int m, dim;
        final double[][] w;
        final Random rnd;

        RingSOM(int m, int dim, long seed) {
            this.m = m; this.dim = dim;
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
            double inv2s2 = 1.0 / (2.0 * Math.max(1e-9, sigma * sigma));
            int n = cities.size();

            int[] order = new int[n];
            for (int i = 0; i < n; i++) order[i] = i;
            for (int i = n - 1; i > 0; i--) {
                int j = rnd.nextInt(i + 1);
                int tmp = order[i]; order[i] = order[j]; order[j] = tmp;
            }

            for (int kk = 0; kk < n; kk++) {
                double[] x = cities.get(order[kk]);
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
            class A { int city; int neuron; double d2; A(int c,int n,double d2){this.city=c;this.neuron=n;this.d2=d2;} }
            A[] as = new A[cities.size()];
            for (int i = 0; i < cities.size(); i++) {
                double[] x = cities.get(i);
                int b = argmin(x);
                as[i] = new A(i, b, sqDist(w[b], x));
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
    // L2 Grid SOM (2D rectangular lattice)
    // ============================================================
    static final class GridSOM {
        final int w, h, dim;
        final double[][][] W; // [y][x][dim]
        final Random rnd;

        GridSOM(int w, int h, int dim, long seed) {
            this.w = w; this.h = h; this.dim = dim;
            this.W = new double[h][w][dim];
            this.rnd = new Random(seed);
        }

        void initFromData(double[][] data) {
            for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
                double[] v = data[rnd.nextInt(data.length)];
                System.arraycopy(v, 0, W[y][x], 0, dim);
            }
        }

        void train(double[][] data, int epochs, double lr0, double lr1, double sigma0, double sigma1) {
            initFromData(data);
            int n = data.length;

            int[] order = new int[n];
            for (int i = 0; i < n; i++) order[i] = i;

            for (int e = 0; e < epochs; e++) {
                double t = (epochs <= 1) ? 1.0 : (e / (double)(epochs - 1));
                double lr = lerp(lr0, lr1, t);
                double sigma = lerp(sigma0, sigma1, t);
                double inv2s2 = 1.0 / (2.0 * Math.max(1e-9, sigma * sigma));

                // shuffle
                for (int i = n - 1; i > 0; i--) {
                    int j = rnd.nextInt(i + 1);
                    int tmp = order[i]; order[i] = order[j]; order[j] = tmp;
                }

                for (int k = 0; k < n; k++) {
                    double[] x = data[order[k]];
                    int[] b = bmu(x);
                    int bx = b[0], by = b[1];

                    // Gaussian neighborhood over grid
                    for (int yy = 0; yy < h; yy++) for (int xx = 0; xx < w; xx++) {
                        double dx = xx - bx;
                        double dy = yy - by;
                        double d2 = dx*dx + dy*dy;
                        double hxy = Math.exp(-d2 * inv2s2);
                        double step = lr * hxy;
                        if (step < 1e-12) continue;

                        double[] ww = W[yy][xx];
                        for (int d = 0; d < dim; d++) {
                            ww[d] += step * (x[d] - ww[d]);
                        }
                    }
                }
            }
        }

        int[] bmu(double[] x) {
            int bestX = 0, bestY = 0;
            double bestD = Double.POSITIVE_INFINITY;
            for (int yy = 0; yy < h; yy++) for (int xx = 0; xx < w; xx++) {
                double d = sqDist(W[yy][xx], x);
                if (d < bestD) { bestD = d; bestX = xx; bestY = yy; }
            }
            return new int[]{bestX, bestY};
        }
    }

    // ============================================================
    // “Figure out the paths” pieces
    // ============================================================

    // Feature vector per city based on current ring tour topology
    // dim = 6: [x,y, lenPrev, lenNext, turnSin, turnCos] (already normalized later)
    static int featureDim() { return 6; }

    static double[][] buildCityTopologyFeatures(List<double[]> cities, int[] tour) {
        int n = tour.length;
        double[][] f = new double[n][featureDim()];

        // raw features
        for (int i = 0; i < n; i++) {
            int ci = tour[i];
            int cPrev = tour[(i - 1 + n) % n];
            int cNext = tour[(i + 1) % n];

            double[] P = cities.get(ci);
            double[] A = cities.get(cPrev);
            double[] B = cities.get(cNext);

            double lenPrev = dist(A, P);
            double lenNext = dist(P, B);

            // turn angle at P: vector v1 = P-A, v2 = B-P
            double v1x = P[0] - A[0], v1y = P[1] - A[1];
            double v2x = B[0] - P[0], v2y = B[1] - P[1];
            double n1 = Math.sqrt(v1x*v1x + v1y*v1y) + 1e-12;
            double n2 = Math.sqrt(v2x*v2x + v2y*v2y) + 1e-12;
            v1x /= n1; v1y /= n1;
            v2x /= n2; v2y /= n2;

            // angle via atan2(det, dot)
            double dot = v1x*v2x + v1y*v2y;
            double det = v1x*v2y - v1y*v2x;
            double ang = Math.atan2(det, dot);

            f[i][0] = P[0];
            f[i][1] = P[1];
            f[i][2] = lenPrev;
            f[i][3] = lenNext;
            f[i][4] = Math.sin(ang);
            f[i][5] = Math.cos(ang);
        }

        // z-score normalize each dimension (stable SOM training)
        zscoreColumnsInPlace(f);
        return f;
    }

    static int[] reorderTourByGrid(GridSOM grid, double[][] feats, int[] currentTour, int gridW, int gridH) {
        int n = currentTour.length;

        // Assign each tour-position (i) to BMU cell; store i for stable tie-breaks
        @SuppressWarnings("unchecked")
        ArrayList<Integer>[][] buckets = new ArrayList[gridH][gridW];
        for (int y = 0; y < gridH; y++) for (int x = 0; x < gridW; x++) buckets[y][x] = new ArrayList<>();

        for (int i = 0; i < n; i++) {
            int[] b = grid.bmu(feats[i]);
            buckets[b[1]][b[0]].add(i);
        }

        // Grid scan path: row-major (deterministic). You can swap to snake scan if you want.
        int[] out = new int[n];
        int p = 0;
        for (int y = 0; y < gridH; y++) {
            for (int x = 0; x < gridW; x++) {
                ArrayList<Integer> idxs = buckets[y][x];
                if (idxs.isEmpty()) continue;

                // Keep local continuity by ordering within cell by original ring index (i)
                idxs.sort(Comparator.naturalOrder());
                for (int i : idxs) {
                    out[p++] = currentTour[i];
                }
            }
        }

        // Safety: if some cells were empty, p should still be n. If not, fallback.
        if (p != n) {
            // Fallback: keep current tour
            return Arrays.copyOf(currentTour, n);
        }
        return out;
    }

    // Simple 2-opt first-improvement pass
    static void twoOptFirstImprovement(List<double[]> cities, int[] tour) {
        int n = tour.length;
        for (int i = 0; i < n - 1; i++) {
            int a = tour[i];
            int b = tour[(i + 1) % n];

            for (int k = i + 2; k < n - 1; k++) {
                int c = tour[k];
                int d = tour[(k + 1) % n];

                double before = dist(cities.get(a), cities.get(b)) + dist(cities.get(c), cities.get(d));
                double after  = dist(cities.get(a), cities.get(c)) + dist(cities.get(b), cities.get(d));

                if (after + 1e-12 < before) {
                    reverseSegment(tour, i + 1, k);
                    return; // first improvement only (fast)
                }
            }
        }
    }

    static void reverseSegment(int[] tour, int i, int k) {
        while (i < k) {
            int tmp = tour[i];
            tour[i] = tour[k];
            tour[k] = tmp;
            i++; k--;
        }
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
        sb.append("    \"gridW\": ").append(cfg.gridW).append(",\n");
        sb.append("    \"gridH\": ").append(cfg.gridH).append(",\n");
        sb.append("    \"gridEpochs\": ").append(cfg.gridEpochs).append(",\n");
        sb.append("    \"gridLr0\": ").append(fmt(cfg.gridLr0)).append(",\n");
        sb.append("    \"gridLr1\": ").append(fmt(cfg.gridLr1)).append(",\n");
        sb.append("    \"gridSigma0\": ").append(fmt(cfg.gridSigma0)).append(",\n");
        sb.append("    \"gridSigmaMin\": ").append(fmt(cfg.gridSigmaMin)).append(",\n");
        sb.append("    \"hierRounds\": ").append(cfg.hierRounds).append(",\n");
        sb.append("    \"twoOptPasses\": ").append(cfg.twoOptPasses).append(",\n");
        sb.append("    \"seed\": ").append(cfg.seed).append("\n");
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
        sb.append("  \"epoch_series\": ").append(epochSeriesJson).append("\n");
        sb.append("}\n");
        Files.writeString(path, sb.toString(), StandardCharsets.UTF_8);
    }

    static String buildEpochSeries2(String name1, List<Integer> x1, List<Double> y1,
                                    String name2, List<Integer> x2, List<Double> y2) {
        // object-of-series format: { "name": {x:[...],y:[...]} , ... }
        StringBuilder sb = new StringBuilder();
        sb.append("{\n");
        sb.append("    ").append(q(name1)).append(": { \"x\": ").append(intList(x1)).append(", \"y\": ").append(doubleList(y1)).append(" },\n");
        sb.append("    ").append(q(name2)).append(": { \"x\": ").append(intList(x2)).append(", \"y\": ").append(doubleList(y2)).append(" }\n");
        sb.append("  }");
        return sb.toString();
    }

    static String snapshotName(int idx) {
        return "snapshot_" + String.format(Locale.US, "%05d", idx) + ".json";
    }

    // index.json updater
    static void upsertIndexJson(Path indexPath, String runId, String label) throws IOException {
        if (!Files.exists(indexPath)) {
            String json = "{\n  \"runs\": [\n    { \"id\": " + q(runId) + ", \"label\": " + q(label) + " }\n  ]\n}\n";
            Files.createDirectories(indexPath.getParent());
            Files.writeString(indexPath, json, StandardCharsets.UTF_8);
            return;
        }
        String text = Files.readString(indexPath, StandardCharsets.UTF_8);
        if (text.contains("\"id\"") && text.contains("\"" + runId + "\"")) return;

        int closeArr = text.lastIndexOf("]");
        if (closeArr < 0) {
            String json = "{\n  \"runs\": [\n    { \"id\": " + q(runId) + ", \"label\": " + q(label) + " }\n  ]\n}\n";
            Files.writeString(indexPath, json, StandardCharsets.UTF_8);
            return;
        }
        boolean hasEntry = text.substring(0, closeArr).contains("{");
        String insert = (hasEntry ? ",\n    " : "\n    ") + "{ \"id\": " + q(runId) + ", \"label\": " + q(label) + " }\n";
        String updated = text.substring(0, closeArr) + insert + text.substring(closeArr);
        Files.writeString(indexPath, updated, StandardCharsets.UTF_8);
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
            String lower = line.toLowerCase(Locale.ROOT);
            if (lower.startsWith("x") || lower.startsWith("id")) continue;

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
            s += dist(a, b);
        }
        return s;
    }

    static double dist(double[] a, double[] b) {
        double dx = a[0] - b[0], dy = a[1] - b[1];
        return Math.sqrt(dx * dx + dy * dy);
    }

    static int circDist(int i, int j, int m) {
        int d = Math.abs(i - j);
        return Math.min(d, m - d);
    }

    static double sqDist(double[] a, double[] b) {
        double s = 0.0;
        for (int i = 0; i < a.length; i++) {
            double d = a[i] - b[i];
            s += d * d;
        }
        return s;
    }

    static void zscoreColumnsInPlace(double[][] data) {
        int n = data.length;
        int dim = data[0].length;
        double[] mean = new double[dim];
        double[] var = new double[dim];

        for (double[] row : data) for (int d = 0; d < dim; d++) mean[d] += row[d];
        for (int d = 0; d < dim; d++) mean[d] /= n;

        for (double[] row : data) for (int d = 0; d < dim; d++) {
            double z = row[d] - mean[d];
            var[d] += z * z;
        }
        for (int d = 0; d < dim; d++) var[d] = Math.sqrt(var[d] / Math.max(1, n - 1)) + 1e-12;

        for (double[] row : data) for (int d = 0; d < dim; d++) row[d] = (row[d] - mean[d]) / var[d];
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
                case "--seed": c.seed = Long.parseLong(args[++i]); break;

                case "--ringNodes":
                case "--neurons": c.ringNodes = Integer.parseInt(args[++i]); break;
                case "--epochs": c.epochs = Integer.parseInt(args[++i]); break;
                case "--lr0": c.lr0 = Double.parseDouble(args[++i]); break;
                case "--lr1": c.lr1 = Double.parseDouble(args[++i]); break;
                case "--sigma0": c.sigma0 = Double.parseDouble(args[++i]); break;
                case "--sigmaMin": c.sigmaMin = Double.parseDouble(args[++i]); break;
                case "--snapEveryEpoch": c.snapEveryEpoch = Integer.parseInt(args[++i]); break;

                case "--gridW": c.gridW = Integer.parseInt(args[++i]); break;
                case "--gridH": c.gridH = Integer.parseInt(args[++i]); break;
                case "--gridEpochs": c.gridEpochs = Integer.parseInt(args[++i]); break;
                case "--gridLr0": c.gridLr0 = Double.parseDouble(args[++i]); break;
                case "--gridLr1": c.gridLr1 = Double.parseDouble(args[++i]); break;
                case "--gridSigma0": c.gridSigma0 = Double.parseDouble(args[++i]); break;
                case "--gridSigmaMin": c.gridSigmaMin = Double.parseDouble(args[++i]); break;

                case "--hierRounds": c.hierRounds = Integer.parseInt(args[++i]); break;
                case "--twoOptPasses": c.twoOptPasses = Integer.parseInt(args[++i]); break;
                case "--snapEveryRound": c.snapEveryRound = Integer.parseInt(args[++i]); break;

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