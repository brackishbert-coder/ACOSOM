package base;

import viz.VisualizationLogger;

import java.io.*;
import java.util.*;

/**
 * ACO TSP runner (local pheromone deposit per step, evaporation each iteration).
 *
 * CSV format: x,y (header optional)
 *
 * Examples:
 *   java base.AcoTspMain --n 50 --iters 400 --ants 60 --seed 1
 *   java base.AcoTspMain --csv cities.csv --iters 800 --ants 100
 *
 * Visualization:
 *   java base.AcoTspMain --csv cities.csv --iters 400 --ants 60 --vizDir viz_data/aco --vizEvery 10 --vizCompress 0
 */
public class AcoTspMain {

    // ------------------------ CLI ------------------------

    static class Args {
        int n = 30;
        String csv = "";
        long seed = 1;
        int iters = 300;
        int ants = 30;

        String metric = "euclidean"; // or "manhattan"

        double alpha = 1.0;
        double beta  = 3.0;
        double rho   = 0.2;   // evaporation rate
        double q     = 1.0;   // deposit per step (local)
        double initTau = 1.0;

        int candK = 0; // 0 = all, else candidate list size

        // ---- Visualization logging (optional) ----
        String vizDir = "";              // e.g. "viz_data/aco" (empty disables)
        int vizEvery = 10;               // snapshot period in iterations
        boolean vizCompress = false;     // HTML can't decompress unless you add pako.js
        double vizPherThreshold = 0.1;   // pheromone_sparse edges logged if tau >= threshold

        static Args parse(String[] argv) {
            Args a = new Args();
            for (int i = 0; i < argv.length; i++) {
                String k = argv[i];
                String v = (i + 1 < argv.length) ? argv[i + 1] : "";
                switch (k) {
                    case "--n": a.n = Integer.parseInt(v); i++; break;
                    case "--csv": a.csv = v; i++; break;
                    case "--seed": a.seed = Long.parseLong(v); i++; break;
                    case "--iters": a.iters = Integer.parseInt(v); i++; break;
                    case "--ants": a.ants = Integer.parseInt(v); i++; break;

                    case "--metric": a.metric = v; i++; break;

                    case "--alpha": a.alpha = Double.parseDouble(v); i++; break;
                    case "--beta": a.beta = Double.parseDouble(v); i++; break;
                    case "--rho": a.rho = Double.parseDouble(v); i++; break;
                    case "--q": a.q = Double.parseDouble(v); i++; break;
                    case "--initTau": a.initTau = Double.parseDouble(v); i++; break;
                    case "--candK": a.candK = Integer.parseInt(v); i++; break;

                    // Visualization flags
                    case "--vizDir": a.vizDir = v; i++; break;
                    case "--vizEvery": a.vizEvery = Integer.parseInt(v); i++; break;
                    case "--vizCompress": a.vizCompress = Integer.parseInt(v) != 0; i++; break;
                    case "--vizPherThreshold": a.vizPherThreshold = Double.parseDouble(v); i++; break;

                    default:
                        // ignore unknown
                        break;
                }
            }
            return a;
        }
    }

    // ------------------------ Data ------------------------

    static class Pt {
        final double x, y;
        Pt(double x, double y) { this.x = x; this.y = y; }
    }

    static List<Pt> readCsv(String path) throws IOException {
        List<Pt> pts = new ArrayList<>();
        try (BufferedReader br = new BufferedReader(new FileReader(path))) {
            for (String line; (line = br.readLine()) != null;) {
                line = line.trim();
                if (line.isEmpty()) continue;
                String[] parts = line.split("[,\\s]+");
                if (parts.length < 2) continue;
                try {
                    double x = Double.parseDouble(parts[0]);
                    double y = Double.parseDouble(parts[1]);
                    pts.add(new Pt(x, y));
                } catch (NumberFormatException ignoreHeader) {
                    // skip header
                }
            }
        }
        if (pts.size() < 3) throw new IllegalArgumentException("Need at least 3 cities; got " + pts.size());
        return pts;
    }

    static List<Pt> genCities(int n, long seed, double spread) {
        Random r = new Random(seed);
        List<Pt> pts = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            pts.add(new Pt(r.nextDouble() * spread, r.nextDouble() * spread));
        }
        return pts;
    }

    static double dist(Pt a, Pt b, String metric) {
        double dx = a.x - b.x, dy = a.y - b.y;
        if ("euclidean".equals(metric)) return Math.hypot(dx, dy);
        if ("manhattan".equals(metric)) return Math.abs(dx) + Math.abs(dy);
        throw new IllegalArgumentException("metric must be euclidean or manhattan");
    }

    static double[][] buildD(List<Pt> cities, String metric) {
        int n = cities.size();
        double[][] D = new double[n][n];
        for (int i = 0; i < n; i++) {
            for (int j = i + 1; j < n; j++) {
                double d = dist(cities.get(i), cities.get(j), metric);
                D[i][j] = d;
                D[j][i] = d;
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

    static int[][] candidates(double[][] D, int k) {
        int n = D.length;
        int[][] cand = new int[n][k];

        for (int i = 0; i < n; i++) {
            final int row = i;

            Integer[] idx = new Integer[n];
            for (int j = 0; j < n; j++) idx[j] = j;

            Arrays.sort(idx, (a, b) -> {
                double da = (a == row) ? Double.POSITIVE_INFINITY : D[row][a];
                double db = (b == row) ? Double.POSITIVE_INFINITY : D[row][b];
                return Double.compare(da, db);
            });

            for (int t = 0; t < k; t++) {
                cand[row][t] = idx[t];
            }
        }

        return cand;
    }

    static int chooseNext(Random rng, int cur, boolean[] unvis, int unvisCount,
                          double[][] tau, double[][] D, Args a, int[][] candOrNull) {
        int n = unvis.length;
        int[] opts;
        int m;

        if (candOrNull != null) {
            int[] c = candOrNull[cur];
            opts = new int[Math.min(c.length, unvisCount)];
            m = 0;
            for (int j : c) if (unvis[j]) opts[m++] = j;
            if (m == 0) { // fallback to all
                opts = new int[unvisCount];
                m = 0;
                for (int j = 0; j < n; j++) if (unvis[j]) opts[m++] = j;
            }
        } else {
            opts = new int[unvisCount];
            m = 0;
            for (int j = 0; j < n; j++) if (unvis[j]) opts[m++] = j;
        }

        double total = 0.0;
        double[] w = new double[m];
        for (int i = 0; i < m; i++) {
            int j = opts[i];
            double d = D[cur][j];
            double eta = (d <= 0.0) ? 1e12 : (1.0 / d);
            double ww = Math.pow(tau[cur][j], a.alpha) * Math.pow(eta, a.beta);
            w[i] = ww;
            total += ww;
        }

        // guard against numerical weirdness
        if (total <= 0.0 || Double.isNaN(total) || Double.isInfinite(total)) {
            return opts[rng.nextInt(m)];
        }

        double r = rng.nextDouble() * total;
        double acc = 0.0;
        for (int i = 0; i < m; i++) {
            acc += w[i];
            if (acc >= r) return opts[i];
        }
        return opts[m - 1];
    }

    // ------------------------ Visualization helpers ------------------------

    static double[][] citiesToArray(List<Pt> cities) {
        double[][] arr = new double[cities.size()][2];
        for (int i = 0; i < cities.size(); i++) {
            arr[i][0] = cities.get(i).x;
            arr[i][1] = cities.get(i).y;
        }
        return arr;
    }

    static List<Map<String, Object>> buildAntList(int[][] tours) {
        // Not currently rendered by your HTML, but useful later (and harmless now).
        List<Map<String, Object>> ants = new ArrayList<>();
        for (int id = 0; id < tours.length; id++) {
            Map<String, Object> a = new LinkedHashMap<>();
            a.put("id", id);
            a.put("tour", tours[id]);
            ants.add(a);
        }
        return ants;
    }

    // ------------------------ Runner ------------------------

    public static void main(String[] argv) throws Exception {
        Args a = Args.parse(argv);

        List<Pt> cities = a.csv.isEmpty() ? genCities(a.n, a.seed, 100.0) : readCsv(a.csv);
        int n = cities.size();
        double[][] D = buildD(cities, a.metric);

        double[][] tau = new double[n][n];
        for (int i = 0; i < n; i++) Arrays.fill(tau[i], a.initTau);

        int[][] cand = (a.candK > 0 && a.candK < n) ? candidates(D, a.candK) : null;
        Random rng = new Random(a.seed);

        // Best-so-far
        int[] bestTour = new int[n];
        for (int i = 0; i < n; i++) bestTour[i] = i;
        for (int i = n - 1; i > 0; i--) {
            int j = rng.nextInt(i + 1);
            int tmp = bestTour[i]; bestTour[i] = bestTour[j]; bestTour[j] = tmp;
        }
        double bestLen = tourLen(bestTour, D);

        // ---- Visualization logger (optional) ----
        VisualizationLogger vizLog = null;
        if (a.vizDir != null && !a.vizDir.isEmpty()) {
            vizLog = new VisualizationLogger(a.vizDir, Math.max(1, a.vizEvery), a.vizCompress);

            vizLog.logCities(citiesToArray(cities));
            Map<String, Object> cfg = new LinkedHashMap<>();
            cfg.put("algorithm", "ACO");
            cfg.put("n", n);
            cfg.put("iters", a.iters);
            cfg.put("ants", a.ants);
            cfg.put("seed", a.seed);
            cfg.put("metric", a.metric);
            cfg.put("alpha", a.alpha);
            cfg.put("beta", a.beta);
            cfg.put("rho", a.rho);
            cfg.put("q", a.q);
            cfg.put("initTau", a.initTau);
            cfg.put("candK", a.candK);
            cfg.put("vizEvery", a.vizEvery);
            cfg.put("vizCompress", a.vizCompress);
            cfg.put("vizPherThreshold", a.vizPherThreshold);
            vizLog.logConfig(cfg);
        }

        int logEvery = Math.max(1, a.iters / 2);
        double lastAvg = Double.NaN;

        for (int it = 1; it <= a.iters; it++) {
            double sumLen = 0.0;

            // store tours for deposit + snapshot
            int[][] tours = new int[a.ants][n];

            for (int ant = 0; ant < a.ants; ant++) {
                int start = rng.nextInt(n);
                boolean[] unvis = new boolean[n];
                Arrays.fill(unvis, true);
                unvis[start] = false;
                int unvisCount = n - 1;

                int[] tour = tours[ant];
                tour[0] = start;
                int cur = start;

                for (int step = 1; step < n; step++) {
                    int nxt = chooseNext(rng, cur, unvis, unvisCount, tau, D, a, cand);
                    tour[step] = nxt;
                    unvis[nxt] = false;
                    unvisCount--;
                    cur = nxt;
                }

                double L = tourLen(tour, D);
                sumLen += L;

                if (L < bestLen) {
                    bestLen = L;
                    bestTour = Arrays.copyOf(tour, n);
                }
            }

            // Evaporation
            double evap = 1.0 - a.rho;
            for (int i = 0; i < n; i++) {
                for (int j = 0; j < n; j++) {
                    tau[i][j] *= evap;
                }
            }

            // Local deposit per traversed edge (no global quality scaling)
            for (int ant = 0; ant < a.ants; ant++) {
                int[] tour = tours[ant];
                for (int k = 0; k < n; k++) {
                    int i = tour[k];
                    int j = tour[(k + 1) % n];
                    tau[i][j] += a.q;
                    tau[j][i] += a.q;
                }
            }

            double avg = sumLen / a.ants;
            lastAvg = avg;

            // ---- Bench stdout ----
            if (it == 1 || it % logEvery == 0) {
                System.out.printf("[iter %4d] best=%.4f avg=%.4f%n", it, bestLen, avg);
            }

            // ---- Viz snapshot (matches aco_visualizer.html expectations) ----
            if (vizLog != null) {
                vizLog.startSnapshot(it);
                vizLog.addBestTour(bestTour, bestLen);     // best_tour + best_length
                vizLog.addStats(bestLen, avg);            // best_length + avg_length
                vizLog.addPheromone(tau, a.vizPherThreshold); // pheromone_sparse
                vizLog.add("ants", buildAntList(tours));  // optional, future-proof
                vizLog.endSnapshot();
            }
        }

        // ---- Final bench lines ----
        System.out.printf("FINAL best length: %.6f%n", bestLen);
        System.out.printf("FINAL avg length: %.6f%n", lastAvg);
        System.out.println("Tour: " + Arrays.toString(bestTour));

        if (vizLog != null) {
            vizLog.close(); // writes summary.json (snapshot_count, compressed)
        }
    }
}