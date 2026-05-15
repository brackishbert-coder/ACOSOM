package experiment;

import viz.VisualizationLogger;

import java.io.*;
import java.nio.file.*;
import java.util.*;

/**
 * Knot/TSP analogy runner:
 * - Treat a TSP tour as a planar polyline (straight segments between cities).
 * - "Untwist" = perform 2-opt moves that remove crossings (like Reidemeister-II style simplification).
 * - Objective ("energy") can include BOTH length and crossing count:
 *      E = length + lambdaCross * crossings * meanEdgeLength
 *
 * BenchAllMain2 compatibility:
 * - Prints: [iter ####] best=.... avg=....
 * - Prints: FINAL best length: ....
 *
 * VisualizationLogger:
 * - Writes viz_data/<dir>/{metadata.json,summary.json,snapshots/...}
 * - Snapshot fields: best_tour, best_length, avg_length (no pheromone)
 */
public class KnotUntwistTspRunner {

    // ---------------- CLI ----------------
    static class Args {
        String csv = "";
        int n = 30;
        long seed = 42;

        int iters = 500;
        int movesPerIter = 2000;     // per-iteration neighbor evaluations

        // "knot energy" term
        double lambdaCross = 0.25;   // weight on crossings
        boolean preferUncross = true; // greedy uncross pass before random 2-opt

        // Optional accept of "--ants" to play nice with bench harnesses
        // We map ants -> movesPerIter if provided.
        int antsAlias = -1;

        // Visualization
        String vizDir = "";
        int vizEvery = 1;
        boolean vizCompress = false;

        static Args parse(String[] argv) {
            Args a = new Args();
            for (int i = 0; i < argv.length; i++) {
                String k = argv[i];
                String v = (i + 1 < argv.length) ? argv[i + 1] : "";
                switch (k) {
                    case "--csv": a.csv = v; i++; break;
                    case "--n": a.n = Integer.parseInt(v); i++; break;
                    case "--seed": a.seed = Long.parseLong(v); i++; break;

                    case "--iters": a.iters = Integer.parseInt(v); i++; break;
                    case "--movesPerIter": a.movesPerIter = Integer.parseInt(v); i++; break;

                    case "--lambdaCross": a.lambdaCross = Double.parseDouble(v); i++; break;
                    case "--preferUncross": a.preferUncross = ("1".equals(v) || "true".equalsIgnoreCase(v)); i++; break;

                    case "--ants": a.antsAlias = Integer.parseInt(v); i++; break;

                    case "--vizDir": a.vizDir = v; i++; break;
                    case "--vizEvery": a.vizEvery = Integer.parseInt(v); i++; break;
                    case "--vizCompress": a.vizCompress = ("1".equals(v) || "true".equalsIgnoreCase(v)); i++; break;

                    default:
                        // ignore unknown flags to be resilient in BenchAllMain2
                        // If it's a flag with a value, skip value when it doesn't look like another flag
                        if (v != null && !v.startsWith("--")) { i++; }
                        break;
                }
            }

            // Optional: map --ants to movesPerIter to keep bench args simple.
            if (a.antsAlias > 0) {
                // "ants" is typically ~80 in your benches; scale into a reasonable move budget.
                a.movesPerIter = Math.max(a.movesPerIter, a.antsAlias * 40);
            }
            return a;
        }
    }

    // ---------------- Data ----------------
    static class City {
        final double x, y;
        City(double x, double y) { this.x = x; this.y = y; }
    }

    static List<City> loadCities(Args a) throws IOException {
        if (a.csv != null && !a.csv.isEmpty()) {
            List<String> lines = Files.readAllLines(Paths.get(a.csv));
            List<City> cities = new ArrayList<>();
            for (String line : lines) {
                line = line.trim();
                if (line.isEmpty()) continue;
                // header tolerant
                if (line.toLowerCase(Locale.ROOT).contains("x") && line.toLowerCase(Locale.ROOT).contains("y") && line.contains(",")) {
                    // could be header; attempt parse; if fails, skip
                }
                String[] p = line.split(",");
                if (p.length < 2) continue;
                try {
                    double x = Double.parseDouble(p[0].trim());
                    double y = Double.parseDouble(p[1].trim());
                    cities.add(new City(x, y));
                } catch (NumberFormatException ignore) { /* header or junk */ }
            }
            if (cities.size() < 4) throw new IllegalArgumentException("Need at least 4 cities; CSV parsed " + cities.size());
            return cities;
        }

        // fallback: random cities in unit square (not your usual path, but keeps runner standalone)
        Random rng = new Random(a.seed);
        List<City> cities = new ArrayList<>();
        for (int i = 0; i < a.n; i++) cities.add(new City(rng.nextDouble(), rng.nextDouble()));
        return cities;
    }

    static double[][] citiesToArray(List<City> cities) {
        double[][] arr = new double[cities.size()][2];
        for (int i = 0; i < cities.size(); i++) {
            arr[i][0] = cities.get(i).x;
            arr[i][1] = cities.get(i).y;
        }
        return arr;
    }

    // ---------------- Geometry ----------------
    static double dist(City a, City b) {
        double dx = a.x - b.x;
        double dy = a.y - b.y;
        return Math.hypot(dx, dy);
    }

    static double tourLength(int[] tour, List<City> cities) {
        double L = 0.0;
        for (int i = 0; i < tour.length; i++) {
            City c1 = cities.get(tour[i]);
            City c2 = cities.get(tour[(i + 1) % tour.length]);
            L += dist(c1, c2);
        }
        return L;
    }

    static double meanEdgeLength(int[] tour, List<City> cities) {
        return tourLength(tour, cities) / Math.max(1, tour.length);
    }

    // segment intersection excluding adjacent edges / shared endpoints
    static boolean segmentsIntersect(City a, City b, City c, City d) {
        // Proper intersection test via orientation
        double o1 = orient(a, b, c);
        double o2 = orient(a, b, d);
        double o3 = orient(c, d, a);
        double o4 = orient(c, d, b);

        if (o1 == 0 && onSeg(a, b, c)) return true;
        if (o2 == 0 && onSeg(a, b, d)) return true;
        if (o3 == 0 && onSeg(c, d, a)) return true;
        if (o4 == 0 && onSeg(c, d, b)) return true;

        return (o1 > 0) != (o2 > 0) && (o3 > 0) != (o4 > 0);
    }

    static double orient(City a, City b, City c) {
        // cross((b-a),(c-a))
        double v = (b.x - a.x) * (c.y - a.y) - (b.y - a.y) * (c.x - a.x);
        // avoid tiny floating drift
        if (Math.abs(v) < 1e-12) return 0.0;
        return v;
    }

    static boolean onSeg(City a, City b, City p) {
        return Math.min(a.x, b.x) - 1e-12 <= p.x && p.x <= Math.max(a.x, b.x) + 1e-12 &&
               Math.min(a.y, b.y) - 1e-12 <= p.y && p.y <= Math.max(a.y, b.y) + 1e-12;
    }

    static int crossingCount(int[] tour, List<City> cities) {
        int n = tour.length;
        int crossings = 0;
        for (int i = 0; i < n; i++) {
            int i2 = (i + 1) % n;
            City a = cities.get(tour[i]);
            City b = cities.get(tour[i2]);

            for (int j = i + 1; j < n; j++) {
                int j2 = (j + 1) % n;

                // skip adjacent edges and the same edge
                if (i == j || i2 == j || j2 == i) continue;

                // skip edges that share endpoints (tour is a cycle)
                if (tour[i] == tour[j] || tour[i] == tour[j2] || tour[i2] == tour[j] || tour[i2] == tour[j2]) continue;

                City c = cities.get(tour[j]);
                City d = cities.get(tour[j2]);

                if (segmentsIntersect(a, b, c, d)) crossings++;
            }
        }
        return crossings;
    }

    static double energy(int[] tour, List<City> cities, double lambdaCross) {
        double L = tourLength(tour, cities);
        int X = crossingCount(tour, cities);
        double mean = L / Math.max(1, tour.length);
        return L + lambdaCross * X * mean;
    }

    // ---------------- Moves ----------------
    static void twoOptReverse(int[] tour, int i, int k) {
        // reverse segment (i..k) inclusive
        while (i < k) {
            int tmp = tour[i];
            tour[i] = tour[k];
            tour[k] = tmp;
            i++; k--;
        }
    }

    static boolean applyFirstUncrossing2Opt(int[] tour, List<City> cities) {
        // Find first crossing pair of edges (i,i+1) and (j,j+1) and do the canonical 2-opt uncross.
        int n = tour.length;
        for (int i = 0; i < n; i++) {
            int i2 = (i + 1) % n;
            City a = cities.get(tour[i]);
            City b = cities.get(tour[i2]);

            for (int j = i + 2; j < n; j++) {
                int j2 = (j + 1) % n;
                // skip adjacency / wrap
                if (j2 == i) continue;

                City c = cities.get(tour[j]);
                City d = cities.get(tour[j2]);

                if (segmentsIntersect(a, b, c, d)) {
                    // 2-opt: reverse (i2..j)
                    int start = i2;
                    int end = j;
                    if (start < end) {
                        twoOptReverse(tour, start, end);
                    } else {
                        // handle wrap by doing a more manual approach:
                        // rotate so that start < end, reverse, rotate back
                        // simplest: build linearized tour starting at start
                        int[] rot = new int[n];
                        for (int t = 0; t < n; t++) rot[t] = tour[(start + t) % n];
                        int newEnd = (end - start + n) % n;
                        twoOptReverse(rot, 0, newEnd);
                        for (int t = 0; t < n; t++) tour[(start + t) % n] = rot[t];
                    }
                    return true;
                }
            }
        }
        return false;
    }

    // ---------------- Init ----------------
    static int[] randomTour(int n, Random rng) {
        int[] t = new int[n];
        for (int i = 0; i < n; i++) t[i] = i;
        for (int i = n - 1; i > 0; i--) {
            int j = rng.nextInt(i + 1);
            int tmp = t[i]; t[i] = t[j]; t[j] = tmp;
        }
        return t;
    }

    // ---------------- Main ----------------
    public static void main(String[] argv) throws Exception {
        Args a = Args.parse(argv);
        List<City> cities = loadCities(a);
        int n = cities.size();

        Random rng = new Random(a.seed);

        int[] cur = randomTour(n, rng);
        int[] best = Arrays.copyOf(cur, n);

        double curE = energy(cur, cities, a.lambdaCross);
        double bestE = curE;

        double curLen = tourLength(cur, cities);
        double bestLen = curLen;

        // Viz
        VisualizationLogger vizLog = null;
        if (a.vizDir != null && !a.vizDir.isEmpty()) {
            vizLog = new VisualizationLogger(a.vizDir, Math.max(1, a.vizEvery), a.vizCompress);
            vizLog.logCities(citiesToArray(cities));

            Map<String, Object> cfg = new LinkedHashMap<>();
            cfg.put("algorithm", "KnotUntwist2Opt");
            cfg.put("n", n);
            cfg.put("iters", a.iters);
            cfg.put("seed", a.seed);
            cfg.put("movesPerIter", a.movesPerIter);
            cfg.put("lambdaCross", a.lambdaCross);
            cfg.put("preferUncross", a.preferUncross);
            cfg.put("vizEvery", a.vizEvery);
            cfg.put("vizCompress", a.vizCompress);
            vizLog.logConfig(cfg);
        }

        // A mild annealing schedule (lets us do “R3-like” rearrangements sometimes)
        double T0 = 0.15;     // acceptance temperature scale (relative)
        double Tmin = 0.005;

        double lastAvgLen = Double.NaN;

        for (int it = 1; it <= a.iters; it++) {
            double t = (a.iters <= 1) ? 0.0 : (double)(it - 1) / (double)(a.iters - 1);
            double T = T0 * Math.pow(Tmin / T0, t);

            int accepted = 0;
            double sumLen = 0.0;
            int samples = 0;

            // Phase 1: greedy uncross attempts (“untwisting”)
            if (a.preferUncross) {
                int passes = Math.max(1, a.movesPerIter / 200);
                for (int p = 0; p < passes; p++) {
                    int[] trial = Arrays.copyOf(cur, n);
                    boolean changed = applyFirstUncrossing2Opt(trial, cities);
                    if (!changed) break;

                    double e2 = energy(trial, cities, a.lambdaCross);
                    double len2 = tourLength(trial, cities);

                    // accept if energy improves (strict)
                    if (e2 + 1e-12 < curE) {
                        cur = trial;
                        curE = e2;
                        curLen = len2;
                        accepted++;
                    } else {
                        break;
                    }
                    sumLen += curLen; samples++;
                }
            }

            // Phase 2: stochastic 2-opt exploration (escape local minima)
            int moves = a.movesPerIter;
            for (int m = 0; m < moves; m++) {
                int i = rng.nextInt(n);
                int k = rng.nextInt(n);
                if (i == k) continue;
                if (i > k) { int tmp = i; i = k; k = tmp; }
                if (k - i < 2) continue; // no-op / adjacent

                int[] trial = Arrays.copyOf(cur, n);
                twoOptReverse(trial, i, k);

                double e2 = energy(trial, cities, a.lambdaCross);
                double len2 = tourLength(trial, cities);
                double dE = e2 - curE;

                boolean accept;
                if (dE <= 0) {
                    accept = true;
                } else {
                    // Metropolis criterion
                    double prob = Math.exp(-dE / Math.max(1e-12, T));
                    accept = (rng.nextDouble() < prob);
                }

                if (accept) {
                    cur = trial;
                    curE = e2;
                    curLen = len2;
                    accepted++;
                }

                sumLen += curLen;
                samples++;
            }

            // track best by LENGTH (so benches compare apples-to-apples)
            if (curLen + 1e-12 < bestLen) {
                bestLen = curLen;
                bestE = curE;
                best = Arrays.copyOf(cur, n);
            }

            double avgLen = (samples > 0) ? (sumLen / samples) : curLen;
            lastAvgLen = avgLen;

            System.out.printf(Locale.US, "[iter %4d] best=%.4f avg=%.4f%n", it, bestLen, avgLen);

            if (vizLog != null) {
                vizLog.startSnapshot(it);
                vizLog.addBestTour(best, bestLen);
                vizLog.addStats(bestLen, avgLen);
                // Optional extra fields (won’t break anything):
                vizLog.add("crossings_best", crossingCount(best, cities));
                vizLog.add("energy_best", bestE);
                vizLog.add("accepted", accepted);
                vizLog.endSnapshot();
            }
        }

        System.out.printf(Locale.US, "FINAL best length: %.6f%n", bestLen);
        System.out.printf(Locale.US, "FINAL avg length: %.6f%n", lastAvgLen);
        System.out.println("Tour: " + Arrays.toString(best));

        if (vizLog != null) vizLog.close();
    }
}