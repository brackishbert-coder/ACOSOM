package viz;


import viz.VisualizationLogger;
import java.io.*;
import java.util.*;

/**
 * AcoTspMainViz - ACO TSP with visualization logging
 * 
 * Identical to AcoTspMain but logs state for visualization playback.
 * 
 * Usage:
 *   java base.AcoTspMainViz --n 50 --iters 200 --ants 30 --vizEvery 5
 *   
 * Output:
 *   viz_data/aco/
 *     ├── metadata.json       (cities, config)
 *     ├── summary.json        (snapshot count)
 *     └── snapshots/
 *         ├── snapshot_00000.json.gz
 *         ├── snapshot_00001.json.gz
 *         └── ...
 */
public class AcoTspMainViz {

    // ------------------------ CLI ------------------------

    static class Args {
        int n = 30;
        String csv = "";
        long seed = 1;
        int iters = 300;
        int ants = 30;

        String metric = "euclidean";

        double alpha = 1.0;
        double beta  = 3.0;
        double rho   = 0.2;
        double q     = 1.0;
        double initTau = 1.0;

        int candK = 0;
        
        // Visualization parameters
        int vizEvery = 10;           // Snapshot every N iterations
        String vizDir = "viz_data/aco";
        boolean vizCompress = true;
        double vizPherThreshold = 0.1; // Only log pheromone > this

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

                    case "--vizEvery": a.vizEvery = Integer.parseInt(v); i++; break;
                    case "--vizDir": a.vizDir = v; i++; break;
                    case "--vizCompress": a.vizCompress = Integer.parseInt(v) != 0; i++; break;
                    case "--vizPherThreshold": a.vizPherThreshold = Double.parseDouble(v); i++; break;

                    default: break;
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
            if (m == 0) {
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
        double r = rng.nextDouble() * total;
        double acc = 0.0;
        for (int i = 0; i < m; i++) {
            acc += w[i];
            if (acc >= r) return opts[i];
        }
        return opts[m - 1];
    }

    // ------------------------ Visualization Helpers ------------------------
    
    static double[][] citiesToArray(List<Pt> cities) {
        double[][] arr = new double[cities.size()][2];
        for (int i = 0; i < cities.size(); i++) {
            arr[i][0] = cities.get(i).x;
            arr[i][1] = cities.get(i).y;
        }
        return arr;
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

        int[] bestTour = new int[n];
        for (int i = 0; i < n; i++) bestTour[i] = i;
        for (int i = n - 1; i > 0; i--) {
            int j = rng.nextInt(i + 1);
            int tmp = bestTour[i]; bestTour[i] = bestTour[j]; bestTour[j] = tmp;
        }
        double bestLen = tourLen(bestTour, D);

        // ============ Setup Visualization Logger ============
        VisualizationLogger vizLog = new VisualizationLogger(
            a.vizDir, 
            a.vizEvery, 
            a.vizCompress
        );
        
        vizLog.logCities(citiesToArray(cities));
        vizLog.logConfig(Map.of(
            "algorithm", "ACO",
            "n", n,
            "iters", a.iters,
            "ants", a.ants,
            "alpha", a.alpha,
            "beta", a.beta,
            "rho", a.rho,
            "seed", a.seed
        ));
        // ===================================================

        int logEvery = Math.max(1, a.iters / 10);

        for (int it = 1; it <= a.iters; it++) {
            double sumLen = 0.0;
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

            // Local deposit
            for (int ant = 0; ant < a.ants; ant++) {
                int[] tour = tours[ant];
                for (int k = 0; k < n; k++) {
                    int i = tour[k];
                    int j = tour[(k + 1) % n];
                    tau[i][j] += a.q;
                    tau[j][i] += a.q;
                }
            }

            // ============ Visualization Logging ============
            vizLog.startSnapshot(it);
            vizLog.addPheromone(tau, a.vizPherThreshold);
            vizLog.addBestTour(bestTour, bestLen);
            vizLog.addStats(bestLen, sumLen / a.ants);
            
            // Optionally log current ant tours (for animation)
            if (it % a.vizEvery == 0) {
                vizLog.add("ant_tours", tours);
            }
            
            vizLog.endSnapshot();
            // ==============================================

            if (it == 1 || it % logEvery == 0) {
                double avg = sumLen / a.ants;
                System.out.printf("[iter %4d] best=%.4f avg=%.4f%n", it, bestLen, avg);
            }
        }

        vizLog.close();

        System.out.printf("FINAL best length: %.6f%n", bestLen);
        System.out.println("Tour: " + Arrays.toString(bestTour));
        System.out.println("Visualization data written to: " + a.vizDir);
    }
}
