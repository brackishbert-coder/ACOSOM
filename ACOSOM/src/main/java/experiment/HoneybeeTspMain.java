package experiment;

import viz.VisualizationLogger;

import java.io.*;
import java.util.*;

/**
 * Honeybee (Artificial Bee Colony / ABC) TSP runner with VisualizationLogger output.
 *
 * Writes:
 *   viz_data/bee/
 *     metadata.json
 *     summary.json
 *     snapshots/snapshot_XXXXX.json(.gz optional)
 *
 * Snapshot schema (compatible with aco_visualizer.html):
 *   iteration, timestamp
 *   best_tour (int[])
 *   best_length (double)
 *   avg_length  (double)
 *   pheromone   (double[N][N])   // here: "dance / edge intensity" matrix
 *
 * Bench stdout contract (BenchAllMain2 regex parsing):
 *   [iter  123] best=... avg=...
 *   FINAL best length: ...
 *   FINAL avg length: ...
 */
public class HoneybeeTspMain {

    // ------------------------ CLI ------------------------

    static class Args {
        // cities
        int n = 40;
        String csv = "";
        long seed = 1;
        String metric = "euclidean"; // euclidean|manhattan

        // ABC params
        int iters = 500;

        int bees = 80;          // total colony size (employed + onlooker)
        int sources = 0;        // food sources (defaults to bees/2)
        int limit = 60;         // abandonment limit (trial count)

        // Neighborhood operator
        int neighborSwaps = 1;  // number of random swap operations when generating a neighbor

        // "Dance intensity" matrix for visualization (ACO-like, but derived from colony)
        double intensityEvap = 0.20; // per-iter decay in [0,1)
        double intensityQ = 1.0;     // deposit scale
        double intensityMin = 0.0;   // clamp
        double intensityMax = 5.0;   // clamp (<=0 disables)

        // Visualization output (optional)
        String vizDir = "";       // e.g. viz_data/bee
        int vizEvery = 1;         // snapshot every N iters
        boolean vizCompress = true;

        // When using VisualizationLogger.addPheromone:
        // threshold <= 0 should store full matrix (not sparse edges) in this codebase.
        double vizPherThreshold = 0.0;

        static Args parse(String[] argv) {
            Args a = new Args();
            for (int i = 0; i < argv.length; i++) {
                String k = argv[i];
                String v = (i + 1 < argv.length) ? argv[i + 1] : null;

                if (k.equals("--n")) { a.n = Integer.parseInt(v); i++; }
                else if (k.equals("--csv")) { a.csv = v; i++; }
                else if (k.equals("--seed")) { a.seed = Long.parseLong(v); i++; }
                else if (k.equals("--metric")) { a.metric = v; i++; }

                else if (k.equals("--iters")) { a.iters = Integer.parseInt(v); i++; }
                else if (k.equals("--bees")) { a.bees = Integer.parseInt(v); i++; }
                else if (k.equals("--sources")) { a.sources = Integer.parseInt(v); i++; }
                else if (k.equals("--limit")) { a.limit = Integer.parseInt(v); i++; }
                else if (k.equals("--neighborSwaps")) { a.neighborSwaps = Integer.parseInt(v); i++; }

                else if (k.equals("--intensityEvap")) { a.intensityEvap = Double.parseDouble(v); i++; }
                else if (k.equals("--intensityQ")) { a.intensityQ = Double.parseDouble(v); i++; }
                else if (k.equals("--intensityMin")) { a.intensityMin = Double.parseDouble(v); i++; }
                else if (k.equals("--intensityMax")) { a.intensityMax = Double.parseDouble(v); i++; }

                else if (k.equals("--vizDir")) { a.vizDir = v; i++; }
                else if (k.equals("--vizEvery")) { a.vizEvery = Integer.parseInt(v); i++; }
                else if (k.equals("--vizCompress")) {
                    // allow 0/1, true/false
                    if (v == null) { a.vizCompress = true; }
                    else {
                        a.vizCompress = v.equalsIgnoreCase("true") || v.equals("1");
                        i++;
                    }
                }
                else if (k.equals("--vizPherThreshold")) { a.vizPherThreshold = Double.parseDouble(v); i++; }
            }
            return a;
        }
    }

    // ------------------------ Data ------------------------

    static class Pt {
        final double x, y;
        Pt(double x, double y) { this.x = x; this.y = y; }
    }

    static List<Pt> genCities(int n, long seed, double spread) {
        Random r = new Random(seed);
        List<Pt> out = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            out.add(new Pt(r.nextDouble() * spread, r.nextDouble() * spread));
        }
        return out;
    }

    static List<Pt> readCsv(String path) throws IOException {
        List<Pt> out = new ArrayList<>();
        try (BufferedReader br = new BufferedReader(new FileReader(path))) {
            String line;
            boolean first = true;
            while ((line = br.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty()) continue;

                // optional header
                if (first && (line.toLowerCase().contains("x") || line.toLowerCase().contains("y"))) {
                    // if it doesn't parse as numbers, skip
                    String[] toks = line.split("[,\\s]+");
                    if (toks.length >= 2) {
                        try { Double.parseDouble(toks[0]); Double.parseDouble(toks[1]); }
                        catch (NumberFormatException nfe) { first = false; continue; }
                    }
                }
                first = false;

                String[] toks = line.split("[,\\s]+");
                if (toks.length < 2) continue;
                double x = Double.parseDouble(toks[0]);
                double y = Double.parseDouble(toks[1]);
                out.add(new Pt(x, y));
            }
        }
        return out;
    }

    static double[][] buildD(List<Pt> cities, String metric) {
        int n = cities.size();
        double[][] D = new double[n][n];
        boolean man = metric != null && metric.toLowerCase().startsWith("man");
        for (int i = 0; i < n; i++) {
            Pt a = cities.get(i);
            for (int j = 0; j < n; j++) {
                Pt b = cities.get(j);
                double dx = a.x - b.x;
                double dy = a.y - b.y;
                D[i][j] = man ? (Math.abs(dx) + Math.abs(dy)) : Math.hypot(dx, dy);
            }
        }
        return D;
    }

    static double tourLen(int[] tour, double[][] D) {
        double s = 0.0;
        int n = tour.length;
        for (int i = 0; i < n; i++) {
            int a = tour[i];
            int b = tour[(i + 1) % n];
            s += D[a][b];
        }
        return s;
    }

    static int[] randomTour(Random rng, int n) {
        int[] t = new int[n];
        for (int i = 0; i < n; i++) t[i] = i;
        for (int i = n - 1; i > 0; i--) {
            int j = rng.nextInt(i + 1);
            int tmp = t[i]; t[i] = t[j]; t[j] = tmp;
        }
        return t;
    }

    static int[] neighborBySwaps(Random rng, int[] base, int swaps) {
        int n = base.length;
        int[] t = Arrays.copyOf(base, n);
        int s = Math.max(1, swaps);
        for (int k = 0; k < s; k++) {
            int i = rng.nextInt(n);
            int j = rng.nextInt(n);
            while (j == i) j = rng.nextInt(n);
            int tmp = t[i]; t[i] = t[j]; t[j] = tmp;
        }
        return t;
    }

    // Fitness as used in ABC literature: higher is better.
    // Using 1/(L+eps) keeps it simple and stable.
    static double fitness(double L) {
        return 1.0 / (L + 1e-12);
    }

    static double[][] citiesToArray(List<Pt> cities) {
        double[][] a = new double[cities.size()][2];
        for (int i = 0; i < cities.size(); i++) {
            a[i][0] = cities.get(i).x;
            a[i][1] = cities.get(i).y;
        }
        return a;
    }

    static void clampMatrix(double[][] M, double lo, double hi) {
        if (!(hi > lo)) return;
        int n = M.length;
        for (int i = 0; i < n; i++) {
            double[] row = M[i];
            for (int j = 0; j < n; j++) {
                double v = row[j];
                if (v < lo) row[j] = lo;
                else if (v > hi) row[j] = hi;
            }
        }
    }

    // Deposit intensity along a tour (symmetric)
    static void depositIntensity(double[][] intensity, int[] tour, double deposit) {
        int n = tour.length;
        for (int k = 0; k < n; k++) {
            int i = tour[k];
            int j = tour[(k + 1) % n];
            intensity[i][j] += deposit;
            intensity[j][i] += deposit;
        }
    }

    // Roulette wheel selection from nonnegative weights
    static int roulette(Random rng, double[] w, double sum) {
        if (!(sum > 0)) return rng.nextInt(w.length);
        double r = rng.nextDouble() * sum;
        double acc = 0.0;
        for (int i = 0; i < w.length; i++) {
            acc += w[i];
            if (acc >= r) return i;
        }
        return w.length - 1;
    }

    // ------------------------ Main ------------------------

    public static void main(String[] argv) throws Exception {
        Args a = Args.parse(argv);

        if (a.sources <= 0) a.sources = Math.max(1, a.bees / 2);
        if (a.bees < 2) a.bees = 2;
        if (a.limit < 1) a.limit = 1;

        List<Pt> cities = a.csv == null || a.csv.isEmpty()
                ? genCities(a.n, a.seed, 100.0)
                : readCsv(a.csv);

        int n = cities.size();
        double[][] D = buildD(cities, a.metric);

        Random rng = new Random(a.seed);

        // Colony state: food sources
        int S = a.sources;
        int[][] srcTour = new int[S][];
        double[] srcLen = new double[S];
        int[] trials = new int[S];

        for (int i = 0; i < S; i++) {
            srcTour[i] = randomTour(rng, n);
            srcLen[i] = tourLen(srcTour[i], D);
            trials[i] = 0;
        }

        // best-so-far
        int[] bestTour = Arrays.copyOf(srcTour[0], n);
        double bestLen = srcLen[0];
        for (int i = 1; i < S; i++) {
            if (srcLen[i] < bestLen) {
                bestLen = srcLen[i];
                bestTour = Arrays.copyOf(srcTour[i], n);
            }
        }

        // Dance / edge intensity matrix (visualization)
        double[][] intensity = new double[n][n]; // start at zeros

        // ---- Visualization logger (optional) ----
        VisualizationLogger viz = null;
        if (a.vizDir != null && !a.vizDir.isEmpty()) {
            viz = new VisualizationLogger(a.vizDir, Math.max(1, a.vizEvery), a.vizCompress);
            viz.logCities(citiesToArray(cities));

            Map<String, Object> cfg = new LinkedHashMap<>();
            cfg.put("algorithm", "HoneybeeABC");
            cfg.put("n", n);
            cfg.put("iters", a.iters);
            cfg.put("bees", a.bees);
            cfg.put("sources", S);
            cfg.put("limit", a.limit);
            cfg.put("neighborSwaps", a.neighborSwaps);
            cfg.put("seed", a.seed);
            cfg.put("metric", a.metric);

            cfg.put("intensityEvap", a.intensityEvap);
            cfg.put("intensityQ", a.intensityQ);
            cfg.put("intensityMin", a.intensityMin);
            cfg.put("intensityMax", a.intensityMax);

            cfg.put("vizEvery", a.vizEvery);
            cfg.put("vizCompress", a.vizCompress);
            cfg.put("vizPherThreshold", a.vizPherThreshold);

            viz.logConfig(cfg);
        }

        int logEvery = Math.max(1, a.iters / 2);
        double lastAvg = Double.NaN;

        // scratch for fitness/probabilities
        double[] fit = new double[S];

        for (int it = 1; it <= a.iters; it++) {

            // 1) Employed bees: each source explores a neighbor
            for (int i = 0; i < S; i++) {
                int[] neigh = neighborBySwaps(rng, srcTour[i], a.neighborSwaps);
                double L = tourLen(neigh, D);
                if (L < srcLen[i]) {
                    srcTour[i] = neigh;
                    srcLen[i] = L;
                    trials[i] = 0;
                } else {
                    trials[i]++;
                }
            }

            // 2) Onlookers: choose sources proportional to fitness and explore
            double sumFit = 0.0;
            for (int i = 0; i < S; i++) {
                fit[i] = fitness(srcLen[i]);
                sumFit += fit[i];
            }

            int onlookers = S; // standard choice (equal to number of sources)
            for (int k = 0; k < onlookers; k++) {
                int i = roulette(rng, fit, sumFit);
                int[] neigh = neighborBySwaps(rng, srcTour[i], a.neighborSwaps);
                double L = tourLen(neigh, D);
                if (L < srcLen[i]) {
                    srcTour[i] = neigh;
                    srcLen[i] = L;
                    trials[i] = 0;

                    // update fitness sum cheaply is non-trivial; recompute next iter
                } else {
                    trials[i]++;
                }
            }

            // 3) Scouts: abandon sources that stagnate
            for (int i = 0; i < S; i++) {
                if (trials[i] >= a.limit) {
                    srcTour[i] = randomTour(rng, n);
                    srcLen[i] = tourLen(srcTour[i], D);
                    trials[i] = 0;
                }
            }

            // best/avg
            double sum = 0.0;
            for (int i = 0; i < S; i++) {
                double L = srcLen[i];
                sum += L;
                if (L < bestLen) {
                    bestLen = L;
                    bestTour = Arrays.copyOf(srcTour[i], n);
                }
            }
            double avg = sum / S;
            lastAvg = avg;

            // 4) Update dance / edge intensity matrix
            // Decay
            double evap = 1.0 - Math.max(0.0, Math.min(0.999999, a.intensityEvap));
            for (int i = 0; i < n; i++) {
                for (int j = 0; j < n; j++) {
                    intensity[i][j] *= evap;
                }
            }
            // Deposit from current population (scaled by quality)
            for (int i = 0; i < S; i++) {
                double dep = a.intensityQ / (srcLen[i] + 1e-12);
                depositIntensity(intensity, srcTour[i], dep);
            }
            if (a.intensityMax > 0) clampMatrix(intensity, a.intensityMin, a.intensityMax);

            // ---- Bench stdout ----
            if (it == 1 || it % logEvery == 0) {
                System.out.printf("[iter %4d] best=%.4f avg=%.4f%n", it, bestLen, avg);
            }

            // ---- Viz snapshot ----
            if (viz != null) {
                viz.startSnapshot(it);
                viz.addBestTour(bestTour, bestLen);
                viz.addStats(bestLen, avg);
                // Force full NxN matrix by threshold <= 0
                viz.addPheromone(intensity, a.vizPherThreshold);
                viz.endSnapshot();
            }
        }

        // ---- Final bench lines ----
        System.out.printf("FINAL best length: %.6f%n", bestLen);
        System.out.printf("FINAL avg length: %.6f%n", lastAvg);
        System.out.println("Tour: " + Arrays.toString(bestTour));

        if (viz != null) viz.close();
    }
}
