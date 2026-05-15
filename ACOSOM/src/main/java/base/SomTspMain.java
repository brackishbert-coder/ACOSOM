package base;

import java.io.*;
import java.util.*;
import java.util.LinkedHashMap;

import viz.VisualizationLogger;

/**
 * SOM Ring (Elastic Ring) TSP runner.
 *
 * CSV format: x,y (header optional)
 *
 * Examples:
 *   java base.SomTspMain --n 50 --epochs 12000 --seed 1
 *   java base.SomTspMain --csv cities.csv --neurons 400 --epochs 20000
 *
 * Visualization (playback HTML):
 *   java base.SomTspMain --csv cities.csv --epochs 20000 --vizDir viz_data/som --vizEvery 50 --vizCompress true
 */
public class SomTspMain {

    static class Args {
        int n = 30;
        String csv = "";
        long seed = 1;

        int neurons = 0;     // default 8*n
        int epochs = 8000;

        double lr0 = 0.8;
        double sigma0 = 10.0;
        double sigmaMin = 0.5;

        // Visualization output (optional)
        String vizDir = "";        // e.g. viz_data/som
        int vizEvery = 2;         // snapshot every N epochs
        boolean vizCompress = true;

        static Args parse(String[] argv) {
            Args a = new Args();
            for (int i = 0; i < argv.length; i++) {
                String k = argv[i];
                String v = (i + 1 < argv.length) ? argv[i + 1] : "";
                switch (k) {
                    case "--n": a.n = Integer.parseInt(v); i++; break;
                    case "--csv": a.csv = v; i++; break;
                    case "--seed": a.seed = Long.parseLong(v); i++; break;
                    case "--neurons": a.neurons = Integer.parseInt(v); i++; break;
                    case "--epochs": a.epochs = Integer.parseInt(v); i++; break;

                    case "--lr0": a.lr0 = Double.parseDouble(v); i++; break;
                    case "--sigma0": a.sigma0 = Double.parseDouble(v); i++; break;
                    case "--sigmaMin": a.sigmaMin = Double.parseDouble(v); i++; break;

                    case "--vizDir": a.vizDir = v; i++; break;
                    case "--vizEvery": a.vizEvery = Integer.parseInt(v); i++; break;
                    case "--vizCompress": a.vizCompress = Boolean.parseBoolean(v); i++; break;

                    default:
                        break;
                }
            }
            return a;
        }
    }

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
        for (int i = 0; i < n; i++) pts.add(new Pt(r.nextDouble() * spread, r.nextDouble() * spread));
        return pts;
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

    static double tourLen(List<Pt> cities, int[] order) {
        double s = 0.0;
        int n = order.length;
        for (int i = 0; i < n; i++) {
            Pt a = cities.get(order[i]);
            Pt b = cities.get(order[(i + 1) % n]);
            s += Math.hypot(a.x - b.x, a.y - b.y);
        }
        return s;
    }

    static int ringDist(int i, int j, int m) {
        int d = Math.abs(i - j);
        return Math.min(d, m - d);
    }

    static class Decode {
        final int[] order;
        final double approxLen01;
        Decode(int[] order, double approxLen01) {
            this.order = order; this.approxLen01 = approxLen01;
        }
    }

    static Decode decode(Pt[] cities01, Pt[] ring) {
        int n = cities01.length;
        int m = ring.length;

        // Assign each city to BMU index
        List<List<Integer>> buckets = new ArrayList<>(m);
        for (int i = 0; i < m; i++) buckets.add(new ArrayList<>());

        for (int ci = 0; ci < n; ci++) {
            Pt p = cities01[ci];
            int bmu = 0;
            double best = Double.POSITIVE_INFINITY;
            for (int i = 0; i < m; i++) {
                Pt w = ring[i];
                double dx = w.x - p.x, dy = w.y - p.y;
                double d = dx*dx + dy*dy;
                if (d < best) { best = d; bmu = i; }
            }
            buckets.get(bmu).add(ci);
        }

        // Build order scanning ring; within bucket sort by proximity to neuron
        int[] order = new int[n];
        int pos = 0;
        for (int i = 0; i < m; i++) {
            List<Integer> bucket = buckets.get(i);
            if (bucket.isEmpty()) continue;
            Pt w = ring[i];
            bucket.sort(Comparator.comparingDouble(ci -> {
                Pt p = cities01[ci];
                double dx = w.x - p.x, dy = w.y - p.y;
                return dx*dx + dy*dy;
            }));
            for (int ci : bucket) order[pos++] = ci;
        }

        // Approx length in normalized space
        double s = 0.0;
        for (int i = 0; i < n; i++) {
            Pt a = cities01[order[i]];
            Pt b = cities01[order[(i + 1) % n]];
            s += Math.hypot(a.x - b.x, a.y - b.y);
        }
        return new Decode(order, s);
    }

    public static void main(String[] argv) throws Exception {
        Args a = Args.parse(argv);

        List<Pt> cities = a.csv.isEmpty() ? genCities(a.n, a.seed, 100.0) : readCsv(a.csv);
        int n = cities.size();
        int m = (a.neurons > 0) ? a.neurons : 8 * n;

        Random rng = new Random(a.seed);

        Pt[] cities01 = normalize(cities);

        // Init ring around centroid
        double cx = 0, cy = 0;
        for (Pt p : cities01) { cx += p.x; cy += p.y; }
        cx /= n; cy /= n;

        Pt[] ring = new Pt[m];
        for (int k = 0; k < m; k++) {
            double ang = 2.0 * Math.PI * k / m;
            double r = 0.3;
            double x = cx + r * Math.cos(ang) + (rng.nextDouble() - 0.5) * 0.02;
            double y = cy + r * Math.sin(ang) + (rng.nextDouble() - 0.5) * 0.02;
            ring[k] = new Pt(x, y);
        }

        // ---- Visualization logger (optional) ----
        VisualizationLogger viz = null;
        int vizEvery = Math.max(1, a.vizEvery);
        if (a.vizDir != null && !a.vizDir.isEmpty()) {
            viz = new VisualizationLogger(a.vizDir, vizEvery, a.vizCompress);

            // cities as double[][] for metadata.json (required by HTML)
            double[][] cityArr = new double[n][2];
            for (int i = 0; i < n; i++) {
                Pt p = cities.get(i);
                cityArr[i][0] = p.x;
                cityArr[i][1] = p.y;
            }
            viz.logCities(cityArr);

            Map<String, Object> cfg = new LinkedHashMap<>();
            cfg.put("algorithm", "SomTspMain");
            cfg.put("csv", a.csv);
            cfg.put("seed", a.seed);
            cfg.put("n", n);
            cfg.put("neurons", m);
            cfg.put("epochs", a.epochs);
            cfg.put("lr0", a.lr0);
            cfg.put("sigma0", a.sigma0);
            cfg.put("sigmaMin", a.sigmaMin);
            cfg.put("vizEvery", vizEvery);
            cfg.put("vizCompress", a.vizCompress);
            viz.logConfig(cfg);
        }

        // For the lower "epoch plot" in the HTML (optional).
        // We keep a small history and emit it into each snapshot.
        final int TRACE_MAX = 500;
        ArrayList<Double> traceX = new ArrayList<>(TRACE_MAX);
        ArrayList<Double> traceY = new ArrayList<>(TRACE_MAX);

        int logEvery = Math.max(1, a.epochs / 10);

        for (int t = 0; t < a.epochs; t++) {
            double frac = (a.epochs <= 1) ? 1.0 : (t / (double)(a.epochs - 1));
            double lr = a.lr0 * Math.pow(0.001 / a.lr0, frac);
            double sigma = a.sigma0 * Math.pow(a.sigmaMin / a.sigma0, frac);
            sigma = Math.max(sigma, a.sigmaMin);
            double inv2sig2 = 1.0 / (2.0 * sigma * sigma);

            // sample random city
            Pt p = cities01[rng.nextInt(n)];

            // BMU
            int bmu = 0;
            double best = Double.POSITIVE_INFINITY;
            for (int i = 0; i < m; i++) {
                Pt w = ring[i];
                double dx = w.x - p.x, dy = w.y - p.y;
                double d = dx*dx + dy*dy;
                if (d < best) { best = d; bmu = i; }
            }

            // neighborhood update on ring
            for (int i = 0; i < m; i++) {
                int rd = ringDist(i, bmu, m);
                double h = Math.exp(-(rd * rd) * inv2sig2);
                Pt w = ring[i];
                double nx = w.x + lr * h * (p.x - w.x);
                double ny = w.y + lr * h * (p.y - w.y);
                ring[i] = new Pt(nx, ny);
            }

            // Console log (existing behavior preserved)
            if ((t + 1) % logEvery == 0 || t == 0) {
                Decode d = decode(cities01, ring);
                System.out.printf("[epoch %6d] sigma=%.4f lr=%.5f L~(01)=%.4f%n",
                        (t + 1), sigma, lr, d.approxLen01);
            }

            // Visualization snapshot (independent of console logging)
            if (viz != null) {
                int iter = t + 1;

                // decode only when snapshot is due
                if (iter % vizEvery == 0) {
                    Decode d = decode(cities01, ring);
                    double bestLen = tourLen(cities, d.order);

                    // keep a small history for the "lower plot"
                    traceX.add((double) iter);
                    traceY.add(d.approxLen01);
                    if (traceX.size() > TRACE_MAX) {
                        traceX.remove(0);
                        traceY.remove(0);
                    }

                    viz.startSnapshot(iter);

                    // Required fields for the HTML:
                    viz.addBestTour(d.order, bestLen);
                    viz.addStats(bestLen, bestLen); // SOM has one tour; avg=best keeps UI stable

                    // Optional: epoch-series for HTML lower plot
                    double[] xs = new double[traceX.size()];
                    double[] ys = new double[traceY.size()];
                    for (int i = 0; i < traceX.size(); i++) {
                        xs[i] = traceX.get(i);
                        ys[i] = traceY.get(i);
                    }
                    Map<String, Object> epochSeries = new LinkedHashMap<>();
                    Map<String, Object> trace = new LinkedHashMap<>();
                    trace.put("x", xs);
                    trace.put("y", ys);
                    epochSeries.put("SOM", trace);
                    viz.add("epoch_series", epochSeries);

                    viz.endSnapshot();
                }
            }
        }

        Decode d = decode(cities01, ring);
        double finalLen = tourLen(cities, d.order);

        // REQUIRED for BenchAllMain final plot (preserve existing outputs)
        System.out.printf("SOM decoded length: %.6f%n", finalLen);
        System.out.printf("FINAL length: %.6f%n", finalLen);

        if (viz != null) viz.close();
    }
}