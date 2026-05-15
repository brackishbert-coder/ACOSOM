package experiment;

import viz.VisualizationLogger;

import java.io.*;
import java.util.*;

/**
 * AntsLandscapeStdPRunner
 *
 * ROI algorithm upgrades (safe version):
 *  1) 2-opt local search (budgeted) BUT gated (only polish tours near current best)
 *  2) Soft restart on stagnation: COOL pheromone toward baseline (no hard wipe) + reseed along best tour BMU edges
 *  3) MMAS-ish clamp always, smoothing only periodically (prevents over-damping)
 *
 * Preserves:
 *  - Visualizer output schema (metadata + snapshots)
 *  - stdout patterns for plots.html + PDF parsing:
 *      [iter N] best=... avg=...
 *      FINAL best length: ...
 *      FINAL avg length: ...
 */
public class AntsLandscapeStdPRunner {

    // ------------------------ CLI ------------------------
    static class Args {
        int W = 32, H = 32, D = 2; // D=2 for (x,y) coords
        int ants = 64;
        int steps = 20000;

        double lr = 0.05;
        double sigma = 3.0;

        double pherEvap = 0.01;
        double pherDeposit = 0.10;
        double pherCap = 5.0;

        long seed = 1;

        // Heuristic SOM (ant brain)
        int hW = 8, hH = 8;
        double hLr = 0.10;
        double stdpAlpha = 0.15;
        double eligDecay = 0.92;
        double rewardScale = 1.0;

        // move / exploration
        double visitWeight = 0.05;
        double exploreEps = 0.02;
        boolean neigh8 = false;

        // decoder cadence
        int decodeEvery = 40;

        double initScale = 100.0;
        String csv = "cities.csv";

        // ---- Visualization ----
        String vizDir = "viz_data/antSTDP";
        int vizEvery = 1;              // snapshots every decode-iteration
        boolean vizCompress = false;   // keep false unless HTML supports gzip

        // ---- ROI upgrades ----
        int twoOptBudget = 2000;       // max swap checks per decode (budgeted 2-opt)
        double twoOptGateFrac = 1.10;  // ONLY run 2-opt if tour <= best * gateFrac, or best unset
        int stagnationIters = 40;      // decode-iterations without improvement -> restart
        double pherMinFrac = 0.02;     // MMAS-ish min pheromone as fraction of cap
        double smoothEps = 0.015;      // smoothing strength (applied periodically)
        int smoothEveryDecodeBlocks = 8; // apply smoothing every N decode blocks
        double restartCoolLambda = 0.35; // COOL pheromone toward baseline (not wipe)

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
                    case "--lr": a.lr = Double.parseDouble(v); break;
                    case "--sigma": a.sigma = Double.parseDouble(v); break;
                    case "--pherEvap": a.pherEvap = Double.parseDouble(v); break;
                    case "--pherDeposit": a.pherDeposit = Double.parseDouble(v); break;
                    case "--pherCap": a.pherCap = Double.parseDouble(v); break;
                    case "--hW": a.hW = Integer.parseInt(v); break;
                    case "--hH": a.hH = Integer.parseInt(v); break;
                    case "--hLr": a.hLr = Double.parseDouble(v); break;
                    case "--stdpAlpha": a.stdpAlpha = Double.parseDouble(v); break;
                    case "--eligDecay": a.eligDecay = Double.parseDouble(v); break;
                    case "--rewardScale": a.rewardScale = Double.parseDouble(v); break;
                    case "--visitWeight": a.visitWeight = Double.parseDouble(v); break;
                    case "--exploreEps": a.exploreEps = Double.parseDouble(v); break;
                    case "--neigh8": a.neigh8 = Integer.parseInt(v) != 0; break;
                    case "--decodeEvery": a.decodeEvery = Integer.parseInt(v); break;
                    case "--initScale": a.initScale = Double.parseDouble(v); break;
                    case "--csv": a.csv = v; break;
                    case "--seed": a.seed = Long.parseLong(v); break;

                    // viz
                    case "--vizDir": a.vizDir = v; break;
                    case "--vizEvery": a.vizEvery = Integer.parseInt(v); break;
                    case "--vizCompress": a.vizCompress = Integer.parseInt(v) != 0; break;

                    // ROI overrides
                    case "--twoOptBudget": a.twoOptBudget = Integer.parseInt(v); break;
                    case "--twoOptGateFrac": a.twoOptGateFrac = Double.parseDouble(v); break;
                    case "--stagnationIters": a.stagnationIters = Integer.parseInt(v); break;
                    case "--pherMinFrac": a.pherMinFrac = Double.parseDouble(v); break;
                    case "--smoothEps": a.smoothEps = Double.parseDouble(v); break;
                    case "--smoothEveryDecodeBlocks": a.smoothEveryDecodeBlocks = Integer.parseInt(v); break;
                    case "--restartCoolLambda": a.restartCoolLambda = Double.parseDouble(v); break;

                    default: break;
                }
            }

            a.decodeEvery = Math.max(1, a.decodeEvery);
            a.pherCap = Math.max(1e-9, a.pherCap);
            a.initScale = Math.max(1e-9, a.initScale);
            a.exploreEps = Math.max(0.0, Math.min(1.0, a.exploreEps));
            a.vizEvery = Math.max(1, a.vizEvery);

            a.twoOptBudget = Math.max(0, a.twoOptBudget);
            a.twoOptGateFrac = Math.max(1.0, a.twoOptGateFrac);
            a.stagnationIters = Math.max(1, a.stagnationIters);
            a.pherMinFrac = Math.max(0.0, Math.min(0.5, a.pherMinFrac));
            a.smoothEps = Math.max(0.0, Math.min(0.25, a.smoothEps));
            a.smoothEveryDecodeBlocks = Math.max(1, a.smoothEveryDecodeBlocks);
            a.restartCoolLambda = Math.max(0.0, Math.min(0.95, a.restartCoolLambda));

            return a;
        }
    }

    // ------------------------ Utilities ------------------------

    static double clamp01(double x) { return (x < 0) ? 0 : (x > 1 ? 1 : x); }

    static double l2(double[] a, double[] b) {
        double dx = a[0] - b[0], dy = a[1] - b[1];
        return Math.sqrt(dx * dx + dy * dy);
    }

    static int uniqueEdgesInTour(int[] tour) {
        if (tour == null || tour.length < 2) return 0;
        int n = tour.length;
        HashSet<Long> set = new HashSet<>(n * 2);
        for (int k = 0; k < n; k++) {
            int a = tour[k];
            int b = tour[(k + 1) % n];
            int i = Math.min(a, b);
            int j = Math.max(a, b);
            long key = (((long) i) << 32) | (j & 0xffffffffL);
            set.add(key);
        }
        return set.size(); // for a valid Hamiltonian cycle, should be n
    }

    static double tourLenIdx(int[] tour, double[][] cities) {
        double s = 0.0;
        for (int i = 0; i < tour.length; i++) {
            s += l2(cities[tour[i]], cities[tour[(i + 1) % tour.length]]);
        }
        return s;
    }

    // ------------------------ City CSV ------------------------

    static double[][] readCitiesFromCsv(String path) throws IOException {
        List<double[]> pts = new ArrayList<>();
        try (BufferedReader br = new BufferedReader(new FileReader(path))) {
            for (String line; (line = br.readLine()) != null;) {
                line = line.trim();
                if (line.isEmpty()) continue;
                String[] parts = line.split("[,\\s]+");
                if (parts.length < 2) continue;
                try {
                    double x = Double.parseDouble(parts[0]);
                    double y = Double.parseDouble(parts[1]);
                    pts.add(new double[]{x, y});
                } catch (NumberFormatException ignoredHeader) {
                    // header
                }
            }
        }
        if (pts.size() < 3) throw new IllegalArgumentException("Need >= 3 cities; got " + pts.size());
        return pts.toArray(new double[0][]);
    }

    // ------------------------ Landscape SOM ------------------------

    static class LandscapeSOM {
        final int W, H, D;
        final double[][][] w;   // weights: [H][W][D]
        final double[][] pher;  // pheromone grid: [H][W]

        LandscapeSOM(int W, int H, int D, Random rng, double initScale) {
            this.W = W; this.H = H; this.D = D;
            w = new double[H][W][D];
            pher = new double[H][W];
            for (int y = 0; y < H; y++) for (int x = 0; x < W; x++) {
                for (int d = 0; d < D; d++) w[y][x][d] = rng.nextDouble() * initScale;
                pher[y][x] = 0.0;
            }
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

        void trainOne(double[] x, double lr, double sigma, int bmx, int bmy) {
            double sig2 = sigma * sigma;
            double inv2 = 1.0 / (2.0 * sig2);
            for (int y = 0; y < H; y++) for (int x2 = 0; x2 < W; x2++) {
                double dx = x2 - bmx, dy = y - bmy;
                double g = Math.exp(-(dx*dx + dy*dy) * inv2);
                for (int d = 0; d < D; d++) {
                    w[y][x2][d] += lr * g * (x[d] - w[y][x2][d]);
                }
            }
        }

        void evaporate(double evap) {
            for (int y = 0; y < H; y++) for (int x = 0; x < W; x++) pher[y][x] *= evap;
        }

        void clamp(double pherMin, double pherMax) {
            for (int y = 0; y < H; y++) for (int x = 0; x < W; x++) {
                double p = pher[y][x];
                if (p < pherMin) p = pherMin;
                if (p > pherMax) p = pherMax;
                pher[y][x] = p;
            }
        }

        void smoothToward(double baseline, double eps) {
            if (eps <= 0) return;
            for (int y = 0; y < H; y++) for (int x = 0; x < W; x++) {
                pher[y][x] = (1.0 - eps) * pher[y][x] + eps * baseline;
            }
        }

        void deposit(int x, int y, double amt, double cap) {
            pher[y][x] += amt;
            if (pher[y][x] > cap) pher[y][x] = cap;
        }

        void depositLine(int x0, int y0, int x1, int y1, double amt, double cap) {
            // Bresenham
            int dx = Math.abs(x1 - x0), sx = x0 < x1 ? 1 : -1;
            int dy = -Math.abs(y1 - y0), sy = y0 < y1 ? 1 : -1;
            int err = dx + dy;
            int x = x0, y = y0;
            while (true) {
                if (x >= 0 && x < W && y >= 0 && y < H) deposit(x, y, amt, cap);
                if (x == x1 && y == y1) break;
                int e2 = 2 * err;
                if (e2 >= dy) { err += dy; x += sx; }
                if (e2 <= dx) { err += dx; y += sy; }
            }
        }
    }

    // ------------------------ Brain SOM (kept minimal) ------------------------

    static class BrainSOM {
        final int W, H;
        final double[][][] w;
        final double[][] elig;

        BrainSOM(int W, int H, int D, Random rng) {
            this.W = W; this.H = H;
            w = new double[H][W][D];
            elig = new double[H][W];
            for (int y = 0; y < H; y++) for (int x = 0; x < W; x++) {
                for (int d = 0; d < D; d++) w[y][x][d] = rng.nextDouble();
                elig[y][x] = 0.0;
            }
        }

        int[] bmu(double[] x) {
            int bx = 0, by = 0;
            double best = Double.POSITIVE_INFINITY;
            for (int y = 0; y < H; y++) for (int x2 = 0; x2 < W; x2++) {
                double dist = 0;
                for (int d = 0; d < x.length; d++) {
                    double diff = x[d] - w[y][x2][d];
                    dist += diff * diff;
                }
                if (dist < best) { best = dist; bx = x2; by = y; }
            }
            return new int[]{bx, by};
        }

        void preSpike(double[] x, double lr, int bmx, int bmy) {
            for (int y = 0; y < H; y++) for (int x2 = 0; x2 < W; x2++) {
                double gain = (x2 == bmx && y == bmy) ? 1.0 : 0.1;
                for (int d = 0; d < x.length; d++) {
                    w[y][x2][d] += lr * gain * (x[d] - w[y][x2][d]);
                }
            }
            elig[bmy][bmx] += 1.0;
        }

        void postSpikeReward(double reward, double stdpAlpha) {
            // keep small — avoid exploding weights
            for (int y = 0; y < H; y++) for (int x = 0; x < W; x++) {
                w[y][x][0] += stdpAlpha * reward * elig[y][x] * 0.0001;
            }
        }

        void decayElig(double decay) {
            for (int y = 0; y < H; y++) for (int x = 0; x < W; x++) elig[y][x] *= decay;
        }

        void resetElig() {
            for (int y = 0; y < H; y++) for (int x = 0; x < W; x++) elig[y][x] = 0.0;
        }
    }

    // ------------------------ Ant ------------------------

    static class Ant {
        int x, y;
        int[][] visits;
        BrainSOM brain;

        Ant(int x, int y, int W, int H, BrainSOM brain) {
            this.x = x; this.y = y;
            this.brain = brain;
            visits = new int[H][W];
        }

        void reset(Random rng, int W, int H) {
            x = rng.nextInt(W);
            y = rng.nextInt(H);
            for (int yy = 0; yy < H; yy++) Arrays.fill(visits[yy], 0);
            brain.resetElig();
        }
    }

    // ------------------------ 2-opt (budgeted) ------------------------

    static int[] twoOptBudgeted(int[] tour, double[][] cities, int budget) {
        if (tour == null || tour.length < 4 || budget <= 0) return tour;

        int n = tour.length;
        int[] t = Arrays.copyOf(tour, n);

        int checks = 0;
        boolean improved = true;

        while (improved && checks < budget) {
            improved = false;
            for (int i = 1; i < n - 2 && checks < budget; i++) {
                int a = t[i - 1];
                int b = t[i];
                double[] A = cities[a];
                double[] B = cities[b];

                for (int k = i + 1; k < n - 1 && checks < budget; k++) {
                    int c = t[k];
                    int d = t[k + 1];
                    double[] C = cities[c];
                    double[] D = cities[d];

                    checks++;

                    double before = l2(A, B) + l2(C, D);
                    double after  = l2(A, C) + l2(B, D);

                    if (after + 1e-12 < before) {
                        // reverse segment [i..k]
                        for (int p = i, q = k; p < q; p++, q--) {
                            int tmp = t[p]; t[p] = t[q]; t[q] = tmp;
                        }
                        improved = true;
                    }
                }
            }
        }
        return t;
    }

    // ------------------------ Decoding (angle sort of BMUs) ------------------------

    static int[] decodeTourByAngle(int[][] bmus, int W, int H) {
        Integer[] cityIdx = new Integer[bmus.length];
        for (int i = 0; i < bmus.length; i++) cityIdx[i] = i;

        Arrays.sort(cityIdx, (aIdx, bIdx) -> {
            int[] bA = bmus[aIdx];
            int[] bB = bmus[bIdx];
            double angA = Math.atan2(bA[1] - (H / 2.0), bA[0] - (W / 2.0));
            double angB = Math.atan2(bB[1] - (H / 2.0), bB[0] - (W / 2.0));
            return Double.compare(angA, angB);
        });

        int[] tour = new int[bmus.length];
        for (int i = 0; i < cityIdx.length; i++) tour[i] = cityIdx[i];
        return tour;
    }

    // ------------------------ Soft restart helpers ------------------------

    static void coolPheromoneToward(LandscapeSOM land, double baseline, double lambda) {
        // pher = (1-lambda)*pher + lambda*baseline
        for (int y = 0; y < land.H; y++) for (int x = 0; x < land.W; x++) {
            land.pher[y][x] = (1.0 - lambda) * land.pher[y][x] + lambda * baseline;
        }
    }

    static void reseedPheromoneAlongBest(LandscapeSOM land, int[] bestTour, int[][] bestBmus,
                                        double seedAmt, double cap) {
        if (bestTour == null || bestTour.length < 2 || bestBmus == null) return;

        for (int i = 0; i < bestTour.length; i++) {
            int a = bestTour[i];
            int b = bestTour[(i + 1) % bestTour.length];

            int ax = bestBmus[a][0], ay = bestBmus[a][1];
            int bx = bestBmus[b][0], by = bestBmus[b][1];

            land.deposit(ax, ay, seedAmt, cap);
            land.deposit(bx, by, seedAmt, cap);
            land.depositLine(ax, ay, bx, by, seedAmt * 0.25, cap);
        }
    }

    // ------------------------ MAIN ------------------------

    public static void main(String[] argv) throws Exception {
        Args a = Args.parse(argv);
        Random rng = new Random(a.seed);

        // Cities
        double[][] cities = readCitiesFromCsv(a.csv);

        LandscapeSOM land = new LandscapeSOM(a.W, a.H, a.D, rng, a.initScale);

        // Ants with brains
        Ant[] ants = new Ant[a.ants];
        for (int i = 0; i < a.ants; i++) {
            int ax = rng.nextInt(a.W), ay = rng.nextInt(a.H);
            BrainSOM brain = new BrainSOM(a.hW, a.hH, 5, rng);
            ants[i] = new Ant(ax, ay, a.W, a.H, brain);
        }

        // ---- Visualization logger ----
        VisualizationLogger viz = new VisualizationLogger(a.vizDir, a.vizEvery, a.vizCompress);
        viz.logCities(cities);

        Map<String, Object> cfg = new LinkedHashMap<>();
        cfg.put("algorithm", "AntsLandscapeSTDP");
        cfg.put("csv", a.csv);
        cfg.put("seed", a.seed);
        cfg.put("W", a.W); cfg.put("H", a.H); cfg.put("D", a.D);
        cfg.put("ants", a.ants);
        cfg.put("steps", a.steps);
        cfg.put("decodeEvery", a.decodeEvery);
        cfg.put("lr", a.lr);
        cfg.put("sigma", a.sigma);
        cfg.put("pherEvap", a.pherEvap);
        cfg.put("pherDeposit", a.pherDeposit);
        cfg.put("pherCap", a.pherCap);
        cfg.put("hW", a.hW); cfg.put("hH", a.hH);
        cfg.put("hLr", a.hLr);
        cfg.put("stdpAlpha", a.stdpAlpha);
        cfg.put("eligDecay", a.eligDecay);
        cfg.put("rewardScale", a.rewardScale);
        cfg.put("visitWeight", a.visitWeight);
        cfg.put("exploreEps", a.exploreEps);
        cfg.put("neigh8", a.neigh8);
        cfg.put("initScale", a.initScale);

        // ROI config
        cfg.put("twoOptBudget", a.twoOptBudget);
        cfg.put("twoOptGateFrac", a.twoOptGateFrac);
        cfg.put("stagnationIters", a.stagnationIters);
        cfg.put("pherMinFrac", a.pherMinFrac);
        cfg.put("smoothEps", a.smoothEps);
        cfg.put("smoothEveryDecodeBlocks", a.smoothEveryDecodeBlocks);
        cfg.put("restartCoolLambda", a.restartCoolLambda);

        cfg.put("vizEvery", a.vizEvery);
        cfg.put("vizCompress", a.vizCompress);
        viz.logConfig(cfg);

        double sigma = a.sigma;

        double bestDist = Double.POSITIVE_INFINITY;
        double sumDist = 0.0;
        int distSamples = 0;

        int[] bestTour = null;
        int[][] bestBmus = null;

        int stagnation = 0;

        // MMAS-ish grid params
        final double pherMin = a.pherCap * a.pherMinFrac;
        final double pherMax = a.pherCap;

        // neighborhood
        final int[][] nbrs4 = new int[][]{{1,0},{-1,0},{0,1},{0,-1}};
        final int[][] nbrs8 = new int[][]{{1,0},{-1,0},{0,1},{0,-1},{1,1},{1,-1},{-1,1},{-1,-1}};

        for (int t = 1; t <= a.steps; t++) {

            // Mild sigma anneal
            sigma = Math.max(0.8, sigma * 0.99995);

            // Evap pheromone (fade)
            land.evaporate(1.0 - a.pherEvap);

            // ROI #3: clamp always (MMAS-ish stability)
            land.clamp(pherMin, pherMax);

            // ROI #3: smoothing only periodically (don’t over-damp)
            if (t % (a.decodeEvery * a.smoothEveryDecodeBlocks) == 0) {
                land.smoothToward(pherMin, a.smoothEps);
            }

            for (Ant ant : ants) {

                // Pick a target city
                double[] targetCity = cities[rng.nextInt(cities.length)];

                // BMU of the target
                int[] b = land.bmu(targetCity);

                int[][] nbrs = a.neigh8 ? nbrs8 : nbrs4;

                int[] candX = new int[nbrs.length];
                int[] candY = new int[nbrs.length];
                int candN = 0;
                for (int[] dxy : nbrs) {
                    int nx = ant.x + dxy[0], ny = ant.y + dxy[1];
                    if (nx < 0 || ny < 0 || nx >= a.W || ny >= a.H) continue;
                    candX[candN] = nx;
                    candY[candN] = ny;
                    candN++;
                }
                if (candN == 0) { candN = 1; candX[0] = ant.x; candY[0] = ant.y; }

                int bestNx, bestNy;

                // epsilon exploration
                if (rng.nextDouble() < a.exploreEps) {
                    int rIdx = rng.nextInt(candN);
                    bestNx = candX[rIdx];
                    bestNy = candY[rIdx];
                } else {
                    double bestScore = -1e18;
                    bestNx = ant.x; bestNy = ant.y;
                    for (int ii = 0; ii < candN; ii++) {
                        int nx = candX[ii], ny = candY[ii];
                        double ph = land.pher[ny][nx];

                        // visit penalty
                        double vpen = 1.0 / (1.0 + ant.visits[ny][nx]);

                        // score: pheromone + diversity pressure
                        double score = ph + a.visitWeight * vpen;
                        if (score > bestScore) { bestScore = score; bestNx = nx; bestNy = ny; }
                    }
                }

                // reward for moving closer to target BMU
                double distHere = Math.hypot(ant.x - b[0], ant.y - b[1]);
                double distNext = Math.hypot(bestNx - b[0], bestNy - b[1]);

                // Brain features
                double[] feat = new double[]{
                        1.0 - clamp01(distNext / 100.0),
                        clamp01(land.pher[bestNy][bestNx] / Math.max(1e-9, a.pherCap)),
                        1.0 / (1.0 + ant.visits[bestNy][bestNx]),
                        1.0 - clamp01(Math.abs(distNext - distHere) / 10.0),
                        0.0
                };

                int[] bb = ant.brain.bmu(feat);
                ant.brain.preSpike(feat, a.hLr, bb[0], bb[1]);

                // Move
                ant.x = bestNx; ant.y = bestNy;
                ant.visits[ant.y][ant.x]++;

                // Deposit pheromone
                land.deposit(ant.x, ant.y, a.pherDeposit, a.pherCap);

                // Train landscape toward target
                int[] lbmu = land.bmu(targetCity);
                land.trainOne(targetCity, a.lr, sigma, lbmu[0], lbmu[1]);

                double reward = (distHere - distNext) * a.rewardScale;
                ant.brain.postSpikeReward(reward, a.stdpAlpha);
                ant.brain.decayElig(a.eligDecay);
            }

            // ==========================
            // Decode every N steps
            // ==========================
            if (t % a.decodeEvery == 0) {

                int iter = t / a.decodeEvery;

                // BMUs for each city
                int[][] bmus = new int[cities.length][2];
                for (int i = 0; i < cities.length; i++) {
                    int[] bm = land.bmu(cities[i]);
                    bmus[i][0] = bm[0];
                    bmus[i][1] = bm[1];
                }

                // Initial decode
                int[] tour = decodeTourByAngle(bmus, a.W, a.H);

                // Score pre-2opt
                double tourDist0 = tourLenIdx(tour, cities);

                // ROI #1: gated 2-opt (only if near current best, or no best yet)
                boolean doTwoOpt = (a.twoOptBudget > 0) &&
                        (bestTour == null || !Double.isFinite(bestDist) || tourDist0 <= bestDist * a.twoOptGateFrac);

                if (doTwoOpt) {
                    tour = twoOptBudgeted(tour, cities, a.twoOptBudget);
                }

                double tourDist = doTwoOpt ? tourLenIdx(tour, cities) : tourDist0;

                double prevBest = bestDist;

                if (tourDist + 1e-12 < bestDist) {
                    bestDist = tourDist;
                    bestTour = Arrays.copyOf(tour, tour.length);
                    bestBmus = bmus; // store alignment for reseeding
                    stagnation = 0;
                } else {
                    stagnation++;
                }

                sumDist += tourDist;
                distSamples++;
                double avgDist = sumDist / distSamples;

                double dBest = (Double.isFinite(prevBest) && Double.isFinite(bestDist)) ? (prevBest - bestDist) : 0.0;

                // stdout for plots.html / PDF
                int ue = uniqueEdgesInTour(bestTour);
                System.out.printf(Locale.US,
                        "[iter %d] best=%.6f avg=%.6f dBest=%.6f uniqueEdges(bestTour)=%d twoOpt=%s%n",
                        iter, bestDist, avgDist, dBest, ue, doTwoOpt ? "Y" : "N");

                // ROI #2: soft restart on stagnation (cool + reseed)
                if (stagnation >= a.stagnationIters && bestTour != null && bestBmus != null) {

                    // COOL toward baseline (do not wipe)
                    coolPheromoneToward(land, pherMin, a.restartCoolLambda);

                    // Reseed along best edges
                    reseedPheromoneAlongBest(land, bestTour, bestBmus,
                            /*seedAmt*/ a.pherDeposit * 6.0,
                            /*cap*/ a.pherCap);

                    // Randomize ants + clear visit memories
                    for (Ant ant : ants) ant.reset(rng, a.W, a.H);

                    stagnation = 0;
                    System.out.printf(Locale.US, "[restart %d] cool+reseed best=%.6f%n", iter, bestDist);
                }

                // ---- Viz snapshot ----
                viz.startSnapshot(iter);
                viz.addBestTour(bestTour, bestDist);
                viz.addStats(bestDist, avgDist);
                viz.add("pheromone_grid", land.pher);
                viz.add("bmus", bmus);
                viz.endSnapshot();
            }
        }

        double finalBest = (distSamples > 0) ? bestDist : Double.NaN;
        double finalAvg  = (distSamples > 0) ? (sumDist / distSamples) : Double.NaN;

        // stdout finals for plots.html / PDF
        System.out.printf(Locale.US, "FINAL best length: %.4f%n", finalBest);
        System.out.printf(Locale.US, "FINAL avg length: %.4f%n", finalAvg);

        viz.close();
    }
}