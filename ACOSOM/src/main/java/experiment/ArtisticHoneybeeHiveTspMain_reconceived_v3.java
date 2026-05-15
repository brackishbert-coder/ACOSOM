package experiment;

import viz.VisualizationLogger;

import java.io.*;
import java.util.*;

/**
 * Artistic Honeybee Hive TSP (re-conceived).
 *
 * Goal: honor your "hive ecology + waggle + nectar gradient" desires while keeping it runnable and
 * producing visible motion in your visualizer / plots.html / PDF pipeline.
 *
 * Core optimizer: Artificial Bee Colony (ABC) adapted to TSP, with:
 *  - multiple hives (sub-populations)
 *  - employed / onlooker / scout phases (built-in exploration, avoids freezing at iter=1)
 *  - waggle dance represented as a dance-intensity NxN matrix used as edge desirability
 *  - nectar field per city (seeded, dynamic, never starves to zero)
 *  - lightweight hive "stacked layers" constraints affecting population size and waggle ability
 *
 * Visualization contract (matches other runners):
 *  - vizLog.addBestTour(tour, bestLen)
 *  - vizLog.addStats(bestLen, avgLen)
 *  - vizLog.addPheromone(matrix, threshold)  (use threshold=0.0 for full NxN/sparse-all)
 *
 * Stdout contract:
 *  - [iter ####] best=... avg=... dBest=...
 *  - FINAL best length: ...
 *  - FINAL avg length: ...
 */
public class ArtisticHoneybeeHiveTspMain_reconceived_v3 {

    // ------------------------ CLI ------------------------

    static class Args {
        // input
        String csv = "cities.csv";
        long seed = 1;
        int iters = 500;

        // colonies
        int hives = 2;
        int beesPerHive = 40;     // food sources count in ABC
        int onlookersPerHive = 40;
        int scoutLimit = 60;      // trials before scout reset (ABC standard knob)

        // neighborhood / exploration
        int neighborOps = 2;      // number of random/biased mutations per attempt
        double acceptWorseProb = 0.02; // tiny artistic "chaos"

        // waggle / dance (NxN matrix)
        double danceEvap = 0.20;  // per iteration evaporation
        double waggleDepositQ = 4.0;
        int waggleTopK = 6;       // top solutions per hive to waggle
        double alphaDance = 1.6;  // how strongly dance influences city selection
        double gammaDist = 1.0;   // how strongly distance discourages edges (smaller => more exploration)

        // waggle heuristics extensions
        double momentumAlpha = 0.85;      // EWMA smoothing for improvement momentum (per hive)
        double momentumWeight = 0.90;     // how much momentum boosts dance deposits
        double entropyEwma = 0.10;        // EWMA rate for edge-usage field (rarity/entropy heuristic)
        double entropyWeight = 0.55;      // boosts low-used edges to maintain exploration diversity
        double nectarMidWeight = 0.60;    // boosts dance on edges adjacent to nectar-rich areas

        // intensification toward global best (dynamic selection pressure)
        int intensifyStartIter = 200;        // when ramping can begin
        int intensifyRampIters = 400;        // ramp duration until max weight
        double intensifyMaxWeight = 1.5;     // max multiplicative boost on global-best edges
        int stallWindow = 75;               // iterations of no improvement to trigger stall boost
        double stallEps = 1e-6;             // improvement threshold to count as progress
        double stallBoost = 0.8;            // additional boost when stalled

        // nectar
        double nectarMin = 0.12;
        double nectarMax = 2.2;
        double nectarVisitDecay = 0.08;    // visited -> decreases
        double nectarRecoverRate = 0.05;   // unvisited -> increases toward base
        double hiveDistanceScale = 0.75;   // nectar effective falls with distance from hive

        // hive "stack layers" (runnable approximation)
        int layersMin = 2, layersMax = 6;
        int gridW = 10, gridH = 10;
        double broodInitFrac = 0.18;
        double foodInitFrac  = 0.14;
        int queenLifetime = 40;

        // how ecology affects optimization
        double prosperityEwma = 0.25;
        double queenSpawnChanceBase = 0.015;   // spawn new hive rarely
        double queenSpawnChanceGain = 0.08;
        int maxHives = 6;
        int beesPerHiveMin = 18;
        int beesPerHiveMax = 80;

        // "artistic reward": nectar bonus influences fitness so bees sometimes prefer prosperous regions
        double nectarBonusWeight = 0.10;

        // viz
        String vizDir = "";
        int vizEvery = 1;
        boolean vizCompress = true;
        double vizPherThreshold = 0.0;

        // stdout
        int printEvery = 10;
    }

    static Args a = new Args();
    static Random rng;

    // ------------------------ Geometry ------------------------

    static class Pt { final double x, y; Pt(double x, double y){this.x=x; this.y=y;} }

    static List<Pt> cities;
    static double[][] D;

    // ------------------------ Nectar ------------------------

    static double[] baseNectar;
    static double[] nectar;
    static int[] visitCount; // per iteration counts (drives nectar dynamics)

    // ------------------------ Hive / Cells ------------------------

    enum CellKind { EMPTY, BROOD, FOOD, BEE }

    static class Hive {
        final int hiveCity;

        final int layers, w, h;
        final int capacity;      // layers*w*h
        int queenAge = 0;
        boolean queenAlive = true;

        // counts (approx physical constraint)
        int broodCells;
        int foodCells;
        int beeCells;

        double storedFood = 0.0;
        double prosperity = 0.0;

        // population sizes (can drift with prosperity within bounds)
        int bees;        // food sources
        int onlookers;

        Hive(int hiveCity, int layers, int w, int h, int bees, int onlookers) {
            this.hiveCity = hiveCity;
            this.layers = layers;
            this.w = w;
            this.h = h;
            this.capacity = layers * w * h;

            // initial occupancy
            this.broodCells = (int)Math.round(a.broodInitFrac * capacity);
            this.foodCells  = (int)Math.round(a.foodInitFrac  * capacity);
            this.beeCells   = Math.min(capacity - broodCells - foodCells, Math.max(10, (int)Math.round(0.10 * capacity)));

            this.bees = bees;
            this.onlookers = onlookers;

            // initial food: proportional to foodCells
            this.storedFood = Math.max(0.5, 0.03 * foodCells);
        }

        int freeCells() {
            int used = broodCells + foodCells + beeCells;
            return Math.max(0, capacity - used);
        }

        boolean hasWaggleSpace() {
            // "waggle needs space": require some free cells
            return freeCells() >= Math.max(10, capacity / 20);
        }
    }

    // ------------------------ ABC population ------------------------

    static class Source {
        int[] tour;
        double length;
        double nectarReward;
        double fitness; // higher is better
        int trials;

        Source(int[] tour) {
            this.tour = tour;
        }
    }

    static class HivePop {
        Hive hive;
        Source[] sources;
        double lastBestLen = Double.POSITIVE_INFINITY;
        double momentum = 0.0;
    }

    static List<HivePop> pops = new ArrayList<>();

    // dance intensity NxN (like pheromone)
    static double[][] dance;

    // edge usage field (for entropy / diversity heuristic)
    static double[][] edgeUseEwma;
    static double[][] edgeUseThisIter;

    // global best edge mask for intensification
    static boolean[][] bestEdgeMask;

    // global best
    static double globalBestLen = Double.POSITIVE_INFINITY;
    static int[] globalBestTour = null;

    // ------------------------ Main ------------------------

    public static void main(String[] args) throws Exception {
        parseArgs(args);
        rng = new Random(a.seed);

        cities = readCsv(a.csv);
        int n = cities.size();
        if (n < 3) throw new IllegalArgumentException("Need at least 3 cities");

        D = buildDist(cities);

        baseNectar = new double[n];
        nectar = new double[n];
        visitCount = new int[n];
        initNectar();

        dance = new double[n][n];
        edgeUseEwma = new double[n][n];
        edgeUseThisIter = new double[n][n];
        bestEdgeMask = new boolean[n][n];

        initHivesAndPopulations();

        VisualizationLogger vizLog = null;
        if (a.vizDir != null && !a.vizDir.isEmpty()) {
            vizLog = new VisualizationLogger(a.vizDir, Math.max(1, a.vizEvery), a.vizCompress);
            vizLog.logCities(citiesToArray(cities));

            Map<String, Object> cfg = new LinkedHashMap<>();
            cfg.put("algorithm", "ARTISTIC_BEE_HIVE_ABC");
            cfg.put("n", n);
            cfg.put("iters", a.iters);
            cfg.put("seed", a.seed);
            cfg.put("hives", a.hives);
            cfg.put("beesPerHive", a.beesPerHive);
            cfg.put("onlookersPerHive", a.onlookersPerHive);
            cfg.put("scoutLimit", a.scoutLimit);
            cfg.put("neighborOps", a.neighborOps);
            cfg.put("danceEvap", a.danceEvap);
            cfg.put("waggleDepositQ", a.waggleDepositQ);
            cfg.put("waggleTopK", a.waggleTopK);
            cfg.put("alphaDance", a.alphaDance);
            cfg.put("gammaDist", a.gammaDist);
            cfg.put("nectarVisitDecay", a.nectarVisitDecay);
            cfg.put("nectarRecoverRate", a.nectarRecoverRate);
            cfg.put("nectarBonusWeight", a.nectarBonusWeight);
            cfg.put("vizEvery", a.vizEvery);
            vizLog.logConfig(cfg);
        }
        double lastAvg = Double.NaN;
        double lastBestSeen = Double.POSITIVE_INFINITY;
        int stallCount = 0;

        for (int it = 0; it < a.iters; it++) {
            Arrays.fill(visitCount, 0);
            // reset per-iter edge usage accumulator
            int nCities = cities.size();
            for (int i = 0; i < nCities; i++) Arrays.fill(edgeUseThisIter[i], 0.0);

            // --- Evaporate dance matrix ---
            evaporateDance();

            // dynamic intensification weight (selection pressure toward current global best)
            double intensifyW = computeIntensifyWeight(it, stallCount);

            // --- Ecology step: queen age, prosperity, optional spawn ---
            ecologyStep();

            // --- ABC cycle per hive ---
            double iterBest = Double.POSITIVE_INFINITY;
            int[] iterBestTour = null;

            double sumLen = 0.0;
            int totalSources = 0;

            for (HivePop hp : pops) {
                if (!hp.hive.queenAlive) continue;

                // employed bees phase
                for (int i = 0; i < hp.sources.length; i++) {
                    Source s = hp.sources[i];
                    Source candidate = neighborSource(hp.hive, s);
                    if (better(candidate, s)) {
                        hp.sources[i] = candidate;
                    } else {
                        s.trials++;
                    }
                }

                // compute fitness & selection probs
                double fitSum = 0.0;
                for (Source s : hp.sources) {
                    evaluate(hp.hive, s);
                    fitSum += s.fitness;
                }

                // onlooker bees phase
                int onlookers = hp.hive.onlookers;
                for (int k = 0; k < onlookers; k++) {
                    int idx = roulettePick(hp.sources, fitSum);
                    Source s = hp.sources[idx];
                    Source cand = neighborSource(hp.hive, s);
                    if (better(cand, s)) {
                        hp.sources[idx] = cand;
                    } else {
                        s.trials++;
                    }
                }

                // scout phase
                for (int i = 0; i < hp.sources.length; i++) {
                    Source s = hp.sources[i];
                    if (s.trials >= a.scoutLimit) {
                        hp.sources[i] = randomSource(hp.hive);
                    }
                }

                // re-evaluate after modifications, update best, waggle deposit
                Arrays.sort(hp.sources, Comparator.comparingDouble(o -> o.length));
                for (Source s : hp.sources) evaluate(hp.hive, s);

                // momentum: reward consistent improvement (per hive)
                Source hiveBestNow = hp.sources[0];
                if (Double.isFinite(hp.lastBestLen) && hp.lastBestLen > 1e-9) {
                    double imp = (hp.lastBestLen - hiveBestNow.length) / hp.lastBestLen;
                    if (!Double.isFinite(imp)) imp = 0.0;
                    hp.momentum = a.momentumAlpha * hp.momentum + (1.0 - a.momentumAlpha) * imp;
                }
                hp.lastBestLen = hiveBestNow.length;
                // waggle deposit from topK if hive has space to waggle
                if (hp.hive.hasWaggleSpace()) {
                    int topK = Math.min(a.waggleTopK, hp.sources.length);
                    for (int k = 0; k < topK; k++) {
                        depositDance(hp.sources[k].tour, hp.sources[k].length, hp.hive, hp.momentum, intensifyW);
                    }
                }

                // gather per-iteration stats
                for (Source s : hp.sources) {
                    sumLen += s.length;
                    totalSources++;
                }

                Source best = hp.sources[0];
                if (best.length < iterBest) {
                    iterBest = best.length;
                    iterBestTour = Arrays.copyOf(best.tour, best.tour.length);
                }
                if (best.length < globalBestLen) {
                    globalBestLen = best.length;
                    globalBestTour = Arrays.copyOf(best.tour, best.tour.length);
                    updateBestEdgeMask();
                }

                // hive collects some nectar (artistic link)
                hp.hive.storedFood += 0.05 * best.nectarReward;
                hp.hive.storedFood = Math.min(20.0, hp.hive.storedFood);
            }

            lastAvg = (totalSources == 0) ? Double.NaN : (sumLen / totalSources);

            // stall tracking (based on global best)
            if (Double.isFinite(globalBestLen)) {
                if (Double.isFinite(lastBestSeen) && (lastBestSeen - globalBestLen) > a.stallEps) {
                    stallCount = 0;
                } else {
                    stallCount++;
                }
                lastBestSeen = globalBestLen;
            }

            // --- Update edge-usage EWMA (entropy heuristic state) ---
            double eta = clamp(a.entropyEwma, 0.0, 1.0);
            if (eta > 0) {
                int nE = cities.size();
                for (int i = 0; i < nE; i++) {
                    for (int j = 0; j < nE; j++) {
                        edgeUseEwma[i][j] = (1.0 - eta) * edgeUseEwma[i][j] + eta * edgeUseThisIter[i][j];
                    }
                }
            }

            // --- Nectar dynamics after city visits ---
            updateNectar();

            // --- Print (BenchAllMain2-friendly: ONLY best + avg numeric) ---
            if (it % Math.max(1, a.printEvery) == 0) {
                double safeBest = Double.isFinite(iterBest) ? iterBest : globalBestLen;
                double safeAvg  = Double.isFinite(lastAvg)  ? lastAvg  : safeBest;
                System.out.printf("[iter %d] best: %.6f avg: %.6f%n", it, safeBest, safeAvg);
            }

            // --- Viz snapshot (sanitize numbers; NEVER write Infinity/NaN into JSON) ---
            if (vizLog != null) {
                vizLog.startSnapshot(it);

                double safeBest = finiteOr(iterBest, globalBestLen);
                double safeAvg  = finiteOr(lastAvg, safeBest);
                double safeGlobal = finiteOr(globalBestLen, safeBest);

                if (iterBestTour != null && isFinite(safeBest)) {
                    vizLog.addBestTour(iterBestTour, safeBest);
                }
                if (isFinite(safeBest) && isFinite(safeAvg)) {
                    vizLog.addStats(safeBest, safeAvg);
                } else if (isFinite(safeBest)) {
                    vizLog.addStats(safeBest, safeBest);
                }

                vizLog.addPheromone(dance, a.vizPherThreshold);

                if (isFinite(safeGlobal)) {
                    vizLog.add("global_best_length", safeGlobal);
                }

                vizLog.add("alive_hives", countAliveHives());
                vizLog.endSnapshot();
            }
        }

        System.out.printf("FINAL best length: %.6f%n", globalBestLen);
        System.out.printf("FINAL avg length: %.6f%n", finiteOr(lastAvg, globalBestLen));
if (globalBestTour != null) System.out.println("Tour: " + Arrays.toString(globalBestTour));

        if (vizLog != null) vizLog.close();
    }

    // ------------------------ Hive init ------------------------

    static void initHivesAndPopulations() {
        pops.clear();
        int n = cities.size();

        Set<Integer> used = new HashSet<>();
        int h = Math.max(1, a.hives);
        for (int i = 0; i < h; i++) {
            int city = rng.nextInt(n);
            int guard = 0;
            while (used.contains(city) && guard++ < 20) city = rng.nextInt(n);
            used.add(city);

            int layers = a.layersMin + rng.nextInt(Math.max(1, a.layersMax - a.layersMin + 1));
            Hive hive = new Hive(city, layers, a.gridW, a.gridH, a.beesPerHive, a.onlookersPerHive);

            HivePop hp = new HivePop();
            hp.hive = hive;
            hp.sources = new Source[hive.bees];
            for (int s = 0; s < hp.sources.length; s++) {
                hp.sources[s] = randomSource(hive);
                evaluate(hive, hp.sources[s]);
            }
            Arrays.sort(hp.sources, Comparator.comparingDouble(o -> o.length));
            pops.add(hp);
        }
    }

    static int countAliveHives() {
        int c = 0;
        for (HivePop hp : pops) if (hp.hive.queenAlive) c++;
        return c;
    }

    // ------------------------ Ecology ------------------------

    static void ecologyStep() {
        // prosperity depends on storedFood and local nectar around hive
        int spawnRequests = 0;

        // IMPORTANT: do NOT modify pops while iterating (ConcurrentModificationException)
        for (int idx = 0; idx < pops.size(); idx++) {
            HivePop hp = pops.get(idx);
            Hive hive = hp.hive;
            if (!hive.queenAlive) continue;

            hive.queenAge++;

            double localN = localNectarSignal(hive.hiveCity);
            double foodS = clamp01(hive.storedFood / 8.0);
            double raw = 0.6 * clamp01(localN) + 0.4 * foodS;
            hive.prosperity = (1.0 - a.prosperityEwma) * hive.prosperity + a.prosperityEwma * raw;

            // adjust population sizes within bounds (run-ability)
            int targetBees = a.beesPerHiveMin + (int)Math.round((a.beesPerHiveMax - a.beesPerHiveMin) * hive.prosperity);
            targetBees = clamp(targetBees, a.beesPerHiveMin, a.beesPerHiveMax);
            int targetOnlookers = targetBees;

            hive.bees = targetBees;
            hive.onlookers = targetOnlookers;

            // queen death -> hive becomes inactive; emergency "queen" is modeled as storedFood reserve
            if (hive.queenAge >= a.queenLifetime) {
                if (hive.storedFood < 1.2) {
                    hive.queenAlive = false;
                } else {
                    // emergency queen consumes food and resets age
                    hive.storedFood -= 0.8;
                    hive.queenAge = 0;
                }
            }

            // possible spawn new hive (rare): record request, perform after loop
            if (pops.size() + spawnRequests < a.maxHives) {
                double p = a.queenSpawnChanceBase + a.queenSpawnChanceGain * hive.prosperity;
                if (rng.nextDouble() < p) spawnRequests++;
            }
        }

        // perform spawns after loop
        for (int s = 0; s < spawnRequests; s++) {
            if (pops.size() >= a.maxHives) break;
            spawnHiveNearProsperity();
        }

        // ensure populations match current hive sizes (resize occasionally)
        for (int idx = 0; idx < pops.size(); idx++) {
            HivePop hp = pops.get(idx);
            if (!hp.hive.queenAlive) continue;
            int desired = hp.hive.bees;
            if (desired == hp.sources.length) continue;

            Source[] old = hp.sources;
            Source[] neu = new Source[desired];
            Arrays.sort(old, Comparator.comparingDouble(o -> o.length));
            int keep = Math.min(old.length, neu.length);
            for (int i = 0; i < keep; i++) neu[i] = old[i];
            for (int i = keep; i < neu.length; i++) neu[i] = randomSource(hp.hive);
            hp.sources = neu;
        }
    }

    static void spawnHiveNearProsperity() {
        int n = cities.size();

        // choose city with higher nectar, but also spread out
        double sum = 0.0;
        double[] w = new double[n];
        for (int i = 0; i < n; i++) {
            double score = Math.pow(nectar[i], 2.0);
            w[i] = score;
            sum += score;
        }
        if (sum <= 0) return;

        int city = roulettePick(w, sum);

        int layers = a.layersMin + rng.nextInt(Math.max(1, a.layersMax - a.layersMin + 1));
        Hive hive = new Hive(city, layers, a.gridW, a.gridH, a.beesPerHive, a.onlookersPerHive);

        HivePop hp = new HivePop();
        hp.hive = hive;
        hp.sources = new Source[hive.bees];
        for (int s = 0; s < hp.sources.length; s++) {
            hp.sources[s] = randomSource(hive);
            evaluate(hive, hp.sources[s]);
        }
        Arrays.sort(hp.sources, Comparator.comparingDouble(o -> o.length));
        pops.add(hp);
    }

    static double localNectarSignal(int hiveCity) {
        // distance-weighted sample (cheap)
        int n = cities.size();
        double s = 0.0, wsum = 0.0;
        for (int k = 0; k < Math.min(20, n); k++) {
            int idx = (hiveCity + 7 * k) % n;
            double d = D[hiveCity][idx];
            double w = 1.0 / (1.0 + d);
            s += w * nectar[idx];
            wsum += w;
        }
        return (wsum > 0 ? s / wsum : 0.0);
    }

    // ------------------------ ABC mechanics ------------------------

    static Source randomSource(Hive hive) {
        int n = cities.size();
        int[] perm = new int[n];
        for (int i = 0; i < n; i++) perm[i] = i;

        // seeded shuffle
        for (int i = n - 1; i > 0; i--) {
            int j = rng.nextInt(i + 1);
            int t = perm[i]; perm[i] = perm[j]; perm[j] = t;
        }

        // rotate so hiveCity is at index 0 (artistic: hive is "home")
        int pos = 0;
        for (int i = 0; i < n; i++) if (perm[i] == hive.hiveCity) { pos = i; break; }
        int[] tour = new int[n];
        for (int i = 0; i < n; i++) tour[i] = perm[(pos + i) % n];

        Source s = new Source(tour);
        s.trials = 0;
        evaluate(hive, s);
        return s;
    }

    static Source neighborSource(Hive hive, Source base) {
        int[] t = Arrays.copyOf(base.tour, base.tour.length);

        for (int op = 0; op < Math.max(1, a.neighborOps); op++) {
            // pick two cut points biased by dance + nectar (so "movement" is guided but not frozen)
            int i = 1 + rng.nextInt(t.length - 2);
            int j = 1 + rng.nextInt(t.length - 2);
            if (i > j) { int tmp = i; i = j; j = tmp; }
            if (j - i < 2) { j = Math.min(t.length - 1, i + 2); }

            // with 50% chance do 2-opt reverse; else do swap
            if (rng.nextBoolean()) {
                reverse(t, i, j);
            } else {
                int tmp = t[i]; t[i] = t[j]; t[j] = tmp;
            }

            // small bias step: probabilistically "snap" one endpoint toward a dance-favored neighbor
            if (rng.nextDouble() < 0.35) {
                int at = 1 + rng.nextInt(t.length - 2);
                int from = t[at - 1];
                int current = t[at];
                int better = pickDanceBiasedNeighbor(hive, from, current, t);
                t[at] = better;
                // fix duplicates by swapping back the old city position
                fixPermutation(t, at);
            }
        }

        Source s = new Source(t);
        s.trials = base.trials;
        evaluate(hive, s);

        // tiny chaos: allow worse sometimes (keeps motion alive)
        if (rng.nextDouble() < a.acceptWorseProb) {
            s.fitness *= 0.995;
        }
        return s;
    }

    static void fixPermutation(int[] tour, int modifiedIndex) {
        // if duplicate exists, swap with the missing city position
        int n = tour.length;
        boolean[] seen = new boolean[n];
        int dupCity = tour[modifiedIndex];
        int dupCount = 0;
        for (int v : tour) {
            if (seen[v]) { dupCity = v; dupCount++; }
            else seen[v] = true;
        }
        if (dupCount == 0) return;

        int missing = -1;
        for (int i = 0; i < n; i++) if (!seen[i]) { missing = i; break; }
        if (missing < 0) return;

        // find the other duplicate position (not modifiedIndex)
        for (int i = 0; i < n; i++) {
            if (i != modifiedIndex && tour[i] == dupCity) {
                tour[i] = missing;
                break;
            }
        }
    }

    static int pickDanceBiasedNeighbor(Hive hive, int fromCity, int curCity, int[] tour) {
        int n = cities.size();

        // build a small candidate pool from tour cities (keeps it permutation-friendly)
        int K = Math.min(10, n);
        int best = curCity;
        double bestScore = -1;

        for (int tries = 0; tries < K; tries++) {
            int idx = 1 + rng.nextInt(n - 1);
            int cand = tour[idx];
            if (cand == curCity) continue;

            double tau = Math.max(1e-12, dance[fromCity][cand]);
            double d = D[fromCity][cand] + 1e-9;
            double nec = effectiveNectar(hive.hiveCity, cand);

            double score = Math.pow(tau + 1e-6, a.alphaDance) * Math.pow(nec, 0.8) * Math.pow(1.0 / d, a.gammaDist);
            if (score > bestScore) { bestScore = score; best = cand; }
        }

        return best;
    }

    static boolean better(Source a, Source b) {
        // lower length is better; break ties with higher fitness (nectar reward)
        if (a.length + 1e-12 < b.length) return true;
        if (Math.abs(a.length - b.length) <= 1e-12 && a.fitness > b.fitness) return true;
        return false;
    }

    static void evaluate(Hive hive, Source s) {
        s.length = tourLen(s.tour);
        s.nectarReward = tourNectarReward(hive.hiveCity, s.tour);
        // fitness: invert length, add nectar bonus (small, to keep TSP primary)
        double inv = 1.0 / Math.max(1e-9, s.length);
        s.fitness = inv * (1.0 + a.nectarBonusWeight * s.nectarReward);
    }

    static double tourNectarReward(int hiveCity, int[] tour) {
        double r = 0.0;
        for (int v : tour) {
            // count visits for nectar update (per iteration)
            visitCount[v]++;
            r += effectiveNectar(hiveCity, v);
        }
        return r / Math.max(1, tour.length);
    }

    static int roulettePick(Source[] srcs, double fitSum) {
        if (fitSum <= 0) return rng.nextInt(srcs.length);
        double r = rng.nextDouble() * fitSum;
        double c = 0.0;
        for (int i = 0; i < srcs.length; i++) {
            c += srcs[i].fitness;
            if (c >= r) return i;
        }
        return srcs.length - 1;
    }

    static int roulettePick(double[] w, double sum) {
        double r = rng.nextDouble() * sum;
        double c = 0.0;
        for (int i = 0; i < w.length; i++) {
            c += w[i];
            if (c >= r) return i;
        }
        return w.length - 1;
    }

    
    // ------------------------ Intensification helpers ------------------------

    static void updateBestEdgeMask() {
        if (globalBestTour == null || bestEdgeMask == null) return;
        for (int i = 0; i < bestEdgeMask.length; i++) Arrays.fill(bestEdgeMask[i], false);
        int n = globalBestTour.length;
        for (int k = 0; k < n; k++) {
            int a0 = globalBestTour[k];
            int b0 = globalBestTour[(k + 1) % n];
            bestEdgeMask[a0][b0] = true;
            bestEdgeMask[b0][a0] = true;
        }
    }

    static double computeIntensifyWeight(int iter, int stallCount) {
        double ramp = 0.0;
        if (iter >= a.intensifyStartIter) {
            int t = iter - a.intensifyStartIter;
            ramp = clamp01(t / (double) Math.max(1, a.intensifyRampIters));
        }
        double w = ramp * a.intensifyMaxWeight;
        if (stallCount >= a.stallWindow) w += a.stallBoost;
        if (!Double.isFinite(w) || w < 0) w = 0.0;
        return w;
    }

// ------------------------ Dance matrix ------------------------

    static void evaporateDance() {
        double keep = Math.max(0.0, 1.0 - a.danceEvap);
        int n = dance.length;
        for (int i = 0; i < n; i++)
            for (int j = 0; j < n; j++)
                dance[i][j] *= keep;
    }

    static void depositDance(int[] tour, double length, Hive hive, double momentum, double intensifyW) {
        if (tour == null || tour.length < 2) return;

        double prosper = 0.5 + 0.8 * hive.prosperity;
        double baseAdd = (a.waggleDepositQ * prosper) / Math.max(1e-9, length);

        double mom = Math.max(0.0, momentum);
        double momentumBoost = 1.0 + a.momentumWeight * mom;

        int n = tour.length;
        for (int k = 0; k < n; k++) {
            int i = tour[k];
            int j = tour[(k + 1) % n];

            double nec = (effectiveNectar(hive.hiveCity, i) + effectiveNectar(hive.hiveCity, j)) * 0.5;
            double necNorm = (nec - a.nectarMin) / Math.max(1e-9, (a.nectarMax - a.nectarMin));
            double nectarBoost = 1.0 + a.nectarMidWeight * clamp01(necNorm);

            double use = edgeUseEwma[i][j];
            double rarity = 1.0 / Math.sqrt(1.0 + Math.max(0.0, use));
            double entropyBoost = 1.0 + a.entropyWeight * rarity;

            // intensification: boost edges that appear in the current global best tour
            double iw = Double.isFinite(intensifyW) ? Math.max(0.0, intensifyW) : 0.0;
            double bestBoost = 1.0;
            if (iw > 0.0 && bestEdgeMask != null && bestEdgeMask[i][j]) {
                bestBoost = 1.0 + iw;
            }

            double add = baseAdd * momentumBoost * nectarBoost * entropyBoost * bestBoost;
            if (!Double.isFinite(add) || add <= 0) add = 0.0;

            dance[i][j] += add;
            dance[j][i] += add;

            edgeUseThisIter[i][j] += 1.0;
            edgeUseThisIter[j][i] += 1.0;
        }
    }
    

    // ------------------------ Nectar dynamics ------------------------

    static void initNectar() {
        int n = cities.size();
        for (int i = 0; i < n; i++) {
            double u = hashToUnit01(a.seed, i * 0x9E3779B97F4A7C15L);
            baseNectar[i] = clamp(a.nectarMin + (a.nectarMax - a.nectarMin) * (0.35 + 0.65 * u), a.nectarMin, a.nectarMax);
            nectar[i] = baseNectar[i];
        }
    }

    static double effectiveNectar(int hiveCity, int cityIdx) {
        double fall = 1.0 / (1.0 + D[hiveCity][cityIdx] / Math.max(1e-6, a.hiveDistanceScale));
        double v = nectar[cityIdx] * (0.35 + 0.65 * fall);
        return clamp(v, a.nectarMin, a.nectarMax);
    }

    static void updateNectar() {
        int n = nectar.length;
        for (int i = 0; i < n; i++) {
            if (visitCount[i] > 0) {
                double f = 1.0 - a.nectarVisitDecay * Math.min(1.0, visitCount[i] / 20.0);
                nectar[i] *= f;
            } else {
                nectar[i] += a.nectarRecoverRate * (baseNectar[i] - nectar[i]);
            }
            nectar[i] = clamp(nectar[i], a.nectarMin, a.nectarMax);
        }
    }

    // ------------------------ TSP helpers ------------------------

    static double tourLen(int[] tour) {
        double L = 0.0;
        for (int i = 0; i < tour.length - 1; i++) L += D[tour[i]][tour[i + 1]];
        L += D[tour[tour.length - 1]][tour[0]];
        return L;
    }

    static void reverse(int[] a, int i, int j) {
        while (i < j) {
            int t = a[i]; a[i] = a[j]; a[j] = t;
            i++; j--;
        }
    }

    // ------------------------ IO ------------------------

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
        return pts;
    }

    static double[][] buildDist(List<Pt> pts) {
        int n = pts.size();
        double[][] d = new double[n][n];
        for (int i = 0; i < n; i++) {
            Pt A = pts.get(i);
            for (int j = 0; j < n; j++) {
                Pt B = pts.get(j);
                d[i][j] = Math.hypot(A.x - B.x, A.y - B.y);
            }
        }
        return d;
    }

    static double[][] citiesToArray(List<Pt> pts) {
        double[][] arr = new double[pts.size()][2];
        for (int i = 0; i < pts.size(); i++) {
            arr[i][0] = pts.get(i).x;
            arr[i][1] = pts.get(i).y;
        }
        return arr;
    }

    // ------------------------ Safe numeric helpers (prevent Infinity/NaN in JSON) ------------------------

    static double finiteOr(double v, double fallback) {
        return Double.isFinite(v) ? v : fallback;
    }

    static boolean isFinite(double v) {
        return Double.isFinite(v);
    }

// ------------------------ Math utils ------------------------

    static double clamp(double x, double lo, double hi) { return Math.max(lo, Math.min(hi, x)); }
    static double clamp01(double x) { return clamp(x, 0.0, 1.0); }
    static int clamp(int x, int lo, int hi) { return Math.max(lo, Math.min(hi, x)); }

    static double hashToUnit01(long seed, long v) {
        long x = v + 0x9E3779B97F4A7C15L + (seed << 1);
        x ^= (x >>> 30);
        x *= 0xBF58476D1CE4E5B9L;
        x ^= (x >>> 27);
        x *= 0x94D049BB133111EBL;
        x ^= (x >>> 31);
        long mant = x & ((1L << 53) - 1);
        return mant / (double) (1L << 53);
    }

    // ------------------------ Arg parsing ------------------------

    static void parseArgs(String[] argv) {
        for (int i = 0; i < argv.length; i++) {
            String k = argv[i];
            if (!k.startsWith("--")) continue;
            String v = (i + 1 < argv.length) ? argv[i + 1] : "";

            switch (k) {
                case "--csv": a.csv = v; i++; break;
                case "--seed": a.seed = Long.parseLong(v); i++; break;
                case "--iters": a.iters = Integer.parseInt(v); i++; break;

                case "--hives": a.hives = Integer.parseInt(v); i++; break;
                case "--beesPerHive": a.beesPerHive = Integer.parseInt(v); i++; break;
                case "--onlookersPerHive": a.onlookersPerHive = Integer.parseInt(v); i++; break;
                case "--scoutLimit": a.scoutLimit = Integer.parseInt(v); i++; break;

                case "--neighborOps": a.neighborOps = Integer.parseInt(v); i++; break;
                case "--acceptWorseProb": a.acceptWorseProb = Double.parseDouble(v); i++; break;

                case "--danceEvap": a.danceEvap = Double.parseDouble(v); i++; break;
                case "--waggleDepositQ": a.waggleDepositQ = Double.parseDouble(v); i++; break;
                case "--waggleTopK": a.waggleTopK = Integer.parseInt(v); i++; break;
                case "--alphaDance": a.alphaDance = Double.parseDouble(v); i++; break;
                case "--gammaDist": a.gammaDist = Double.parseDouble(v); i++; break;

                case "--nectarMin": a.nectarMin = Double.parseDouble(v); i++; break;
                case "--nectarMax": a.nectarMax = Double.parseDouble(v); i++; break;
                case "--nectarVisitDecay": a.nectarVisitDecay = Double.parseDouble(v); i++; break;
                case "--nectarRecoverRate": a.nectarRecoverRate = Double.parseDouble(v); i++; break;
                case "--hiveDistanceScale": a.hiveDistanceScale = Double.parseDouble(v); i++; break;

                case "--nectarBonusWeight": a.nectarBonusWeight = Double.parseDouble(v); i++; break;

                case "--queenLifetime": a.queenLifetime = Integer.parseInt(v); i++; break;
                case "--maxHives": a.maxHives = Integer.parseInt(v); i++; break;

                case "--intensifyStartIter": a.intensifyStartIter = Integer.parseInt(v); i++; break;
                case "--intensifyRampIters": a.intensifyRampIters = Integer.parseInt(v); i++; break;
                case "--intensifyMaxWeight": a.intensifyMaxWeight = Double.parseDouble(v); i++; break;
                case "--stallWindow": a.stallWindow = Integer.parseInt(v); i++; break;
                case "--stallEps": a.stallEps = Double.parseDouble(v); i++; break;
                case "--stallBoost": a.stallBoost = Double.parseDouble(v); i++; break;

                case "--momentumAlpha": a.momentumAlpha = Double.parseDouble(v); i++; break;
                case "--momentumWeight": a.momentumWeight = Double.parseDouble(v); i++; break;
                case "--entropyEwma": a.entropyEwma = Double.parseDouble(v); i++; break;
                case "--entropyWeight": a.entropyWeight = Double.parseDouble(v); i++; break;
                case "--nectarMidWeight": a.nectarMidWeight = Double.parseDouble(v); i++; break;

                case "--vizDir": a.vizDir = v; i++; break;
                case "--vizEvery": a.vizEvery = Integer.parseInt(v); i++; break;
                case "--vizCompress": a.vizCompress = !"0".equals(v) && !"false".equalsIgnoreCase(v); i++; break;
                case "--vizPherThreshold": a.vizPherThreshold = Double.parseDouble(v); i++; break;

                case "--printEvery": a.printEvery = Integer.parseInt(v); i++; break;
            }
        }

        // clamps for run-ability
        a.hives = clamp(a.hives, 1, 12);
        a.beesPerHive = clamp(a.beesPerHive, 10, 200);
        a.onlookersPerHive = clamp(a.onlookersPerHive, 0, 400);
        a.scoutLimit = clamp(a.scoutLimit, 5, 2000);
        a.neighborOps = clamp(a.neighborOps, 1, 10);

        a.danceEvap = clamp(a.danceEvap, 0.0, 0.95);
        a.momentumAlpha = clamp(a.momentumAlpha, 0.0, 0.999);
        a.momentumWeight = clamp(a.momentumWeight, 0.0, 5.0);
        a.entropyEwma = clamp(a.entropyEwma, 0.0, 1.0);
        a.entropyWeight = clamp(a.entropyWeight, 0.0, 5.0);
        a.nectarMidWeight = clamp(a.nectarMidWeight, 0.0, 5.0);
        a.intensifyStartIter = Math.max(0, a.intensifyStartIter);
        a.intensifyRampIters = Math.max(1, a.intensifyRampIters);
        a.intensifyMaxWeight = clamp(a.intensifyMaxWeight, 0.0, 10.0);
        a.stallWindow = Math.max(1, a.stallWindow);
        a.stallEps = Math.max(0.0, a.stallEps);
        a.stallBoost = clamp(a.stallBoost, 0.0, 10.0);
        a.alphaDance = Math.max(0.0, a.alphaDance);
        a.gammaDist = Math.max(0.05, a.gammaDist);

        a.nectarMin = Math.max(1e-6, a.nectarMin);
        a.nectarMax = Math.max(a.nectarMin, a.nectarMax);
        a.nectarVisitDecay = clamp(a.nectarVisitDecay, 0.0, 0.95);
        a.nectarRecoverRate = clamp(a.nectarRecoverRate, 0.0, 1.0);

        a.vizEvery = Math.max(1, a.vizEvery);
        a.printEvery = Math.max(1, a.printEvery);
    }
}
