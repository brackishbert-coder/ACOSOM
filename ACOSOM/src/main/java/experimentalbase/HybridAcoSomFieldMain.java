package experimentalbase;

import java.io.*;
import java.util.*;
import java.util.stream.IntStream;

import viz.VisualizationLogger;

/**
 * HybridAcoSomFieldMain
 *
 * GOAL: Works with:
 *  1) bench_out/plots.html + report.pdf (stdout regex parsing)
 *  2) viz_data/* (ACO visualizer JSON)
 *
 * stdout contract required by BenchAllMain/BenchAllMain2:
 *   [iter  123/500] best=... avg=...
 *   [epoch 6000] L~=123.45 lr=... sigma=...
 *   FINAL best length: 123.45
 *
 * BenchAllMain2 patterns: ITER_ANY, EPOCH_P, FINAL1  :contentReference[oaicite:4]{index=4}
 */
public class HybridAcoSomFieldMain {

    // ---------------- CLI ----------------
    static class Args {

        String mode = "hybrid"; // aco|som|hybrid

        // cities
        String csv = "";
        int n = 50;
        long seed = 1;

        // ACO
        int iters = 500;
        int ants = 80;
        double alpha = 1.0;
        double beta = 3.0;
        double rho = 0.2;
        double Q = 100.0;
        double tau0 = 1.0;

        // Hybrid coupling
        double gamma = 0.30;
        double somFieldSigma = 6.0;

        // SOM
        int neurons = 0;          // default: 8*n
        int somEpochs = 60000;
        double somLr0 = 0.8;
        double somSigma0 = 12.0;
        double somSigmaMin = 0.7;

        // stdout cadence (for BenchAll parsers + readable logs)
        int logEvery = 50;        // iter logs
        int epochEvery = 1000;    // epoch logs

        // viz logger
        String vizDir = "";
        int vizEvery = 25;
        boolean vizCompress = true;

        static Args parse(String[] argv) {
            Args a = new Args();
            for (int i = 0; i < argv.length; i++) {
                String k = argv[i];
                String v = (i + 1 < argv.length) ? argv[i + 1] : "";

                switch (k) {
                    case "--mode": a.mode = v.toLowerCase(); i++; break;

                    case "--csv": a.csv = v; i++; break;
                    case "--n": a.n = Integer.parseInt(v); i++; break;
                    case "--seed": a.seed = Long.parseLong(v); i++; break;

                    case "--iters": a.iters = Integer.parseInt(v); i++; break;
                    case "--ants": a.ants = Integer.parseInt(v); i++; break;
                    case "--alpha": a.alpha = Double.parseDouble(v); i++; break;
                    case "--beta": a.beta = Double.parseDouble(v); i++; break;
                    case "--rho": a.rho = Double.parseDouble(v); i++; break;
                    case "--Q": a.Q = Double.parseDouble(v); i++; break;
                    case "--tau0": a.tau0 = Double.parseDouble(v); i++; break;

                    case "--gamma": a.gamma = Double.parseDouble(v); i++; break;
                    case "--somFieldSigma": a.somFieldSigma = Double.parseDouble(v); i++; break;

                    case "--neurons": a.neurons = Integer.parseInt(v); i++; break;
                    case "--somEpochs": a.somEpochs = Integer.parseInt(v); i++; break;
                    case "--somLr0": a.somLr0 = Double.parseDouble(v); i++; break;
                    case "--somSigma0": a.somSigma0 = Double.parseDouble(v); i++; break;
                    case "--somSigmaMin": a.somSigmaMin = Double.parseDouble(v); i++; break;

                    case "--logEvery": a.logEvery = Integer.parseInt(v); i++; break;
                    case "--epochEvery": a.epochEvery = Integer.parseInt(v); i++; break;

                    case "--vizDir": a.vizDir = v; i++; break;
                    case "--vizEvery": a.vizEvery = Integer.parseInt(v); i++; break;
                    case "--vizCompress": a.vizCompress = Boolean.parseBoolean(v); i++; break;
                }
            }

            if (!a.mode.equals("aco") && !a.mode.equals("som") && !a.mode.equals("hybrid")) {
                throw new IllegalArgumentException("Invalid mode: " + a.mode + " (expected aco|som|hybrid)");
            }
            return a;
        }
    }

    // ---------------- Data ----------------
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
                // allow optional header like "x,y"
                if (line.toLowerCase().startsWith("x") && line.contains(",")) continue;
                String[] p = line.split("[,\\s]+");
                if (p.length < 2) continue;
                try {
                    pts.add(new Pt(Double.parseDouble(p[0]), Double.parseDouble(p[1])));
                } catch (NumberFormatException ignored) {}
            }
        }
        return pts;
    }

    static List<Pt> genCities(int n, long seed) {
        Random r = new Random(seed);
        List<Pt> pts = new ArrayList<>();
        for (int i = 0; i < n; i++) pts.add(new Pt(r.nextDouble() * 100, r.nextDouble() * 100));
        return pts;
    }

    static double[][] dist(List<Pt> c) {
        int n = c.size();
        double[][] D = new double[n][n];
        for (int i = 0; i < n; i++) {
            for (int j = i + 1; j < n; j++) {
                double d = Math.hypot(c.get(i).x - c.get(j).x, c.get(i).y - c.get(j).y);
                D[i][j] = D[j][i] = d;
            }
        }
        return D;
    }

    static double tourLen(int[] t, double[][] D) {
        double s = 0;
        for (int i = 0; i < t.length; i++) s += D[t[i]][t[(i + 1) % t.length]];
        return s;
    }

    // ---------------- SOM ring ----------------
    static class RingSOM {
        final int M;
        final double[][] w; // M x 2

        RingSOM(int M, Random rng, double minX, double maxX, double minY, double maxY) {
            this.M = M;
            this.w = new double[M][2];
            for (int i = 0; i < M; i++) {
                w[i][0] = minX + rng.nextDouble() * (maxX - minX);
                w[i][1] = minY + rng.nextDouble() * (maxY - minY);
            }
        }

        int bmu(double x, double y) {
            int best = 0;
            double bestD = Double.POSITIVE_INFINITY;
            for (int i = 0; i < M; i++) {
                double dx = w[i][0] - x;
                double dy = w[i][1] - y;
                double d = dx*dx + dy*dy;
                if (d < bestD) { bestD = d; best = i; }
            }
            return best;
        }

        void update(double x, double y, int bmu, double lr, double sigma) {
            double twoSig2 = 2.0 * sigma * sigma;
            for (int i = 0; i < M; i++) {
                int d = ringDist(i, bmu, M);
                double h = Math.exp(-(d * (double)d) / twoSig2);
                w[i][0] += lr * h * (x - w[i][0]);
                w[i][1] += lr * h * (y - w[i][1]);
            }
        }

        static int ringDist(int i, int j, int M) {
            int d = Math.abs(i - j);
            return Math.min(d, M - d);
        }

        double[] flat() {
            double[] out = new double[M * 2];
            for (int i = 0; i < M; i++) {
                out[2*i] = w[i][0];
                out[2*i + 1] = w[i][1];
            }
            return out;
        }
    }

    static int[] decodeTourByBMU(List<Pt> cities, RingSOM som) {
        int n = cities.size();
        int[] bmu = new int[n];
        for (int i = 0; i < n; i++) bmu[i] = som.bmu(cities.get(i).x, cities.get(i).y);

        Integer[] idx = IntStream.range(0, n).boxed().toArray(Integer[]::new);
        Arrays.sort(idx, Comparator
                .comparingInt((Integer i) -> bmu[i])
                .thenComparingDouble(i -> cities.get(i).x)
                .thenComparingDouble(i -> cities.get(i).y));

        int[] tour = new int[n];
        for (int k = 0; k < n; k++) tour[k] = idx[k];
        return tour;
    }

    // SOM-field term for hybrid: prefer moves close in decoded order
    static double fieldTerm(int i, int j, int[] decodedPos, double sigma) {
        int di = decodedPos[i];
        int dj = decodedPos[j];
        int n = decodedPos.length;
        int d = Math.abs(di - dj);
        d = Math.min(d, n - d);
        // gaussian in rank-distance
        return Math.exp(-(d * (double)d) / (2.0 * sigma * sigma));
    }

    // ---------------- MAIN ----------------
    public static void main(String[] argv) throws Exception {

        Args a = Args.parse(argv);

        List<Pt> cities = a.csv.isEmpty() ? genCities(a.n, a.seed) : readCsv(a.csv);
        int n = cities.size();
        double[][] D = dist(cities);
        Random rng = new Random(a.seed);

        // default viz dirs (only if user did not supply)
        if (a.vizDir == null || a.vizDir.isEmpty()) {
            if (a.mode.equals("aco")) a.vizDir = "viz_data/haco";
            if (a.mode.equals("som")) a.vizDir = "viz_data/hsom";
            if (a.mode.equals("hybrid")) a.vizDir = "viz_data/hybrid";
        }

        VisualizationLogger viz = new VisualizationLogger(a.vizDir, a.vizEvery, a.vizCompress);

        // log cities + config for visualizer
        double[][] cityArr = new double[n][2];
        double minX = Double.POSITIVE_INFINITY, maxX = -Double.POSITIVE_INFINITY;
        double minY = Double.POSITIVE_INFINITY, maxY = -Double.POSITIVE_INFINITY;
        for (int i = 0; i < n; i++) {
            cityArr[i][0] = cities.get(i).x;
            cityArr[i][1] = cities.get(i).y;
            minX = Math.min(minX, cities.get(i).x); maxX = Math.max(maxX, cities.get(i).x);
            minY = Math.min(minY, cities.get(i).y); maxY = Math.max(maxY, cities.get(i).y);
        }
        viz.logCities(cityArr);

        Map<String, Object> cfg = new LinkedHashMap<>();
        cfg.put("algorithm", "HybridAcoSomFieldMain");
        cfg.put("mode", a.mode);
        cfg.put("csv", a.csv);
        cfg.put("seed", a.seed);
        cfg.put("n", n);
        cfg.put("iters", a.iters);
        cfg.put("ants", a.ants);
        cfg.put("alpha", a.alpha);
        cfg.put("beta", a.beta);
        cfg.put("rho", a.rho);
        cfg.put("Q", a.Q);
        cfg.put("tau0", a.tau0);
        cfg.put("gamma", a.gamma);
        cfg.put("somFieldSigma", a.somFieldSigma);
        cfg.put("neurons", a.neurons);
        cfg.put("somEpochs", a.somEpochs);
        cfg.put("somLr0", a.somLr0);
        cfg.put("somSigma0", a.somSigma0);
        cfg.put("somSigmaMin", a.somSigmaMin);
        cfg.put("vizEvery", a.vizEvery);
        cfg.put("vizCompress", a.vizCompress);
        viz.logConfig(cfg);

        // =========================
        // SOM MODE
        // =========================
        if (a.mode.equals("som")) {
            int M = (a.neurons > 0) ? a.neurons : Math.max(8 * n, 200);
            RingSOM som = new RingSOM(M, rng, minX, maxX, minY, maxY);

            double sigma0 = a.somSigma0;
            double sigmaMin = a.somSigmaMin;
            double lr0 = a.somLr0;

            double bestLen = Double.POSITIVE_INFINITY;
            int[] bestTour = null;

            for (int e = 1; e <= a.somEpochs; e++) {
                // exponential-ish decay
                double t = e / (double) a.somEpochs;
                double lr = lr0 * (1.0 - t);
                lr = Math.max(lr, 0.01);

                double sigma = sigma0 * (1.0 - t) + sigmaMin * t;
                sigma = Math.max(sigma, sigmaMin);

                Pt c = cities.get(rng.nextInt(n));
                int b = som.bmu(c.x, c.y);
                som.update(c.x, c.y, b, lr, sigma);

                if (e == 1 || e % a.epochEvery == 0 || e == a.somEpochs) {
                    int[] tour = decodeTourByBMU(cities, som);
                    double L = tourLen(tour, D);

                    if (L < bestLen) {
                        bestLen = L;
                        bestTour = Arrays.copyOf(tour, tour.length);
                    }

                    // >>>>>>> REQUIRED stdout for plots.html/pdf (BenchAllMain2 EPOCH_P)
                    // pattern expects "[epoch <num>] ... L~="  :contentReference[oaicite:5]{index=5}
                    System.out.printf(Locale.US,
                            "[epoch %d] L~=%f lr=%f sigma=%f%n",
                            e, bestLen, lr, sigma);

                    // visualizer snapshot: treat epoch like iteration
                    if (e == 1 || e % a.vizEvery == 0 || e == a.somEpochs) {
                        viz.startSnapshot(e);
                        viz.addBestTour(bestTour, bestLen);
                        viz.addStats(bestLen, bestLen);
                        // optional: ring geometry for future SOM visualizer (safe to include)
                        viz.add("som_ring_flat", som.flat());
                        viz.endSnapshot();
                    }
                }
            }

            // >>>>>>> REQUIRED stdout final line for BenchAllMain2 FINAL1
            System.out.printf(Locale.US, "FINAL best length: %.6f%n", bestLen);

            viz.close();
            return;
        }

        // =========================
        // ACO / HYBRID MODES
        // =========================

        // build an initial SOM decode once for hybrid field (cheap + stable)
        int[] decodedPos = null;
        if (a.mode.equals("hybrid")) {
            int M = (a.neurons > 0) ? a.neurons : Math.max(8 * n, 200);
            RingSOM som = new RingSOM(M, rng, minX, maxX, minY, maxY);

            // short SOM pretrain for ordering (not full somEpochs)
            int pre = Math.min(a.somEpochs, 8000);
            for (int e = 1; e <= pre; e++) {
                double t = e / (double) pre;
                double lr = Math.max(0.02, a.somLr0 * (1.0 - t));
                double sigma = Math.max(a.somSigmaMin, a.somSigma0 * (1.0 - t) + a.somSigmaMin * t);
                Pt c = cities.get(rng.nextInt(n));
                int b = som.bmu(c.x, c.y);
                som.update(c.x, c.y, b, lr, sigma);
            }

            int[] tour = decodeTourByBMU(cities, som);
            decodedPos = new int[n];
            for (int k = 0; k < n; k++) decodedPos[tour[k]] = k;
        }

        double[][] tau = new double[n][n];
        for (int i = 0; i < n; i++) Arrays.fill(tau[i], a.tau0);

        int[] bestTour = null;
        double bestLen = Double.POSITIVE_INFINITY;

        for (int it = 1; it <= a.iters; it++) {

            int[][] tours = new int[a.ants][n];
            double[] lens = new double[a.ants];

            for (int ant = 0; ant < a.ants; ant++) {

                boolean[] used = new boolean[n];
                int[] t = tours[ant];

                t[0] = rng.nextInt(n);
                used[t[0]] = true;

                for (int step = 1; step < n; step++) {

                    int cur = t[step - 1];
                    double sum = 0.0;
                    double[] w = new double[n];

                    for (int j = 0; j < n; j++) {
                        if (used[j]) continue;

                        double eta = 1.0 / (D[cur][j] + 1e-9);
                        double val = Math.pow(tau[cur][j], a.alpha) * Math.pow(eta, a.beta);

                        if (a.mode.equals("hybrid")) {
                            double g = fieldTerm(cur, j, decodedPos, a.somFieldSigma);
                            val *= Math.pow(g, a.gamma);
                        }

                        w[j] = val;
                        sum += val;
                    }

                    double r = rng.nextDouble() * sum;
                    double acc = 0.0;
                    int chosen = -1;

                    for (int j = 0; j < n; j++) {
                        if (used[j]) continue;
                        acc += w[j];
                        if (acc >= r) { chosen = j; break; }
                    }
                    if (chosen < 0) {
                        // fallback (should be rare)
                        for (int j = 0; j < n; j++) if (!used[j]) { chosen = j; break; }
                    }

                    t[step] = chosen;
                    used[chosen] = true;
                }

                double L = tourLen(t, D);
                lens[ant] = L;

                if (L < bestLen) {
                    bestLen = L;
                    bestTour = Arrays.copyOf(t, n);
                }
            }

            // evaporate
            double evap = 1.0 - a.rho;
            for (int i = 0; i < n; i++)
                for (int j = 0; j < n; j++)
                    tau[i][j] *= evap;

            // deposit
            for (int ant = 0; ant < a.ants; ant++) {
                double d = a.Q / lens[ant];
                int[] t = tours[ant];
                for (int k = 0; k < n; k++) {
                    int i = t[k];
                    int j = t[(k + 1) % n];
                    tau[i][j] += d;
                    tau[j][i] += d;
                }
            }

            // avg length
            double avg = 0.0;
            for (double L : lens) avg += L;
            avg /= lens.length;

            // >>>>>>> REQUIRED stdout for plots.html/pdf: iter line with best + avg
            if (it == 1 || it % a.logEvery == 0 || it == a.iters) {
                System.out.printf(Locale.US,
                        "[iter %4d/%d] mode=%s best=%.6f avg=%.6f%n",
                        it, a.iters, a.mode, bestLen, avg);
            }

            // visualizer snapshot
            if (it == 1 || it % a.vizEvery == 0 || it == a.iters) {
                viz.startSnapshot(it);
                viz.addBestTour(bestTour, bestLen);
                viz.addStats(bestLen, avg);

                // sparse pheromone edges for browser
                ArrayList<List<Integer>> edges = new ArrayList<>();
                for (int i = 0; i < n; i++) {
                    for (int j = i + 1; j < n; j++) {
                        int strength = (int) Math.round(tau[i][j] * 1000.0);
                        if (strength > 0) edges.add(Arrays.asList(i, j, strength));
                    }
                }
                viz.add("pheromone_edges", edges);

                viz.endSnapshot();
            }
        }

        // >>>>>>> REQUIRED stdout final line for BenchAllMain2 FINAL1
        System.out.printf(Locale.US, "FINAL best length: %.6f%n", bestLen);

        viz.close();
    }
}