
package experiment;

import viz.VisualizationLogger;

import java.io.*;
import java.util.*;

/**
 * Artistic Honeybee Hive / Ecology-inspired TSP runner.
 *
 * Cities serve dual roles:
 *  - potential hive sites
 *  - flower patches with nectar
 *
 * Core artistic mechanics (all deterministic via --seed):
 *  - Multiple hives, each a stack of grids (layers) of honeycomb cells
 *  - Cells hold: EMPTY / BROOD / FOOD / BEE (occupied)
 *  - Queen has finite lifetime ("social media iterations"); death can collapse a hive (hive death)
 *  - New queens may be produced; spawning probability depends on nectar gradient (prosperity signal)
 *  - Bees must respect hive capacity; waggle dances only happen inside hive and require free space
 *  - Waggle dance is a phase BETWEEN iterations (does not count as an iteration)
 *  - Waggle direction creates angular bias over the map for next foraging choices
 *
 * Visualization contract:
 *  - full NxN matrix logged each snapshot via vizLog.addPheromone(matrix, threshold=0.0)
 *  - best_tour, best_length, avg_length logged each snapshot
 *
 * Bench stdout contract:
 *  - [iter ####] best=... avg=...
 *  - FINAL best length: ...
 *  - FINAL avg length: ...
 */
public class ArtisticHoneybeeHiveTspMain {

    // ------------------------ CLI ------------------------

    static class Args {
        String csv = "cities.csv";
        long seed = 1;
        int iters = 500;

        // Hive ecology
        int initialHives = 1;
        int layersMin = 2;
        int layersMax = 6;
        int gridW = 8;              // honeycomb grid width
        int gridH = 8;              // honeycomb grid height
        double broodInitFrac = 0.20;
        double foodInitFrac = 0.10;

        int queenLifetime = 45;     // "social media iterations"
        int babiesPerIter = 3;      // brood added per iter (if space)
        int broodMatureIters = 6;   // brood -> bee
        double baseQueenChance = 0.02; // baseline queen birth chance (scaled by nectar gradient)

        int waggleSteps = 5;        // between-iteration steps
        int waggleSpaceCells = 18;  // minimum free cells in entrance layer to allow full dance
        double waggleDecayPerStep = 0.02;
        double waggleDepositQ = 1.0;

        // Nectar dynamics
        double nectarDecayOnVisit = 0.03;
        double nectarRecoverRate = 0.01;
        double nectarMin = 0.15;

        // Foraging / tour construction
        double alphaDance = 1.8;    // strength of dance matrix
        double betaNectar = 1.0;    // strength of nectar potential
        double gammaDist = 1.2;     // distance penalty
        double angleBiasStrength = 2.0; // >0 biases toward danced directions
        double hiveDistanceScale = 60.0; // nectar falloff vs distance to hive

        // Compute budget per iter
        int foragersPerHiveCap = 60; // cap to keep runtime bounded

        // Visualization (optional)
        String vizDir = "";
        int vizEvery = 1;
        boolean vizCompress = true;

        static Args parse(String[] argv) {
            Args a = new Args();
            for (int i = 0; i < argv.length; i++) {
                String k = argv[i];
                String v = (i + 1 < argv.length) ? argv[i + 1] : "";
                switch (k) {
                    case "--csv": a.csv = v; i++; break;
                    case "--seed": a.seed = Long.parseLong(v); i++; break;
                    case "--iters": a.iters = Integer.parseInt(v); i++; break;

                    case "--initialHives": a.initialHives = Integer.parseInt(v); i++; break;
                    case "--layersMin": a.layersMin = Integer.parseInt(v); i++; break;
                    case "--layersMax": a.layersMax = Integer.parseInt(v); i++; break;
                    case "--gridW": a.gridW = Integer.parseInt(v); i++; break;
                    case "--gridH": a.gridH = Integer.parseInt(v); i++; break;
                    case "--broodInitFrac": a.broodInitFrac = Double.parseDouble(v); i++; break;
                    case "--foodInitFrac": a.foodInitFrac = Double.parseDouble(v); i++; break;

                    case "--queenLifetime": a.queenLifetime = Integer.parseInt(v); i++; break;
                    case "--babiesPerIter": a.babiesPerIter = Integer.parseInt(v); i++; break;
                    case "--broodMatureIters": a.broodMatureIters = Integer.parseInt(v); i++; break;
                    case "--baseQueenChance": a.baseQueenChance = Double.parseDouble(v); i++; break;

                    case "--waggleSteps": a.waggleSteps = Integer.parseInt(v); i++; break;
                    case "--waggleSpaceCells": a.waggleSpaceCells = Integer.parseInt(v); i++; break;
                    case "--waggleDecayPerStep": a.waggleDecayPerStep = Double.parseDouble(v); i++; break;
                    case "--waggleDepositQ": a.waggleDepositQ = Double.parseDouble(v); i++; break;

                    case "--nectarDecayOnVisit": a.nectarDecayOnVisit = Double.parseDouble(v); i++; break;
                    case "--nectarRecoverRate": a.nectarRecoverRate = Double.parseDouble(v); i++; break;
                    case "--nectarMin": a.nectarMin = Double.parseDouble(v); i++; break;

                    case "--alphaDance": a.alphaDance = Double.parseDouble(v); i++; break;
                    case "--betaNectar": a.betaNectar = Double.parseDouble(v); i++; break;
                    case "--gammaDist": a.gammaDist = Double.parseDouble(v); i++; break;
                    case "--angleBiasStrength": a.angleBiasStrength = Double.parseDouble(v); i++; break;
                    case "--hiveDistanceScale": a.hiveDistanceScale = Double.parseDouble(v); i++; break;

                    case "--foragersPerHiveCap": a.foragersPerHiveCap = Integer.parseInt(v); i++; break;

                    case "--vizDir": a.vizDir = v; i++; break;
                    case "--vizEvery": a.vizEvery = Integer.parseInt(v); i++; break;
                    case "--vizCompress": a.vizCompress = Integer.parseInt(v) != 0; i++; break;

                    default: break;
                }
            }
            if (a.layersMax < a.layersMin) a.layersMax = a.layersMin;
            return a;
        }
    }

    // ------------------------ Data ------------------------

    static class Pt {
        final double x, y;
        Pt(double x, double y) { this.x = x; this.y = y; }
    }

    enum CellKind { EMPTY, BROOD, FOOD, BEE }

    static class Cell {
        CellKind kind = CellKind.EMPTY;
        // for brood: age counter
        int age = 0;
        // for food: quantity (small scalar)
        double food = 0.0;
    }

    static class Hive {
        int hiveCity;                    // which city this hive sits on
        int queenAge = 0;                // increments each iteration
        boolean queenAlive = true;

        int layers;
        int w, h;
        Cell[][][] grid;                 // [layer][y][x]
        int beesAlive = 0;               // occupied bees (in hive)
        int entranceLayer = 0;

        // waggle memory: dominant direction in radians and strength
        double waggleAngle = 0.0;
        double waggleStrength = 0.0;

        // prosperity accumulator used for nectar gradient
        double prosperityEwma = 0.0;

        Hive(int hiveCity, int layers, int w, int h) {
            this.hiveCity = hiveCity;
            this.layers = layers;
            this.w = w;
            this.h = h;
            this.grid = new Cell[layers][h][w];
            for (int L = 0; L < layers; L++) {
                for (int y = 0; y < h; y++) {
                    for (int x = 0; x < w; x++) {
                        grid[L][y][x] = new Cell();
                    }
                }
            }
        }

        int totalCells() { return layers * w * h; }

        int count(CellKind k) {
            int c = 0;
            for (int L = 0; L < layers; L++)
                for (int y = 0; y < h; y++)
                    for (int x = 0; x < w; x++)
                        if (grid[L][y][x].kind == k) c++;
            return c;
        }

        int freeCellsInEntrance() {
            int L = entranceLayer;
            int c = 0;
            for (int y = 0; y < h; y++)
                for (int x = 0; x < w; x++)
                    if (grid[L][y][x].kind == CellKind.EMPTY) c++;
            return c;
        }

        double totalFood() {
            double s = 0;
            for (int L = 0; L < layers; L++)
                for (int y = 0; y < h; y++)
                    for (int x = 0; x < w; x++)
                        if (grid[L][y][x].kind == CellKind.FOOD) s += grid[L][y][x].food;
            return s;
        }
    }

    static class BeeTour {
        int[] tour;
        double length;
        int hiveCity;
        int flowerCity; // dominant flower chosen
        BeeTour(int[] t, double L, int hiveCity, int flowerCity) {
            this.tour = t; this.length = L; this.hiveCity = hiveCity; this.flowerCity = flowerCity;
        }
    }

    // ------------------------ Globals ------------------------

    static Args a;
    static Random rng;

    static List<Pt> cities;
    static double[][] D;

    static double[] baseNectar; // seed-dependent
    static double[] nectar;     // dynamic
    static int[] visits;        // visits per iteration

    static double[][] dance;    // NxN intensity matrix

    static List<Hive> hives = new ArrayList<>();

    static double bestLen = Double.POSITIVE_INFINITY;
    static int[] bestTour = null;
    static double lastAvg = Double.NaN;

    // ------------------------ Main ------------------------

    public static void main(String[] argv) throws Exception {
        a = Args.parse(argv);
        rng = new Random(a.seed);

        cities = readCsv(a.csv);
        int n = cities.size();
        if (n < 3) throw new IllegalArgumentException("Need at least 3 cities; got " + n);

        D = buildDist(cities);
        baseNectar = new double[n];
        nectar = new double[n];
        visits = new int[n];
        dance = new double[n][n];

        initNectar(n);
        initHives(n);

        VisualizationLogger vizLog = null;
        if (a.vizDir != null && !a.vizDir.isEmpty()) {
            vizLog = new VisualizationLogger(a.vizDir, Math.max(1, a.vizEvery), a.vizCompress);
            vizLog.logCities(citiesToArray(cities));
            Map<String, Object> cfg = new LinkedHashMap<>();
            cfg.put("algorithm", "ARTISTIC_BEE_HIVE");
            cfg.put("n", n);
            cfg.put("iters", a.iters);
            cfg.put("seed", a.seed);

            cfg.put("initialHives", a.initialHives);
            cfg.put("layersMin", a.layersMin);
            cfg.put("layersMax", a.layersMax);
            cfg.put("gridW", a.gridW);
            cfg.put("gridH", a.gridH);
            cfg.put("broodInitFrac", a.broodInitFrac);
            cfg.put("foodInitFrac", a.foodInitFrac);

            cfg.put("queenLifetime", a.queenLifetime);
            cfg.put("babiesPerIter", a.babiesPerIter);
            cfg.put("broodMatureIters", a.broodMatureIters);
            cfg.put("baseQueenChance", a.baseQueenChance);

            cfg.put("waggleSteps", a.waggleSteps);
            cfg.put("waggleSpaceCells", a.waggleSpaceCells);
            cfg.put("waggleDecayPerStep", a.waggleDecayPerStep);
            cfg.put("waggleDepositQ", a.waggleDepositQ);

            cfg.put("nectarDecayOnVisit", a.nectarDecayOnVisit);
            cfg.put("nectarRecoverRate", a.nectarRecoverRate);
            cfg.put("nectarMin", a.nectarMin);

            cfg.put("alphaDance", a.alphaDance);
            cfg.put("betaNectar", a.betaNectar);
            cfg.put("gammaDist", a.gammaDist);
            cfg.put("angleBiasStrength", a.angleBiasStrength);
            cfg.put("hiveDistanceScale", a.hiveDistanceScale);

            cfg.put("foragersPerHiveCap", a.foragersPerHiveCap);
            cfg.put("vizEvery", a.vizEvery);
            cfg.put("vizCompress", a.vizCompress);
            vizLog.logConfig(cfg);
        }

        int logEvery = Math.max(1, a.iters / 2);

        for (int it = 1; it <= a.iters; it++) {
            Arrays.fill(visits, 0);

            // --- Ecology update before foraging (brood age, maturation, queen & hive death) ---
            ecologyIterationStep();

            // --- Foraging (build tours) ---
            List<BeeTour> tours = new ArrayList<>();
            for (Hive hive : hives) {
                if (!hive.queenAlive) continue;

                int foragers = Math.min(hive.count(CellKind.BEE), a.foragersPerHiveCap);
                // if no bees, the hive is functionally dead
                if (foragers <= 0) continue;

                for (int b = 0; b < foragers; b++) {
                    BeeTour bt = buildOneBeeTour(hive, n);
                    tours.add(bt);

                    // Update best
                    if (bt.length < bestLen) {
                        bestLen = bt.length;
                        bestTour = Arrays.copyOf(bt.tour, bt.tour.length);
                    }
                }
            }

            // --- Stats ---
            double sum = 0.0;
            for (BeeTour bt : tours) sum += bt.length;
            lastAvg = tours.isEmpty() ? Double.NaN : (sum / tours.size());

            // --- Nectar dynamics driven by visits ---
            updateNectarAfterVisits();

            // --- Waggle phase (between-iteration; affects dance + hive waggle direction) ---
            wagglePhase(tours);

            // --- Bench stdout ---
            if (it == 1 || it % logEvery == 0) {
                System.out.printf("[iter %4d] best=%.4f avg=%.4f%n", it, bestLen, (Double.isNaN(lastAvg) ? 0.0 : lastAvg));
            }

            // --- Viz snapshot ---
            if (vizLog != null) {
                vizLog.startSnapshot(it);
                if (bestTour != null) vizLog.addBestTour(bestTour, bestLen);
                vizLog.addStats(bestLen, (Double.isNaN(lastAvg) ? bestLen : lastAvg));
                // full matrix: set threshold to 0.0 to ensure matrix output
                vizLog.addPheromone(dance, 0.0);
                // optional debug
                vizLog.add("hiveCount", hives.size());
                vizLog.add("aliveHives", countAliveHives());
                vizLog.endSnapshot();
            }
        }

        System.out.printf("FINAL best length: %.6f%n", bestLen);
        System.out.printf("FINAL avg length: %.6f%n", (Double.isNaN(lastAvg) ? bestLen : lastAvg));
        if (bestTour != null) System.out.println("Tour: " + Arrays.toString(bestTour));

        if (vizLog != null) vizLog.close();
    }

    // ------------------------ Ecology ------------------------

    static int countAliveHives() {
        int c = 0;
        for (Hive h : hives) if (h.queenAlive) c++;
        return c;
    }

    static void ecologyIterationStep() {
        // Brood aging & maturation, food consumption, queen aging, hive death, queen spawning
        List<Hive> newHives = new ArrayList<>();

        for (Hive hive : hives) {
            if (!hive.queenAlive) continue;

            // Queen aging and death
            hive.queenAge++;
            if (hive.queenAge >= a.queenLifetime) {
                hive.queenAlive = false; // queen dies
            }

            // Bees consume food (spatially meaningful: consumption pulls from FOOD cells)
            // Each bee consumes small amount; if insufficient, bees die (freeing cells)
            int bees = hive.count(CellKind.BEE);
            double need = 0.01 * bees;
            double have = hive.totalFood();
            if (have < need) {
                // starve: kill a fraction of bees proportional to deficit
                double deficit = Math.max(0.0, need - have);
                double frac = Math.min(1.0, deficit / (need + 1e-9));
                int kill = (int)Math.ceil(frac * bees);
                killBees(hive, kill);
            }
            // consume food from FOOD cells
            consumeFood(hive, Math.min(need, hive.totalFood()));

            // Brood: age -> mature to BEE if space
            matureBrood(hive);

            // Add new brood (babies) if queen alive and there is empty space in deeper layers
            if (hive.queenAlive) {
                for (int k = 0; k < a.babiesPerIter; k++) placeBroodIfSpace(hive);
            }

            // Hive death if queen is dead OR too few bees OR no food left
            if (!hive.queenAlive) {
                // if queen dead, hive can persist briefly if it has enough brood to spawn a new queen this iter,
                // otherwise it collapses.
                boolean saved = attemptEmergencyQueen(hive, newHives);
                if (!saved) collapseHive(hive);
                continue;
            }

            // Queen spawning depends on nectar gradient (prosperity signal)
            // Prosperity is EWMA of food stores + nectar field around hive
            updateProsperitySignal(hive);
            double gradient = hive.prosperityEwma; // roughly 0..1-ish
            double pQueen = clamp01(a.baseQueenChance * (0.3 + 2.0 * gradient));

            if (rng.nextDouble() < pQueen) {
                // spawn a new hive: choose destination biased toward high nectar and away from existing hives
                int newCity = chooseNewHiveCity(hive);
                if (newCity >= 0) {
                    Hive child = createHiveAtCity(newCity);
                    // The departing queen takes some bees (space meaningful: remove BEE cells)
                    int escorts = Math.min(8, hive.count(CellKind.BEE) / 4);
                    transferBeesToNewHive(hive, child, escorts);
                    // also take some food
                    transferFoodToNewHive(hive, child, 0.15);
                    newHives.add(child);
                }
            }

            // If hive has too few bees and no brood, collapse
            if (hive.count(CellKind.BEE) <= 1 && hive.count(CellKind.BROOD) == 0) {
                collapseHive(hive);
            }
        }

        // Add spawned hives
        hives.addAll(newHives);

        // Remove collapsed hives
        // (keep in list but marked by queenAlive=false and empty grid; harmless)
    }

    static void updateProsperitySignal(Hive hive) {
        // sample a few nearby cities' nectar around hive; scale by distance
        int n = nectar.length;
        int hc = hive.hiveCity;
        double sum = 0.0;
        int samples = Math.min(24, n);
        for (int k = 0; k < samples; k++) {
            int j = (int) (hashToUnit01(a.seed, hc * 1315423911L + k * 2654435761L) * n);
            if (j < 0) j = 0;
            if (j >= n) j = n - 1;
            double w = 1.0 / (1.0 + D[hc][j] / Math.max(1e-6, a.hiveDistanceScale));
            sum += w * nectar[j];
        }
        double local = sum / samples;
        double food = hive.totalFood();
        // normalize food modestly to 0..1 range
        double foodNorm = clamp01(food / Math.max(1.0, 0.15 * hive.totalCells()));
        double signal = clamp01(0.55 * local + 0.45 * foodNorm);

        // EWMA
        hive.prosperityEwma = 0.85 * hive.prosperityEwma + 0.15 * signal;
    }

    static boolean attemptEmergencyQueen(Hive hive, List<Hive> newHives) {
        // emergency queen: if plenty of brood and some food, create a new queen hive with probability based on brood density
        int brood = hive.count(CellKind.BROOD);
        int total = hive.totalCells();
        double broodFrac = (total > 0) ? ((double) brood / total) : 0.0;
        double food = hive.totalFood();
        if (broodFrac > 0.18 && food > 0.25) {
            double p = clamp01(0.10 + 0.80 * broodFrac);
            if (rng.nextDouble() < p) {
                int city = hive.hiveCity; // keep same city; new queen "replaces" old
                Hive revived = createHiveAtCity(city);
                // carry over bees
                int escorts = Math.min(12, hive.count(CellKind.BEE));
                transferBeesToNewHive(hive, revived, escorts);
                transferFoodToNewHive(hive, revived, 0.20);
                newHives.add(revived);
                collapseHive(hive);
                return true;
            }
        }
        return false;
    }

    static void collapseHive(Hive hive) {
        hive.queenAlive = false;
        // clear grid (optional but makes state explicit)
        for (int L = 0; L < hive.layers; L++)
            for (int y = 0; y < hive.h; y++)
                for (int x = 0; x < hive.w; x++) {
                    hive.grid[L][y][x].kind = CellKind.EMPTY;
                    hive.grid[L][y][x].age = 0;
                    hive.grid[L][y][x].food = 0.0;
                }
    }

    static void placeBroodIfSpace(Hive hive) {
        // Brood should be placed in deeper layers (spatial meaning): prefer bottom layers
        for (int tries = 0; tries < 24; tries++) {
            int L = hive.layers - 1 - (tries % Math.max(1, hive.layers)); // bottom-up
            int x = rng.nextInt(hive.w);
            int y = rng.nextInt(hive.h);
            Cell c = hive.grid[L][y][x];
            if (c.kind == CellKind.EMPTY) {
                c.kind = CellKind.BROOD;
                c.age = 0;
                return;
            }
        }
    }

    static void matureBrood(Hive hive) {
        for (int L = 0; L < hive.layers; L++) {
            for (int y = 0; y < hive.h; y++) {
                for (int x = 0; x < hive.w; x++) {
                    Cell c = hive.grid[L][y][x];
                    if (c.kind == CellKind.BROOD) {
                        c.age++;
                        if (c.age >= a.broodMatureIters) {
                            // become a bee if possible (occupy entrance or mid layer)
                            c.kind = CellKind.EMPTY;
                            c.age = 0;
                            placeBeeIfSpace(hive);
                        }
                    }
                }
            }
        }
    }

    static void placeBeeIfSpace(Hive hive) {
        // Bees prefer entrance layer and near-entrance layers (spatial meaning)
        int[] layerOrder = buildLayerOrder(hive.layers);
        for (int L : layerOrder) {
            for (int tries = 0; tries < 24; tries++) {
                int x = rng.nextInt(hive.w);
                int y = rng.nextInt(hive.h);
                Cell c = hive.grid[L][y][x];
                if (c.kind == CellKind.EMPTY) {
                    c.kind = CellKind.BEE;
                    hive.beesAlive++;
                    return;
                }
            }
        }
    }

    static int[] buildLayerOrder(int layers) {
        // entrance layer first, then spread outward
        int[] order = new int[layers];
        int idx = 0;
        order[idx++] = 0;
        for (int d = 1; d < layers; d++) order[idx++] = d;
        return order;
    }

    static void killBees(Hive hive, int kill) {
        if (kill <= 0) return;
        for (int L = 0; L < hive.layers && kill > 0; L++) {
            for (int y = 0; y < hive.h && kill > 0; y++) {
                for (int x = 0; x < hive.w && kill > 0; x++) {
                    Cell c = hive.grid[L][y][x];
                    if (c.kind == CellKind.BEE) {
                        c.kind = CellKind.EMPTY;
                        hive.beesAlive = Math.max(0, hive.beesAlive - 1);
                        kill--;
                    }
                }
            }
        }
    }

    static void consumeFood(Hive hive, double amount) {
        if (amount <= 0) return;
        // consume from FOOD cells across layers (prefer entrance)
        for (int L = 0; L < hive.layers && amount > 1e-12; L++) {
            for (int y = 0; y < hive.h && amount > 1e-12; y++) {
                for (int x = 0; x < hive.w && amount > 1e-12; x++) {
                    Cell c = hive.grid[L][y][x];
                    if (c.kind == CellKind.FOOD && c.food > 0) {
                        double take = Math.min(c.food, amount);
                        c.food -= take;
                        amount -= take;
                        if (c.food <= 1e-12) {
                            c.kind = CellKind.EMPTY;
                            c.food = 0.0;
                        }
                    }
                }
            }
        }
    }

    static void transferBeesToNewHive(Hive parent, Hive child, int escorts) {
        if (escorts <= 0) return;
        // remove from parent
        killBees(parent, escorts);
        // add to child
        for (int i = 0; i < escorts; i++) placeBeeIfSpace(child);
    }

    static void transferFoodToNewHive(Hive parent, Hive child, double frac) {
        frac = clamp01(frac);
        double amount = parent.totalFood() * frac;
        if (amount <= 0) return;
        consumeFood(parent, amount);
        // deposit into child's FOOD cells in middle layers
        depositFood(child, amount);
    }

    static void depositFood(Hive hive, double amount) {
        // place in mid layers (spatial meaning)
        for (int tries = 0; tries < hive.totalCells() * 2 && amount > 1e-12; tries++) {
            int L = Math.min(hive.layers - 1, Math.max(0, hive.layers / 2 + (tries % 3) - 1));
            int x = rng.nextInt(hive.w);
            int y = rng.nextInt(hive.h);
            Cell c = hive.grid[L][y][x];
            if (c.kind == CellKind.EMPTY || c.kind == CellKind.FOOD) {
                c.kind = CellKind.FOOD;
                double add = Math.min(0.05, amount);
                c.food += add;
                amount -= add;
            }
        }
    }

    static int chooseNewHiveCity(Hive parent) {
        // Bias toward high nectar and away from existing hives; deterministic candidate scan
        int n = nectar.length;
        int best = -1;
        double bestScore = -1;
        for (int t = 0; t < Math.min(n, 200); t++) {
            int j = (int)(hashToUnit01(a.seed, parent.hiveCity * 1469598103934665603L + t * 1099511628211L) * n);
            if (j < 0) j = 0;
            if (j >= n) j = n - 1;

            double away = 1.0;
            for (Hive h : hives) {
                if (!h.queenAlive) continue;
                away *= (1.0 / (1.0 + Math.exp(-(D[j][h.hiveCity] - 15.0) / 10.0))); // prefer >~15 away
            }
            double score = nectar[j] * away;
            if (score > bestScore) {
                bestScore = score;
                best = j;
            }
        }
        return best;
    }

    static Hive createHiveAtCity(int cityIdx) {
        int layers = a.layersMin + rng.nextInt(Math.max(1, (a.layersMax - a.layersMin + 1)));
        Hive hive = new Hive(cityIdx, layers, a.gridW, a.gridH);

        // initial occupancy: brood in deeper layers, food mid, bees entrance
        int total = hive.totalCells();
        int broodTarget = (int)Math.round(a.broodInitFrac * total);
        int foodTarget = (int)Math.round(a.foodInitFrac * total);
        int beeTarget = Math.max(6, (int)Math.round(0.08 * total)); // modest initial workforce

        // place brood
        for (int i = 0; i < broodTarget; i++) placeBroodIfSpace(hive);

        // place food
        depositFood(hive, Math.max(0.2, 0.02 * foodTarget));

        // place bees
        for (int i = 0; i < beeTarget; i++) placeBeeIfSpace(hive);

        return hive;
    }

    static void initHives(int n) {
        hives.clear();
        // choose initial hive cities uniformly at random (seeded)
        Set<Integer> used = new HashSet<>();
        for (int i = 0; i < a.initialHives; i++) {
            int c;
            int guard = 0;
            do { c = rng.nextInt(n); guard++; } while (used.contains(c) && guard < 10);
            used.add(c);
            hives.add(createHiveAtCity(c));
        }
    }

    // ------------------------ Foraging + Waggle ------------------------

    static BeeTour buildOneBeeTour(Hive hive, int n) {
        int start = hive.hiveCity;

        boolean[] unvis = new boolean[n];
        Arrays.fill(unvis, true);
        unvis[start] = false;
        int unvisCount = n - 1;

        int[] tour = new int[n];
        tour[0] = start;
        int cur = start;

        int flowerChosen = -1;
        double bestFlowerScore = -1;

        for (int step = 1; step < n; step++) {
            int nxt = chooseNextCity(hive, cur, unvis, unvisCount);
            tour[step] = nxt;
            unvis[nxt] = false;
            unvisCount--;

            // record visit for nectar dynamics
            visits[nxt]++;

            // track dominant flower (highest immediate nectar/distance reward)
            double fscore = effectiveNectar(hive, nxt) / (D[cur][nxt] + 1e-6);
            if (fscore > bestFlowerScore) {
                bestFlowerScore = fscore;
                flowerChosen = nxt;
            }

            cur = nxt;
        }

        double L = tourLen(tour);

        return new BeeTour(tour, L, hive.hiveCity, (flowerChosen >= 0 ? flowerChosen : hive.hiveCity));
    }

    static int chooseNextCity(Hive hive, int cur, boolean[] unvis, int unvisCount) {
        // Weighted roulette: dance intensity + nectar + distance + angular bias
        double sum = 0.0;
        double[] w = new double[unvis.length];

        double hx = cities.get(hive.hiveCity).x;
        double hy = cities.get(hive.hiveCity).y;
        double waggleAngle = hive.waggleAngle;
        double waggleStrength = hive.waggleStrength;

        for (int j = 0; j < unvis.length; j++) {
            if (!unvis[j]) continue;

            double d = D[cur][j] + 1e-9;

            // nectar potential depends on distance-to-hive (so hive location matters)
            double nec = effectiveNectar(hive, j);

            // dance intensity matrix (NxN) is the global "communication field"
            double tau = Math.max(1e-12, dance[cur][j]);

            // angular bias: prefers destinations aligned with waggle direction (from hive center)
            double angleBias = 1.0;
            if (waggleStrength > 1e-9) {
                double ax = cities.get(j).x - hx;
                double ay = cities.get(j).y - hy;
                double ang = Math.atan2(ay, ax);
                double diff = angleDiff(ang, waggleAngle);
                // convert to (0..1], sharper when strength is high
                angleBias = Math.exp(-a.angleBiasStrength * waggleStrength * (diff * diff));
            }

            // combine
            double score =
                    Math.pow(tau, a.alphaDance) *
                    Math.pow(nec, a.betaNectar) *
                    Math.pow(1.0 / d, a.gammaDist) *
                    angleBias;

            if (!Double.isFinite(score) || score <= 0) score = 1e-12;

            w[j] = score;
            sum += score;
        }

        // fallback (should not happen)
        if (sum <= 0) {
            for (int j = 0; j < unvis.length; j++) if (unvis[j]) return j;
            return 0;
        }

        double r = rng.nextDouble() * sum;
        double cum = 0.0;
        for (int j = 0; j < w.length; j++) {
            if (!unvis[j]) continue;
            cum += w[j];
            if (cum >= r) return j;
        }

        for (int j = 0; j < unvis.length; j++) if (unvis[j]) return j;
        return 0;
    }

    static void wagglePhase(List<BeeTour> tours) {
        // Decay global dance matrix in waggle steps
        for (int s = 0; s < a.waggleSteps; s++) {
            double decay = 1.0 - a.waggleDecayPerStep;
            for (int i = 0; i < dance.length; i++) {
                for (int j = 0; j < dance.length; j++) {
                    dance[i][j] *= decay;
                }
            }
        }

        // Each hive: only waggle if there is enough space in entrance
        // Waggle direction: compute from hive->dominant flower of best bee of that hive this iter
        Map<Integer, BeeTour> bestByHive = new HashMap<>();
        for (BeeTour bt : tours) {
            BeeTour cur = bestByHive.get(bt.hiveCity);
            if (cur == null || bt.length < cur.length) bestByHive.put(bt.hiveCity, bt);
        }

        for (Hive hive : hives) {
            if (!hive.queenAlive) continue;
            int free = hive.freeCellsInEntrance();
            if (free < a.waggleSpaceCells) {
                // insufficient dance space: damp waggle memory quickly
                hive.waggleStrength *= 0.6;
                continue;
            }

            BeeTour best = bestByHive.get(hive.hiveCity);
            if (best == null) {
                hive.waggleStrength *= 0.8;
                continue;
            }

            // set hive waggle direction toward flowerChosen
            Pt H = cities.get(hive.hiveCity);
            Pt F = cities.get(best.flowerCity);
            double ang = Math.atan2(F.y - H.y, F.x - H.x);

            // strength based on relative quality: better tours -> stronger waggle
            double quality = 1.0 / Math.max(1e-9, best.length);
            // squash into reasonable range using a smooth mapping
            double strength = clamp01(quality * 30.0);

            // update hive memory
            hive.waggleAngle = blendAngle(hive.waggleAngle, ang, 0.55);
            hive.waggleStrength = 0.75 * hive.waggleStrength + 0.25 * strength;

            // deposit dance into global NxN matrix (full matrix is kept; deposit is edge-based)
            double dep = a.waggleDepositQ * (0.2 + 0.8 * hive.waggleStrength);
            int[] tour = best.tour;
            for (int k = 0; k < tour.length; k++) {
                int i = tour[k];
                int j = tour[(k + 1) % tour.length];
                double add = dep / Math.max(1e-9, best.length);
                dance[i][j] += add;
                dance[j][i] += add;
            }

            // spatial meaning: waggle consumes food (energy cost)
            consumeFood(hive, 0.02 + 0.08 * hive.waggleStrength);
        }
    }

    // ------------------------ Nectar ------------------------

    static void initNectar(int n) {
        for (int i = 0; i < n; i++) {
            // seed-dependent "random" in [0.5, 1.5)
            double u = hashToUnit01(a.seed, i * 0x9E3779B97F4A7C15L);
            baseNectar[i] = 0.5 + u;
            nectar[i] = baseNectar[i];
        }
    }

    static double effectiveNectar(Hive hive, int cityIdx) {
        // baseline nectar diminished by distance from hive (but never zero),
        // multiplied by current dynamic nectar.
        double hc = hive.hiveCity;
        double fall = 1.0 / (1.0 + D[(int)hc][cityIdx] / Math.max(1e-6, a.hiveDistanceScale));
        return Math.max(a.nectarMin, nectar[cityIdx] * (0.35 + 0.65 * fall));
    }

    static void updateNectarAfterVisits() {
        for (int i = 0; i < nectar.length; i++) {
            if (visits[i] > 0) {
                double factor = 1.0 - a.nectarDecayOnVisit * Math.min(1.0, visits[i] / 10.0);
                nectar[i] *= factor;
            } else {
                // recover toward base nectar
                nectar[i] += a.nectarRecoverRate * (baseNectar[i] - nectar[i]);
            }
            if (nectar[i] < a.nectarMin) nectar[i] = a.nectarMin;
        }
    }

    // ------------------------ Helpers ------------------------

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

    static double[][] buildDist(List<Pt> pts) {
        int n = pts.size();
        double[][] d = new double[n][n];
        for (int i = 0; i < n; i++) {
            Pt a = pts.get(i);
            for (int j = 0; j < n; j++) {
                Pt b = pts.get(j);
                d[i][j] = Math.hypot(a.x - b.x, a.y - b.y);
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

    static double tourLen(int[] tour) {
        double L = 0;
        for (int i = 0; i < tour.length; i++) {
            int a = tour[i];
            int b = tour[(i + 1) % tour.length];
            L += D[a][b];
        }
        return L;
    }

    static double clamp01(double x) { return x < 0 ? 0 : (x > 1 ? 1 : x); }

    static double angleDiff(double a, double b) {
        double d = a - b;
        while (d > Math.PI) d -= 2 * Math.PI;
        while (d < -Math.PI) d += 2 * Math.PI;
        return Math.abs(d);
    }

    static double blendAngle(double prev, double next, double t) {
        // blend on unit circle
        double x = Math.cos(prev) * (1 - t) + Math.cos(next) * t;
        double y = Math.sin(prev) * (1 - t) + Math.sin(next) * t;
        return Math.atan2(y, x);
    }

    static double hashToUnit01(long seed, long k) {
        long x = seed ^ k;
        x ^= (x >>> 33);
        x *= 0xff51afd7ed558ccdL;
        x ^= (x >>> 33);
        x *= 0xc4ceb9fe1a85ec53L;
        x ^= (x >>> 33);
        // map to [0,1)
        // use unsigned long to double
        double u = (x >>> 11) * (1.0 / (1L << 53));
        if (u < 0) u = -u;
        if (u >= 1.0) u = u - Math.floor(u);
        return u;
    }
}
