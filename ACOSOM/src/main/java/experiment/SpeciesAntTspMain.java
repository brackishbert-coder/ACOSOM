package experiment;

import viz.VisualizationLogger;

import java.io.*;
import java.util.*;

/**
 * SpeciesAntTspMainViz
 *
 * Same algorithm as SpeciesAntTspMain, but with VisualizationLogger output:
 *   viz_data/species/
 *     metadata.json
 *     summary.json
 *     snapshots/snapshot_XXXXX.json(.gz optional)
 *
 * Compatible with the existing aco_visualizer.html as long as it points DATA_DIR to viz_data/species.
 */
public class SpeciesAntTspMain {

    // -------------------------- CLI --------------------------

    static class Args {
        int n = 40;
        String csv = "";
        long seed = 1;

        int iters = 400;
        int ants = 30;

        // pheromone
        double alpha = 1.0;
        double beta  = 2.5;
        double rho   = 0.15;  // evaporation
        double qStep = 1.0;   // per-step deposit

        // pheromone clamps / elitism (Max-Min style)
        double tau0 = 1.0;
        double tauMin = 0.05;
        double tauMax = 5.0;      // <=0 disables
        double qTour = 0.0;       // extra deposit per tour edge (0 disables)
        double eliteWeight = 1.0;
        int stagnationIters = 0;
        boolean localDeposit = true;

        // local vision / candidates
        int candK = 25;

        // "species" action bins
        int bins = 6;
        double terrainBias = 0.0;

        // policy learning
        double prefLr = 0.10;
        double explore0 = 2.5;
        double exploreMin = 0.6;

        // feature discretization
        int featBins = 6;

        // ---- Visualization ----
        String vizDir = "viz_data/species";
        int vizEvery = 10;
        boolean vizCompress = false;      // keep false unless HTML supports gzip
        double vizPherThreshold = 0.1;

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

                    case "--alpha": a.alpha = Double.parseDouble(v); i++; break;
                    case "--beta": a.beta = Double.parseDouble(v); i++; break;
                    case "--rho": a.rho = Double.parseDouble(v); i++; break;
                    case "--qStep": a.qStep = Double.parseDouble(v); i++; break;

                    case "--tau0": a.tau0 = Double.parseDouble(v); i++; break;
                    case "--tauMin": a.tauMin = Double.parseDouble(v); i++; break;
                    case "--tauMax": a.tauMax = Double.parseDouble(v); i++; break;
                    case "--qTour": a.qTour = Double.parseDouble(v); i++; break;
                    case "--eliteWeight": a.eliteWeight = Double.parseDouble(v); i++; break;
                    case "--stagnationIters": a.stagnationIters = Integer.parseInt(v); i++; break;
                    case "--localDeposit": a.localDeposit = Integer.parseInt(v) != 0; i++; break;

                    case "--candK": a.candK = Integer.parseInt(v); i++; break;
                    case "--bins": a.bins = Integer.parseInt(v); i++; break;

                    case "--prefLr": a.prefLr = Double.parseDouble(v); i++; break;
                    case "--explore0": a.explore0 = Double.parseDouble(v); i++; break;
                    case "--exploreMin": a.exploreMin = Double.parseDouble(v); i++; break;

                    case "--featBins": a.featBins = Integer.parseInt(v); i++; break;
                    case "--nearBias": a.terrainBias = Double.parseDouble(v); i++; break;

                    // viz
                    case "--vizDir": a.vizDir = v; i++; break;
                    case "--vizEvery": a.vizEvery = Integer.parseInt(v); i++; break;
                    case "--vizCompress": a.vizCompress = Integer.parseInt(v) != 0; i++; break;
                    case "--vizPherThreshold": a.vizPherThreshold = Double.parseDouble(v); i++; break;

                    default: break;
                }
            }

            a.candK = Math.max(3, a.candK);
            a.bins = Math.max(2, a.bins);
            a.featBins = Math.max(3, a.featBins);
            a.terrainBias = clamp(a.terrainBias, 0.0, 1.0);

            a.tau0 = Math.max(1e-9, a.tau0);
            a.tauMin = Math.max(0.0, a.tauMin);
            a.tauMax = (a.tauMax <= 0.0) ? Double.POSITIVE_INFINITY : a.tauMax;
            a.eliteWeight = Math.max(0.0, a.eliteWeight);
            a.stagnationIters = Math.max(0, a.stagnationIters);

            a.vizEvery = Math.max(1, a.vizEvery);
            return a;
        }
    }

    // -------------------------- Data --------------------------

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
                    // header
                }
            }
        }
        if (pts.size() < 3) throw new IllegalArgumentException("Need >= 3 cities; got " + pts.size());
        return pts;
    }

    static List<Pt> genCities(int n, long seed, double spread) {
        Random r = new Random(seed);
        List<Pt> pts = new ArrayList<>(n);
        for (int i = 0; i < n; i++) pts.add(new Pt(r.nextDouble() * spread, r.nextDouble() * spread));
        return pts;
    }

    static double[][] buildD(List<Pt> cities) {
        int n = cities.size();
        double[][] D = new double[n][n];
        for (int i = 0; i < n; i++) {
            for (int j = i + 1; j < n; j++) {
                Pt a = cities.get(i), b = cities.get(j);
                double d = Math.hypot(a.x - b.x, a.y - b.y);
                D[i][j] = D[j][i] = d;
            }
        }
        return D;
    }

    static double[][] citiesToArray(List<Pt> cities) {
        double[][] arr = new double[cities.size()][2];
        for (int i = 0; i < cities.size(); i++) {
            arr[i][0] = cities.get(i).x;
            arr[i][1] = cities.get(i).y;
        }
        return arr;
    }

    // -------------------------- Nearest lists --------------------------

    static int[][] nearestList(double[][] D, int K) {
        int n = D.length;
        int[][] nn = new int[n][];
        for (int i = 0; i < n; i++) {
            final int ii = i;
            Integer[] idx = new Integer[n - 1];
            int p = 0;
            for (int j = 0; j < n; j++) if (j != ii) idx[p++] = j;
            Arrays.sort(idx, Comparator.comparingDouble(j -> D[ii][j]));
            int kk = Math.min(K, idx.length);
            nn[ii] = new int[kk];
            for (int t = 0; t < kk; t++) nn[ii][t] = idx[t];
        }
        return nn;
    }

    static int[] buildCandidates(int cur, boolean[] unvis, int[] nnCur, int candK) {
        int n = unvis.length;
        int remaining = 0;
        for (boolean b : unvis) if (b) remaining++;
        int want = Math.min(Math.min(candK, nnCur.length), remaining);

        int[] out = new int[Math.max(1, want)];
        int p = 0;

        for (int j : nnCur) {
            if (p >= want) break;
            if (unvis[j]) out[p++] = j;
        }

        if (p < want) {
            for (int j = 0; j < n && p < want; j++) {
                if (unvis[j]) {
                    boolean seen = false;
                    for (int t = 0; t < p; t++) if (out[t] == j) { seen = true; break; }
                    if (!seen) out[p++] = j;
                }
            }
        }

        if (p == out.length) return out;
        return Arrays.copyOf(out, Math.max(1, p));
    }

    // -------------------------- Policy table --------------------------

    static class PolicyTable {
        final int featBins;
        final int actions;
        final double[][] pref;

        PolicyTable(int featBins, int actions) {
            this.featBins = featBins;
            this.actions = actions;
            this.pref = new double[featBins * featBins * featBins][actions];
        }

        int state(double[] feat01) {
            int f0 = quant(feat01[0], featBins);
            int f1 = quant(feat01[1], featBins);
            int f2 = quant(feat01[2], featBins);
            return (f0 * featBins + f1) * featBins + f2;
        }

        int chooseAction(Random rng, int state, double temperature) {
            double max = -1e9;
            for (int a = 0; a < actions; a++) max = Math.max(max, pref[state][a]);

            double[] w = new double[actions];
            double sum = 0.0;
            double invT = 1.0 / Math.max(1e-9, temperature);
            for (int a = 0; a < actions; a++) {
                double z = (pref[state][a] - max) * invT;
                double e = Math.exp(Math.max(-50.0, Math.min(50.0, z)));
                w[a] = e;
                sum += e;
            }

            double r = rng.nextDouble() * sum;
            double acc = 0.0;
            for (int a = 0; a < actions; a++) {
                acc += w[a];
                if (acc >= r) return a;
            }
            return actions - 1;
        }

        void reinforce(int state, int action, double reward, double lr) {
            double r = clamp(reward, -1.0, +1.0);
            double cur = pref[state][action];
            pref[state][action] = clamp(cur + lr * (r - cur), -1.0, +1.0);
        }
    }

    // -------------------------- Movement choice --------------------------

    static class Move {
        final int next;
        final int action;
        Move(int next, int action) { this.next = next; this.action = action; }
    }

    static Move chooseNext(Random rng, int cur, int[] cands, double[][] tau, double[][] D,
                           Args a, PolicyTable policy, double[] feat, double temperature) {

        int state = policy.state(feat);
        int action = policy.chooseAction(rng, state, temperature);

        int m = cands.length;
        int binSize = Math.max(1, (int) Math.ceil(m / (double) a.bins));
        int start = action * binSize;
        int end = Math.min(m, start + binSize);
        if (start >= m) { start = Math.max(0, m - binSize); end = m; }

        int subM = Math.max(1, end - start);
        double[] w = new double[subM];
        double total = 0.0;

        for (int ii = 0; ii < subM; ii++) {
            int j = cands[start + ii];
            double d = D[cur][j];
            double eta = (d <= 0.0) ? 1e12 : (1.0 / d);
            double base = Math.pow(tau[cur][j], a.alpha) * Math.pow(eta, a.beta);

            if (a.terrainBias > 0.0) {
                double rank01 = (start + ii) / (double) Math.max(1, m - 1);
                double nb = 1.0 + a.terrainBias * (1.0 - rank01);
                base *= nb;
            }

            w[ii] = base;
            total += base;
        }

        double r = rng.nextDouble() * total;
        double acc = 0.0;
        for (int ii = 0; ii < subM; ii++) {
            acc += w[ii];
            if (acc >= r) return new Move(cands[start + ii], action);
        }
        return new Move(cands[end - 1], action);
    }

    // -------------------------- Features & reward --------------------------

    static double[] features(int visited, int n, int cur, int[] cands, double[][] tau, double[][] D) {
        double prog = visited / (double) Math.max(1, n - 1);

        double minT = Double.POSITIVE_INFINITY, maxT = 0.0;
        double minD = Double.POSITIVE_INFINITY, maxD = 0.0;
        for (int j : cands) {
            minT = Math.min(minT, tau[cur][j]);
            maxT = Math.max(maxT, tau[cur][j]);
            double d = D[cur][j];
            minD = Math.min(minD, d);
            maxD = Math.max(maxD, d);
        }
        double contrast = (maxT - minT) / (1e-9 + maxT);
        double spread = (maxD - minD) / (1e-9 + maxD);

        return new double[]{ clamp01(prog), clamp01(contrast), clamp01(spread) };
    }

    static double localReward(int cur, int nxt, int[] cands, double[][] D) {
        double dChosen = D[cur][nxt];
        double best = Double.POSITIVE_INFINITY;
        for (int j : cands) best = Math.min(best, D[cur][j]);
        double rel = (best <= 0.0) ? 0.0 : (best / Math.max(1e-9, dChosen));
        return 2.0 * clamp(rel, 0.0, 1.0) - 1.0;
    }

    // -------------------------- Tour length --------------------------

    static double tourLen(int[] tour, double[][] D) {
        double L = 0.0;
        for (int i = 0; i < tour.length; i++) {
            int a = tour[i];
            int b = tour[(i + 1) % tour.length];
            L += D[a][b];
        }
        return L;
    }

    // -------------------------- Helpers --------------------------

    static int quant(double x01, int bins) {
        double x = clamp01(x01);
        int b = (int) Math.floor(x * bins);
        if (b >= bins) b = bins - 1;
        return b;
    }

    static double clamp01(double x) {
        return (x < 0) ? 0 : ((x > 1) ? 1 : x);
    }

    static double clamp(double x, double lo, double hi) {
        return (x < lo) ? lo : ((x > hi) ? hi : x);
    }

    // -------------------------- Main --------------------------

    public static void main(String[] argv) throws Exception {
        Args a = Args.parse(argv);

        List<Pt> cities = a.csv.isEmpty() ? genCities(a.n, a.seed, 100.0) : readCsv(a.csv);
        int n = cities.size();
        double[][] D = buildD(cities);

        // pheromone matrix
        double[][] tau = new double[n][n];
        for (int i = 0; i < n; i++) Arrays.fill(tau[i], a.tau0);

        // nearest neighbors for vision
        int[][] nn = nearestList(D, a.candK);

        Random rng = new Random(a.seed);

        // policy per ant
        PolicyTable[] policies = new PolicyTable[a.ants];
        for (int k = 0; k < a.ants; k++) policies[k] = new PolicyTable(a.featBins, a.bins);

        int[] bestTour = null;
        double bestLen = Double.POSITIVE_INFINITY;
        int noImprove = 0;

        // ---- Visualization logger ----
        VisualizationLogger vizLog = new VisualizationLogger(a.vizDir, a.vizEvery, a.vizCompress);
        vizLog.logCities(citiesToArray(cities));
        Map<String, Object> cfg = new LinkedHashMap<>();
        cfg.put("algorithm", "SpeciesAnt");
        cfg.put("n", n);
        cfg.put("iters", a.iters);
        cfg.put("ants", a.ants);
        cfg.put("seed", a.seed);
        cfg.put("alpha", a.alpha);
        cfg.put("beta", a.beta);
        cfg.put("rho", a.rho);
        cfg.put("qStep", a.qStep);
        cfg.put("tau0", a.tau0);
        cfg.put("tauMin", a.tauMin);
        cfg.put("tauMax", Double.isInfinite(a.tauMax) ? -1.0 : a.tauMax);
        cfg.put("qTour", a.qTour);
        cfg.put("eliteWeight", a.eliteWeight);
        cfg.put("stagnationIters", a.stagnationIters);
        cfg.put("localDeposit", a.localDeposit);
        cfg.put("candK", a.candK);
        cfg.put("bins", a.bins);
        cfg.put("featBins", a.featBins);
        cfg.put("prefLr", a.prefLr);
        cfg.put("explore0", a.explore0);
        cfg.put("exploreMin", a.exploreMin);
        cfg.put("nearBias", a.terrainBias);
        cfg.put("vizEvery", a.vizEvery);
        cfg.put("vizCompress", a.vizCompress);
        cfg.put("vizPherThreshold", a.vizPherThreshold);
        vizLog.logConfig(cfg);

        int logEvery = Math.max(1, a.iters / 2);

        for (int it = 1; it <= a.iters; it++) {
            double sumLen = 0.0;

            // exploration temperature schedule
            double frac = (a.iters <= 1) ? 1.0 : ((it - 1) / (double) (a.iters - 1));
            double temperature = a.explore0 * (1.0 - frac) + a.exploreMin * frac;

            // we’ll keep tours for computing best/avg and for future ant rendering
            int[][] tours = new int[a.ants][n];

            for (int ant = 0; ant < a.ants; ant++) {
                PolicyTable policy = policies[ant];

                boolean[] unvis = new boolean[n];
                Arrays.fill(unvis, true);

                int[] tour = tours[ant];
                int start = rng.nextInt(n);
                tour[0] = start;
                unvis[start] = false;

                int cur = start;
                int visited = 0;

                for (int step = 1; step < n; step++) {
                    int[] cands = buildCandidates(cur, unvis, nn[cur], a.candK);
                    double[] feat = features(visited, n, cur, cands, tau, D);

                    Move mv = chooseNext(rng, cur, cands, tau, D, a, policy, feat, temperature);

                    double reward = localReward(cur, mv.next, cands, D);
                    int state = policy.state(feat);
                    policy.reinforce(state, mv.action, reward, a.prefLr);

                    int nxt = mv.next;

                    if (a.localDeposit) {
                        tau[cur][nxt] = clamp(tau[cur][nxt] + a.qStep, a.tauMin, a.tauMax);
                        tau[nxt][cur] = clamp(tau[nxt][cur] + a.qStep, a.tauMin, a.tauMax);
                    }

                    tour[step] = nxt;
                    unvis[nxt] = false;
                    visited++;
                    cur = nxt;
                }

                double L = tourLen(tour, D);
                sumLen += L;

                if (L < bestLen) {
                    bestLen = L;
                    bestTour = Arrays.copyOf(tour, n);
                    noImprove = 0;
                }
            }

            // evaporation
            double evap = 1.0 - a.rho;
            for (int i = 0; i < n; i++) {
                for (int j = 0; j < n; j++) {
                    tau[i][j] = clamp(tau[i][j] * evap, a.tauMin, a.tauMax);
                }
            }

            // elitist reinforcement using best-so-far
            if (bestTour != null && (a.qTour > 0.0 || a.eliteWeight > 0.0)) {
                double q = (a.qTour > 0.0) ? a.qTour : 1.0;
                double dep = (q / Math.max(1e-9, bestLen)) * Math.max(0.0, a.eliteWeight);
                for (int k = 0; k < n; k++) {
                    int u = bestTour[k];
                    int v = bestTour[(k + 1) % n];
                    tau[u][v] = clamp(tau[u][v] + dep, a.tauMin, a.tauMax);
                    tau[v][u] = clamp(tau[v][u] + dep, a.tauMin, a.tauMax);
                }
            }

            noImprove++;
            if (a.stagnationIters > 0 && noImprove >= a.stagnationIters) {
                for (int i = 0; i < n; i++) Arrays.fill(tau[i], a.tau0);
                noImprove = 0;
            }

            double avg = sumLen / a.ants;

            // Bench stdout (matches your existing pattern in SpeciesAntTspMain) :contentReference[oaicite:8]{index=8}
            if (it == 1 || it % logEvery == 0) {
                System.out.printf("[iter %4d/%d] best=%.4f avg=%.4f candK=%d bins=%d featBins=%d%n",
                        it, a.iters, bestLen, avg, a.candK, a.bins, a.featBins);
            }

            // ---- Viz snapshot (fields the HTML already reads) ---- :contentReference[oaicite:9]{index=9}
            vizLog.startSnapshot(it);
            vizLog.addBestTour(bestTour, bestLen);
            vizLog.addStats(bestLen, avg);
            vizLog.addPheromone(tau, a.vizPherThreshold);
            // optional extras for future: vizLog.add("tours", tours);
            vizLog.endSnapshot();
        }

        System.out.printf("FINAL best length: %.6f%n", bestLen);
        System.out.println("Best tour: " + Arrays.toString(bestTour));

        vizLog.close();
    }
}