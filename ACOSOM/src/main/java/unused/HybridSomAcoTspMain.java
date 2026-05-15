package unused;

import java.io.*;
import java.util.*;

/**
 * HybridSomAcoTspMain
 *
 * Implements the "ecosystem" idea we discussed:
 *
 *  - Terrain SOM (ring): a large SOM that organizes city coordinates into an evolving 1D manifold.
 *    This SOM acts as the terrain / landscape. It is updated online as the system runs.
 *
 *  - Ant agents: each ant moves step-by-step building a tour (no global knowledge).
 *    Ants deposit pheromone locally along traversed edges.
 *
 *  - Mini-SOM per ant: each ant has a small SOM that self-organizes its "heuristics policy".
 *    The mini-SOM clusters perceived local situations and assigns action preferences.
 *    Preferences evolve from local experience (reinforcement-like, but still local).
 *
 * This is NOT a canonical ACO or canonical SOM-TSP. It's a runnable interpretation of our chat.
 *
 * CSV format: x,y (header optional)
 *
 * Examples:
 *  java tsp.HybridSomAcoTspMain --n 60 --iters 600 --ants 40 --seed 1
 *  java tsp.HybridSomAcoTspMain --csv cities.csv --iters 800 --ants 60 --seed 2
 *
 * Key knobs:
 *  --candK : local vision (candidate list size from terrain ordering), e.g. 15..40
 *  --miniK : number of actions (bins) ants can choose from within their candidate list
 *  --miniM : number of mini-SOM units per ant (small)
 */
public class HybridSomAcoTspMain {

    // -------------------------- CLI --------------------------

    static class Args {
        int n = 40;
        String csv = "";
        long seed = 1;

        int iters = 400;
        int ants = 30;

        // pheromone
        double alpha = 1.0;    // pheromone influence
        double beta  = 2.5;    // distance heuristic influence
        double rho   = 0.15;   // evaporation
        double qStep = 1.0;    // per-step deposit

        // local vision / candidate set
        int candK = 25;        // "range of vision": choose next city only from K terrain-near candidates

        // terrain SOM (ring)
        int terrainM = 0;      // default = 8*n
        double terrainLr0 = 0.35;
        double terrainSigma0 = 12.0;
        double terrainSigmaMin = 0.75;

        // mini-SOM per ant
        int miniM = 24;        // units in mini SOM
        int miniK = 6;         // number of discrete actions (bins into candidate list)
        double miniLr0 = 0.25;
        double miniSigma0 = 4.0;
        double miniSigmaMin = 0.75;

        // learning rate for preference update (reinforcement-like)
        double prefLr = 0.08;

        // optional: bias toward following terrain order (0..1)
        double terrainBias = 0.15;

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

                    case "--candK": a.candK = Integer.parseInt(v); i++; break;

                    case "--terrainM": a.terrainM = Integer.parseInt(v); i++; break;
                    case "--terrainLr0": a.terrainLr0 = Double.parseDouble(v); i++; break;
                    case "--terrainSigma0": a.terrainSigma0 = Double.parseDouble(v); i++; break;
                    case "--terrainSigmaMin": a.terrainSigmaMin = Double.parseDouble(v); i++; break;

                    case "--miniM": a.miniM = Integer.parseInt(v); i++; break;
                    case "--miniK": a.miniK = Integer.parseInt(v); i++; break;
                    case "--miniLr0": a.miniLr0 = Double.parseDouble(v); i++; break;
                    case "--miniSigma0": a.miniSigma0 = Double.parseDouble(v); i++; break;
                    case "--miniSigmaMin": a.miniSigmaMin = Double.parseDouble(v); i++; break;

                    case "--prefLr": a.prefLr = Double.parseDouble(v); i++; break;
                    case "--terrainBias": a.terrainBias = Double.parseDouble(v); i++; break;

                    default:
                        // ignore unknown
                        break;
                }
            }
            // clamps
            a.candK = Math.max(3, a.candK);
            a.miniK = Math.max(2, a.miniK);
            a.miniM = Math.max(a.miniK, a.miniM);
            a.terrainBias = Math.max(0.0, Math.min(1.0, a.terrainBias));
            return a;
        }
    }

    // -------------------------- Geometry / Data --------------------------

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
        if (pts.size() < 3) throw new IllegalArgumentException("Need >= 3 cities; got " + pts.size());
        return pts;
    }

    static List<Pt> genCities(int n, long seed, double spread) {
        Random r = new Random(seed);
        List<Pt> pts = new ArrayList<>(n);
        for (int i = 0; i < n; i++) pts.add(new Pt(r.nextDouble() * spread, r.nextDouble() * spread));
        return pts;
    }

    static double dist(Pt a, Pt b) {
        return Math.hypot(a.x - b.x, a.y - b.y);
    }

    static double[][] buildD(List<Pt> cities) {
        int n = cities.size();
        double[][] D = new double[n][n];
        for (int i = 0; i < n; i++) {
            for (int j = i + 1; j < n; j++) {
                double d = dist(cities.get(i), cities.get(j));
                D[i][j] = d;
                D[j][i] = d;
            }
        }
        return D;
    }

    static double tourLen(int[] tour, double[][] D) {
        int n = tour.length;
        double s = 0.0;
        for (int i = 0; i < n; i++) {
            int a = tour[i];
            int b = tour[(i + 1) % n];
            s += D[a][b];
        }
        return s;
    }

    // -------------------------- Terrain SOM (ring) --------------------------
    // Terrain organizes city coords -> gives a topological "order" signal.
    // We keep it simple: ring of M neurons in 2D, updated online by feeding visited cities.

    static class TerrainRingSOM {
        final int M;
        Pt[] w; // neuron weights in normalized 0..1 space
        final Random rng;

        TerrainRingSOM(int M, Pt[] cities01, Random rng) {
            this.M = M;
            this.rng = rng;
            initRing(cities01);
        }

        void initRing(Pt[] cities01) {
            double cx = 0, cy = 0;
            for (Pt p : cities01) { cx += p.x; cy += p.y; }
            cx /= cities01.length; cy /= cities01.length;

            w = new Pt[M];
            for (int k = 0; k < M; k++) {
                double ang = 2.0 * Math.PI * k / M;
                double r = 0.30;
                double x = cx + r * Math.cos(ang) + (rng.nextDouble() - 0.5) * 0.02;
                double y = cy + r * Math.sin(ang) + (rng.nextDouble() - 0.5) * 0.02;
                w[k] = new Pt(clamp01(x), clamp01(y));
            }
        }

        int bmu(Pt p) {
            int bestI = 0;
            double best = Double.POSITIVE_INFINITY;
            for (int i = 0; i < M; i++) {
                Pt q = w[i];
                double dx = q.x - p.x, dy = q.y - p.y;
                double d = dx*dx + dy*dy;
                if (d < best) { best = d; bestI = i; }
            }
            return bestI;
        }

        void update(Pt p, double lr, double sigma) {
            int b = bmu(p);
            double inv2 = 1.0 / (2.0 * sigma * sigma);
            for (int i = 0; i < M; i++) {
                int rd = ringDist(i, b, M);
                double h = Math.exp(-(rd * rd) * inv2);
                Pt q = w[i];
                double nx = q.x + lr * h * (p.x - q.x);
                double ny = q.y + lr * h * (p.y - q.y);
                w[i] = new Pt(clamp01(nx), clamp01(ny));
            }
        }
    }

    // -------------------------- Mini SOM per ant --------------------------
    // Mini SOM clusters "local situation features" and stores action preferences for bins.

    static class MiniSOMPolicy {
        final int M;          // units
        final int dim;        // feature dimension
        final int K;          // discrete actions (bins)
        PtD[] w;              // weight vectors
        double[][] pref;      // pref[unit][action] in [-1..+1] approx
        final Random rng;

        MiniSOMPolicy(int M, int dim, int K, Random rng) {
            this.M = M;
            this.dim = dim;
            this.K = K;
            this.rng = rng;
            this.w = new PtD[M];
            this.pref = new double[M][K];
            for (int i = 0; i < M; i++) {
                w[i] = PtD.random(dim, rng);
                for (int a = 0; a < K; a++) pref[i][a] = 0.0;
            }
        }

        int bmu(double[] x) {
            int bestI = 0;
            double best = Double.POSITIVE_INFINITY;
            for (int i = 0; i < M; i++) {
                double d = w[i].sqDist(x);
                if (d < best) { best = d; bestI = i; }
            }
            return bestI;
        }

        void update(double[] x, int epochLike, int epochsLike, double lr0, double sig0, double sigMin) {
            // schedule
            double frac = (epochsLike <= 1) ? 1.0 : (epochLike / (double)(epochsLike - 1));
            double lr = lr0 * Math.pow(0.02 / lr0, frac);
            double sigma = sig0 * Math.pow(sigMin / sig0, frac);
            sigma = Math.max(sigma, sigMin);

            int b = bmu(x);
            double inv2 = 1.0 / (2.0 * sigma * sigma);

            // neighborhood on 1D index line (not ring) for simplicity
            for (int i = 0; i < M; i++) {
                int rd = Math.abs(i - b);
                double h = Math.exp(-(rd * rd) * inv2);
                w[i].moveToward(x, lr * h);
            }
        }

        int chooseAction(Random rng, double[] x, double temperature) {
            int b = bmu(x);
            // softmax over preferences
            double[] logits = new double[K];
            double max = -1e9;
            for (int a = 0; a < K; a++) {
                double v = pref[b][a] / Math.max(1e-6, temperature);
                logits[a] = v;
                if (v > max) max = v;
            }
            double sum = 0.0;
            for (int a = 0; a < K; a++) {
                logits[a] = Math.exp(logits[a] - max);
                sum += logits[a];
            }
            double r = rng.nextDouble() * sum;
            double acc = 0.0;
            for (int a = 0; a < K; a++) {
                acc += logits[a];
                if (acc >= r) return a;
            }
            return K - 1;
        }

        void reinforce(double[] x, int action, double reward, double prefLr) {
            int b = bmu(x);
            // reward in roughly [-1..+1] range expected; clamp
            double r = Math.max(-1.0, Math.min(1.0, reward));
            double cur = pref[b][action];
            pref[b][action] = clamp(cur + prefLr * (r - cur), -1.0, +1.0);
        }
    }

    static class PtD {
        final double[] v;
        PtD(double[] v) { this.v = v; }

        static PtD random(int dim, Random rng) {
            double[] x = new double[dim];
            for (int i = 0; i < dim; i++) x[i] = rng.nextDouble(); // 0..1
            return new PtD(x);
        }

        double sqDist(double[] x) {
            double s = 0.0;
            for (int i = 0; i < v.length; i++) {
                double d = v[i] - x[i];
                s += d * d;
            }
            return s;
        }

        void moveToward(double[] x, double step) {
            for (int i = 0; i < v.length; i++) {
                v[i] += step * (x[i] - v[i]);
                // keep in 0..1-ish space for stability
                v[i] = clamp01(v[i]);
            }
        }
    }

    // -------------------------- Utilities --------------------------

    static int ringDist(int i, int j, int M) {
        int d = Math.abs(i - j);
        return Math.min(d, M - d);
    }

    static double clamp01(double x) {
        return (x < 0) ? 0 : ((x > 1) ? 1 : x);
    }
    static double clamp(double x, double lo, double hi) {
        return (x < lo) ? lo : ((x > hi) ? hi : x);
    }

    static Pt[] normalize(List<Pt> cities) {
        double minx = Double.POSITIVE_INFINITY, maxx = Double.NEGATIVE_INFINITY;
        double miny = Double.POSITIVE_INFINITY, maxy = Double.NEGATIVE_INFINITY;
        for (Pt p : cities) {
            minx = Math.min(minx, p.x); maxx = Math.max(maxx, p.x);
            miny = Math.min(miny, p.y); maxy = Math.max(maxy, p.y);
        }
        double dx = (maxx > minx) ? (maxx - minx) : 1.0;
        double dy = (maxy > miny) ? (maxy - miny) : 1.0;

        Pt[] out = new Pt[cities.size()];
        for (int i = 0; i < cities.size(); i++) {
            Pt p = cities.get(i);
            out[i] = new Pt((p.x - minx) / dx, (p.y - miny) / dy);
        }
        return out;
    }

    // Build a terrain-order index: for each city, which terrain neuron is BMU
    // and city order by BMU.
    static int[] terrainOrder(TerrainRingSOM terrain, Pt[] cities01) {
        int n = cities01.length;
        Integer[] idx = new Integer[n];
        int[] bmu = new int[n];
        for (int i = 0; i < n; i++) {
            idx[i] = i;
            bmu[i] = terrain.bmu(cities01[i]);
        }
        Arrays.sort(idx, Comparator.comparingInt(i -> bmu[i]));
        int[] order = new int[n];
        for (int k = 0; k < n; k++) order[k] = idx[k];
        return order;
    }

    // For each city, compute its rank position in terrain order (inverse permutation).
    static int[] inverseOrder(int[] order) {
        int[] inv = new int[order.length];
        for (int i = 0; i < order.length; i++) inv[order[i]] = i;
        return inv;
    }

    // Candidate set: from current city, take K nearest-by-terrain-rank unvisited cities.
    // This is our "vision radius": ants look ahead/around on the terrain, not globally.
    static int[] terrainCandidates(int cur, boolean[] unvis, int[] invRank, int[] order, int K) {
        int n = order.length;
        int curPos = invRank[cur];

        int[] cands = new int[Math.min(K, n - 1)];
        int found = 0;

        // expand outward on terrain order
        int step = 1;
        while (found < cands.length && step < n) {
            int left = curPos - step;
            int right = curPos + step;

            if (left >= 0) {
                int city = order[left];
                if (unvis[city]) cands[found++] = city;
            }
            if (found >= cands.length) break;

            if (right < n) {
                int city = order[right];
                if (unvis[city]) cands[found++] = city;
            }
            step++;
        }

        // if still short, fill by scanning (should be rare)
        if (found < cands.length) {
            for (int i = 0; i < n && found < cands.length; i++) {
                int city = order[i];
                if (unvis[city]) cands[found++] = city;
            }
        }

        // trim if we found fewer (can happen near end)
        if (found != cands.length) return Arrays.copyOf(cands, found);
        return cands;
    }

    // Soft choice among candidates using pheromone, distance, and mini-SOM action preference.
    static int chooseNext(
            Random rng,
            int cur,
            int[] cands,
            double[][] tau,
            double[][] D,
            Args a,
            MiniSOMPolicy mini,
            double[] features,
            int it, int iters
    ) {
        int m = cands.length;
        if (m == 1) return cands[0];

        // Mini SOM chooses an "action bin" 0..K-1; bin maps to a slice of candidate ranks.
        // Example: if K=6 and m=24 => bins of ~4.
        // This is the ant's *self-organized heuristic*: how far ahead to jump in terrain candidates.
        mini.update(features, it, iters, a.miniLr0, a.miniSigma0, a.miniSigmaMin);
        double temperature = 1.0 + 2.0 * (1.0 - (it / (double)Math.max(1, iters - 1))); // more exploratory early
        int action = mini.chooseAction(rng, features, temperature);

        int binSize = Math.max(1, (int)Math.ceil(m / (double)a.miniK));
        int start = action * binSize;
        int end = Math.min(m, start + binSize);
        if (start >= m) { start = Math.max(0, m - binSize); end = m; }

        // Candidate subset driven by mini-SOM action
        int subM = Math.max(1, end - start);

        // Roulette weights inside subset, with an optional terrainBias favoring nearer candidates.
        double total = 0.0;
        double[] w = new double[subM];

        for (int ii = 0; ii < subM; ii++) {
            int j = cands[start + ii];
            double d = D[cur][j];
            double eta = (d <= 0.0) ? 1e12 : (1.0 / d);

            double base = Math.pow(tau[cur][j], a.alpha) * Math.pow(eta, a.beta);

            // Terrain bias: slightly favor closer-in-candidate-list edges (more "follow the manifold")
            double tb = 1.0;
            if (a.terrainBias > 0.0) {
                double rank01 = (start + ii) / (double)Math.max(1, m - 1); // 0 near, 1 far
                tb = 1.0 + a.terrainBias * (1.0 - rank01);
            }
            double ww = base * tb;

            w[ii] = ww;
            total += ww;
        }

        double r = rng.nextDouble() * total;
        double acc = 0.0;
        for (int ii = 0; ii < subM; ii++) {
            acc += w[ii];
            if (acc >= r) return cands[start + ii];
        }
        return cands[end - 1];
    }

    // Local "reward" signal without global tour scoring:
    // We reward steps that are short relative to the candidate set distribution.
    // This is still local (the ant can "see" candidates and their distances).
    static double localReward(int chosenCity, int cur, int[] cands, double[][] D) {
        double dc = D[cur][chosenCity];
        double min = Double.POSITIVE_INFINITY, max = Double.NEGATIVE_INFINITY, mean = 0.0;
        for (int j : cands) {
            double d = D[cur][j];
            min = Math.min(min, d);
            max = Math.max(max, d);
            mean += d;
        }
        mean /= Math.max(1, cands.length);
        double span = Math.max(1e-9, (max - min));

        // Reward in roughly [-1, +1]:
        //   +1 if near min, 0 near mean, negative if worse than mean.
        double z = (mean - dc) / span; // positive is better
        return clamp(z * 2.0, -1.0, +1.0);
    }

    // Feature vector for mini-SOM:
    //   [0] fraction visited
    //   [1] local pheromone contrast (max-min / (mean+eps)) over candidate edges
    //   [2] local distance contrast (max-min / (mean+eps))
    //   [3] current edge pheromone mean (normalized-ish)
    //   [4] terrain locality (how tight the candidate neighborhood is) => 1/(candCount)
    static double[] buildFeatures(
            int visited, int n,
            int cur, int[] cands,
            double[][] tau,
            double[][] D
    ) {
        double fracVisited = visited / (double)Math.max(1, n - 1);

        double tMin = Double.POSITIVE_INFINITY, tMax = Double.NEGATIVE_INFINITY, tMean = 0.0;
        double dMin = Double.POSITIVE_INFINITY, dMax = Double.NEGATIVE_INFINITY, dMean = 0.0;

        for (int j : cands) {
            double t = tau[cur][j];
            double d = D[cur][j];
            tMin = Math.min(tMin, t); tMax = Math.max(tMax, t); tMean += t;
            dMin = Math.min(dMin, d); dMax = Math.max(dMax, d); dMean += d;
        }
        int m = Math.max(1, cands.length);
        tMean /= m;
        dMean /= m;

        double tContrast = (tMax - tMin) / (tMean + 1e-9);
        double dContrast = (dMax - dMin) / (dMean + 1e-9);

        // normalize-ish into 0..1 via squashing
        double f1 = clamp01(fracVisited);
        double f2 = clamp01(tContrast / (tContrast + 1.0));
        double f3 = clamp01(dContrast / (dContrast + 1.0));
        double f4 = clamp01(tMean / (tMean + 10.0)); // arbitrary scale
        double f5 = clamp01(1.0 / m);

        return new double[]{ f1, f2, f3, f4, f5 };
    }

    // -------------------------- Main Runner --------------------------

    public static void main(String[] argv) throws Exception {
        Args a = Args.parse(argv);

        List<Pt> cities = a.csv.isEmpty() ? genCities(a.n, a.seed, 100.0) : readCsv(a.csv);
        int n = cities.size();
        double[][] D = buildD(cities);

        // pheromone
        double[][] tau = new double[n][n];
        for (int i = 0; i < n; i++) Arrays.fill(tau[i], 1.0);

        Random rng = new Random(a.seed);

        // normalize cities for SOM
        Pt[] cities01 = normalize(cities);

        int terrainM = (a.terrainM > 0) ? a.terrainM : (8 * n);
        TerrainRingSOM terrain = new TerrainRingSOM(terrainM, cities01, new Random(a.seed ^ 0x9E3779B97F4A7C15L));

        // mini SOM per ant
        int featDim = 5;
        MiniSOMPolicy[] minis = new MiniSOMPolicy[a.ants];
        for (int k = 0; k < a.ants; k++) {
            minis[k] = new MiniSOMPolicy(a.miniM, featDim, a.miniK, new Random((a.seed + 1337L) ^ (k * 1000003L)));
        }

        // best tracking (this is global reporting only; not used for agent decisions)
        int[] bestTour = null;
        double bestLen = Double.POSITIVE_INFINITY;

        int logEvery = Math.max(1, a.iters / 10);

        // main loop
        for (int it = 0; it < a.iters; it++) {

            // terrain order snapshot for this iteration
            int[] order = terrainOrder(terrain, cities01);
            int[] invRank = inverseOrder(order);

            double sumLen = 0.0;

            // run ants
            for (int ant = 0; ant < a.ants; ant++) {

                MiniSOMPolicy mini = minis[ant];

                boolean[] unvis = new boolean[n];
                Arrays.fill(unvis, true);

                int[] tour = new int[n];
                int start = rng.nextInt(n);
                tour[0] = start;
                unvis[start] = false;
                int visited = 0;

                int cur = start;

                for (int step = 1; step < n; step++) {
                    // local candidate set from terrain "vision"
                    int[] cands = terrainCandidates(cur, unvis, invRank, order, a.candK);

                    // local perception features for mini-SOM
                    double[] features = buildFeatures(visited, n, cur, cands, tau, D);

                    // choose next using pheromone+distance, but *policy selects a bin*
                    int nxt = chooseNext(rng, cur, cands, tau, D, a, mini, features, it, a.iters);

                    // local reward computed ONLY from local candidate distances
                    double reward = localReward(nxt, cur, cands, D);

                    // reinforce the chosen action implicitly: we need the action that was used
                    // We don't have it returned directly from chooseNext (to keep code smaller),
                    // so we approximate by reinforcing BMU-pref of the action implied by chosen rank.
                    // (If you want exact action reinforcement, I'll refactor chooseNext to return it.)
                    int chosenRank = 0;
                    for (int i = 0; i < cands.length; i++) if (cands[i] == nxt) { chosenRank = i; break; }
                    int binSize = Math.max(1, (int)Math.ceil(cands.length / (double)a.miniK));
                    int actionApprox = Math.min(a.miniK - 1, chosenRank / binSize);
                    mini.reinforce(features, actionApprox, reward, a.prefLr);

                    // move
                    tour[step] = nxt;
                    unvis[nxt] = false;
                    visited++;

                    // pheromone deposit (local, stepwise)
                    tau[cur][nxt] += a.qStep;
                    tau[nxt][cur] += a.qStep;

                    // terrain SOM update driven by traversal (terrain learns where ants walk)
                    // feed both endpoints a little
                    double frac = (a.iters <= 1) ? 1.0 : (it / (double)(a.iters - 1));
                    double lr = a.terrainLr0 * Math.pow(0.02 / a.terrainLr0, frac);
                    double sigma = a.terrainSigma0 * Math.pow(a.terrainSigmaMin / a.terrainSigma0, frac);
                    sigma = Math.max(sigma, a.terrainSigmaMin);

                    terrain.update(cities01[cur], lr, sigma);
                    terrain.update(cities01[nxt], lr, sigma);

                    cur = nxt;
                }

                double L = tourLen(tour, D);
                sumLen += L;

                if (L < bestLen) {
                    bestLen = L;
                    bestTour = Arrays.copyOf(tour, n);
                }
            }

            // evaporation (global physics of pheromone, but not global planning)
            double evap = 1.0 - a.rho;
            for (int i = 0; i < n; i++) {
                for (int j = 0; j < n; j++) {
                    tau[i][j] *= evap;
                }
            }

            if (it == 0 || (it + 1) % logEvery == 0) {
                double avg = sumLen / a.ants;
                System.out.printf(
                        "[iter %4d/%d] best=%.4f avg=%.4f  terrainM=%d candK=%d miniM=%d miniK=%d%n",
                        (it + 1), a.iters, bestLen, avg, terrainM, a.candK, a.miniM, a.miniK
                );
            }
        }

        System.out.printf("FINAL best length: %.6f%n", bestLen);
        System.out.println("Best tour: " + Arrays.toString(bestTour));
    }
}