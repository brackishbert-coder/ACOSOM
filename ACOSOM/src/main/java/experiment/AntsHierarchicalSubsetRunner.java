package experiment;

import viz.VisualizationLogger;

import java.io.*;
import java.util.*;

/**
 * AntsHierarchicalSubsetRunnerViz
 *
 * Based on AntsHierarchicalSubsetRunner, but writes visualization data to:
 *   viz_data/hierSubset/
 *     metadata.json   (cities + config)
 *     summary.json
 *     snapshots/snapshot_XXXXX.json
 *
 * Snapshot schema (per decode iteration):
 *   iteration, timestamp,
 *   best_tour (int[]),
 *   best_length, avg_length,
 *   som_weights (double[H][W][2]),
 *   bmus (int[nCities][2])  // city -> (x,y) in SOM grid
 *
 * This is NOT pheromone-based. The HTML visualizer renders the SOM weight field.
 */
public class AntsHierarchicalSubsetRunner {

    static class Args {
        int W = 32, H = 32, D = 2;
        int ants = 32;
        int steps = 20000;
        int lW = 10, lH = 10;
        int syncEvery = 40;
        double syncAlphaUp = 0.20;
        double syncAlphaDown = 0.30;
        double lr = 0.04;
        double sigma = 2.5;
        double sigmaMin = 0.8;
        double sigmaDecay = 0.99995;
        double globalLrScale = 0.25;
        double initScale = 100.0;
        int iterEvery = 40;
        String csv = "cities.csv";
        long seed = 2;
        
        // Viz
        String vizDir = "viz_data/hierSubset";
        int vizEvery = 1;            // snapshots every decode-iter
        boolean vizCompress = false; // keep false unless HTML supports gzip

        static Args parse(String[] argv) {
            Args a = new Args();
            for (int i = 0; i < argv.length; i++) {
                String k = argv[i];
                String v = (i + 1 < argv.length) ? argv[i + 1] : null;
                if (!k.startsWith("--") || v == null || v.startsWith("--")) continue;
                i++;
                switch (k) {
                    case "--W": a.W = Integer.parseInt(v); break;
                    case "--H": a.H = Integer.parseInt(v); break;
                    case "--ants": a.ants = Integer.parseInt(v); break;
                    case "--steps": a.steps = Integer.parseInt(v); break;
                    case "--syncEvery": a.syncEvery = Integer.parseInt(v); break;
                    case "--iterEvery": a.iterEvery = Integer.parseInt(v); break;
                    case "--lW": a.lW = Integer.parseInt(v); break;
                    case "--lH": a.lH = Integer.parseInt(v); break;
                    case "--lr": a.lr = Double.parseDouble(v); break;
                    case "--sigma": a.sigma = Double.parseDouble(v); break;
                    case "--sigmaMin": a.sigmaMin = Double.parseDouble(v); break;
                    case "--sigmaDecay": a.sigmaDecay = Double.parseDouble(v); break;
                    case "--globalLrScale": a.globalLrScale = Double.parseDouble(v); break;
                    case "--syncAlphaUp": a.syncAlphaUp = Double.parseDouble(v); break;
                    case "--syncAlphaDown": a.syncAlphaDown = Double.parseDouble(v); break;
                    case "--initScale": a.initScale = Double.parseDouble(v); break;
                    case "--csv": a.csv = v; break;
                    case "--seed": a.seed = Long.parseLong(v); break;

                    // viz
                    case "--vizDir": a.vizDir = v; break;
                    case "--vizEvery": a.vizEvery = Integer.parseInt(v); break;
                    case "--vizCompress": a.vizCompress = Integer.parseInt(v) != 0; break;

                    default: break;
                }
            }
            a.iterEvery = Math.max(1, a.iterEvery);
            a.syncEvery = Math.max(1, a.syncEvery);
            a.sigmaMin = Math.max(1e-9, a.sigmaMin);
            a.sigmaDecay = Math.max(0.0, Math.min(1.0, a.sigmaDecay));
            a.globalLrScale = Math.max(0.0, a.globalLrScale);
            a.initScale = Math.max(1e-9, a.initScale);
            a.vizEvery = Math.max(1, a.vizEvery);
            return a;
        }
    }

    // ==============================
    // --- SIMPLE 2D SOM CLASS ---
    // ==============================
    static class SOM {
        final int W, H, D;
        final double[][][] w;

        SOM(int W, int H, int D, Random rng, double initScale) {
            this.W = W; this.H = H; this.D = D;
            w = new double[H][W][D];
            for (int y = 0; y < H; y++) for (int x = 0; x < W; x++)
                for (int d = 0; d < D; d++) w[y][x][d] = rng.nextDouble() * initScale;
        }

        int[] bmu(double[] x) {
            int bx = 0, by = 0;
            double best = Double.POSITIVE_INFINITY;
            for (int y = 0; y < H; y++) for (int x2 = 0; x2 < W; x2++) {
                double dist = 0;
                for (int d = 0; d < D; d++) {
                    double diff = x[d] - w[y][x2][d];
                    dist += diff * diff;
                }
                if (dist < best) { best = dist; bx = x2; by = y; }
            }
            return new int[]{bx, by};
        }

        void train(double[] x, double lr, double sigma, int bmx, int bmy) {
            double sig2 = sigma * sigma;
            for (int y = 0; y < H; y++) for (int x2 = 0; x2 < W; x2++) {
                double dx = x2 - bmx, dy = y - bmy;
                double g = Math.exp(-(dx*dx + dy*dy) / (2.0 * sig2));
                for (int d = 0; d < D; d++) {
                    w[y][x2][d] += lr * g * (x[d] - w[y][x2][d]);
                }
            }
        }
    }

    // ==============================
    // --- ANT + LOCAL SOM ---
    // ==============================
    static class Ant {
        int gx, gy;
        SOM local;
        int offsetX, offsetY;
        Ant(int gx, int gy, SOM local, int offsetX, int offsetY) {
            this.gx = gx; this.gy = gy;
            this.local = local;
            this.offsetX = offsetX;
            this.offsetY = offsetY;
        }
    }

    // ==============================
    // --- CSV LOAD (CITIES) ---
    // ==============================
    static double[][] readCitiesFromCsv(String path) throws IOException {
        List<double[]> pts = new ArrayList<>();
        try (BufferedReader br = new BufferedReader(new FileReader(path))) {
            String line;
            while ((line = br.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty()) continue;
                String[] parts = line.split("[,\\s]+");
                if (parts.length < 2) continue;
                try {
                    double x = Double.parseDouble(parts[0]);
                    double y = Double.parseDouble(parts[1]);
                    pts.add(new double[]{x, y});
                } catch (NumberFormatException ignoredHeader) {
                    // header line
                }
            }
        }
        if (pts.size() < 3) throw new IllegalArgumentException("Need >= 3 cities; got " + pts.size());
        return pts.toArray(new double[0][]);
    }

    // ==============================
    // --- SYNC FUNCTIONS ---
    // ==============================
    static void syncGlobalToLocal(Ant ant, SOM global, Args a) {
        for (int ly = 0; ly < ant.local.H; ly++) for (int lx = 0; lx < ant.local.W; lx++) {
            int gx = (lx + ant.offsetX + global.W) % global.W;
            int gy = (ly + ant.offsetY + global.H) % global.H;
            for (int d = 0; d < a.D; d++) ant.local.w[ly][lx][d] = global.w[gy][gx][d];
        }
    }

    static void syncLocalToGlobal(Ant ant, SOM global, Args a) {
        for (int ly = 0; ly < ant.local.H; ly++) for (int lx = 0; lx < ant.local.W; lx++) {
            int gx = (lx + ant.offsetX + global.W) % global.W;
            int gy = (ly + ant.offsetY + global.H) % global.H;

            for (int d = 0; d < a.D; d++) {
                double gVal = global.w[gy][gx][d];
                double lVal = ant.local.w[ly][lx][d];

                double alpha = (Math.abs(lVal - gVal) > 1e-6) ? a.syncAlphaUp : a.syncAlphaDown;
                global.w[gy][gx][d] = gVal + alpha * (lVal - gVal);
            }
        }
    }

    // ==============================
    // --- TOUR DECODING: returns order + length ---
    // ==============================
    static class DecodeResult {
        final int[] tour;
        final double length;
        final int[][] bmus;
        DecodeResult(int[] tour, double length, int[][] bmus) {
            this.tour = tour;
            this.length = length;
            this.bmus = bmus;
        }
    }

    static DecodeResult decodeTour(double[][] cities, SOM global) {
        int n = cities.length;
        Integer[] idx = new Integer[n];
        int[][] bmus = new int[n][2];

        for (int i = 0; i < n; i++) {
            idx[i] = i;
            int[] b = global.bmu(cities[i]);
            bmus[i][0] = b[0];
            bmus[i][1] = b[1];
        }

        Arrays.sort(idx, (aIdx, bIdx) -> {
            int[] bA = bmus[aIdx];
            int[] bB = bmus[bIdx];
            double angA = Math.atan2(bA[1] - (global.H / 2.0), bA[0] - (global.W / 2.0));
            double angB = Math.atan2(bB[1] - (global.H / 2.0), bB[0] - (global.W / 2.0));
            return Double.compare(angA, angB);
        });

        int[] tour = new int[n];
        for (int i = 0; i < n; i++) tour[i] = idx[i];

        double dist = 0;
        for (int i = 0; i < n; i++) {
            double[] A = cities[tour[i]];
            double[] B = cities[tour[(i + 1) % n]];
            double dx = A[0] - B[0], dy = A[1] - B[1];
            dist += Math.sqrt(dx * dx + dy * dy);
        }

        return new DecodeResult(tour, dist, bmus);
    }

    // ==============================
    // --- MAIN ---
    // ==============================
    public static void main(String[] argv) throws IOException {
        Args a = Args.parse(argv);
        Random rng = new Random(a.seed);

        double[][] cities = readCitiesFromCsv(a.csv);
        a.D = 2;

        SOM global = new SOM(a.W, a.H, a.D, rng, a.initScale);

        Ant[] ants = new Ant[a.ants];
        for (int i = 0; i < a.ants; i++) {
            int gx = rng.nextInt(a.W), gy = rng.nextInt(a.H);
            SOM local = new SOM(a.lW, a.lH, a.D, rng, a.initScale);
            ants[i] = new Ant(gx, gy, local, gx - a.lW / 2, gy - a.lH / 2);
            syncGlobalToLocal(ants[i], global, a);
        }

        // ---- Viz logger ----
        VisualizationLogger viz = new VisualizationLogger(a.vizDir, a.vizEvery, a.vizCompress);
        viz.logCities(cities);

        Map<String, Object> cfg = new LinkedHashMap<>();
        cfg.put("algorithm", "AntsHierarchicalSubset");
        cfg.put("csv", a.csv);
        cfg.put("seed", a.seed);
        cfg.put("W", a.W); cfg.put("H", a.H);
        cfg.put("lW", a.lW); cfg.put("lH", a.lH);
        cfg.put("ants", a.ants);
        cfg.put("steps", a.steps);
        cfg.put("iterEvery", a.iterEvery);
        cfg.put("syncEvery", a.syncEvery);
        cfg.put("lr", a.lr);
        cfg.put("sigma", a.sigma);
        cfg.put("sigmaMin", a.sigmaMin);
        cfg.put("sigmaDecay", a.sigmaDecay);
        cfg.put("globalLrScale", a.globalLrScale);
        cfg.put("syncAlphaUp", a.syncAlphaUp);
        cfg.put("syncAlphaDown", a.syncAlphaDown);
        cfg.put("initScale", a.initScale);
        cfg.put("vizEvery", a.vizEvery);
        cfg.put("vizCompress", a.vizCompress);
        viz.logConfig(cfg);

        double bestDist = Double.POSITIVE_INFINITY;
        double sumDist = 0.0;
        int distSamples = 0;
        int[] bestTour = null;

        double sigma = a.sigma;

        for (int t = 1; t <= a.steps; t++) {
            sigma = Math.max(a.sigmaMin, sigma * a.sigmaDecay);

            for (Ant ant : ants) {
                double[] x = cities[rng.nextInt(cities.length)];

                int[] lb = ant.local.bmu(x);
                ant.local.train(x, a.lr, sigma, lb[0], lb[1]);

                int[] gb = global.bmu(x);
                global.train(x, a.lr * a.globalLrScale, sigma, gb[0], gb[1]);
            }

            if (t % a.syncEvery == 0) {
                for (Ant ant : ants) {
                    syncLocalToGlobal(ant, global, a);
                    syncGlobalToLocal(ant, global, a);
                }
            }

            if (t % a.iterEvery == 0) {
                DecodeResult dec = decodeTour(cities, global);
                double currentDist = dec.length;

                if (currentDist < bestDist) {
                    bestDist = currentDist;
                    bestTour = Arrays.copyOf(dec.tour, dec.tour.length);
                }
                sumDist += currentDist;
                distSamples++;

                double avgDist = sumDist / distSamples;
                int iter = t / a.iterEvery;

                // Bench stdout
                System.out.printf(Locale.US, "[iter %d] best=%.4f avg=%.4f%n", iter, bestDist, avgDist);

                // Viz snapshot
                viz.startSnapshot(iter);
                viz.addBestTour(bestTour, bestDist);
                viz.addStats(bestDist, avgDist);
                viz.add("som_weights", global.w); // [H][W][2]
                viz.add("bmus", dec.bmus);        // [nCities][2]
                viz.endSnapshot();
            }
        }

        double finalBest = (distSamples > 0) ? bestDist : Double.NaN;
        double finalAvg  = (distSamples > 0) ? (sumDist / distSamples) : Double.NaN;

        System.out.printf(Locale.US, "FINAL best length: %.4f%n", finalBest);
        System.out.printf(Locale.US, "FINAL avg length: %.4f%n", finalAvg);
        System.out.println("Done.");

        viz.close();
    }
}