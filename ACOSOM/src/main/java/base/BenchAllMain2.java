package base;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.regex.*;
import java.awt.Graphics2D;
import java.awt.geom.Rectangle2D;

import org.jfree.chart.JFreeChart;
import org.jfree.chart.axis.CategoryAxis;
import org.jfree.chart.axis.CategoryLabelPositions;
import org.jfree.chart.plot.CategoryPlot;
import org.jfree.chart.plot.PlotOrientation;
// PDF Imports (OpenPDF/iText)
import com.lowagie.text.Document;
import com.lowagie.text.pdf.PdfContentByte;
import com.lowagie.text.pdf.PdfTemplate;
import com.lowagie.text.pdf.PdfWriter;

import base.BenchAllMain2oldbrokenvisualizer.EpochSeries;
import base.BenchAllMain2oldbrokenvisualizer.IterSeries;
import experiment.AntsHierarchicalSubsetRunner;
import experiment.AntsLandscapeStdPRunner;
import experiment.ArtisticHoneybeeHiveTspMain;
import experiment.ArtisticHoneybeeHiveTspMain_reconceived;
import experiment.ArtisticHoneybeeHiveTspMain_reconceived_v2;
import experiment.ArtisticHoneybeeHiveTspMain_reconceived_v3;
import experiment.HoneybeeTspMain;
import experiment.KnotUntwistTspRunner;
import experiment.RingGridHierSomTspMain;
import experiment.RingHierSomTspMain;
import experiment.SpeciesAntTspMain;
import experimentalbase.HybridAcoSomFieldMain;


public class BenchAllMain2 {

	static final String OUT_DIR = "bench_out";
	static final String CITIES_CSV = "cities.csv";
	public static final int N = 100;
	static final long CITY_SEED = 42;
	static final double SPREAD = 100.0;
	public static final int ITERS = 500;
	static final int ANTS = 80;

	static final Pattern ITER_ANY = Pattern.compile("\\[iter\\s+(\\d+).*?[:=]\\s*([0-9.-]+).*?[:=]\\s*([0-9.-]+)");
	static final Pattern EPOCH_P = Pattern.compile("\\[epoch\\s+(\\d+)\\].*?L~(?:=|\\(01\\)=)([0-9.]+)");
	static final Pattern FINAL1 = Pattern.compile("FINAL best length:\\s*([0-9.]+)");

	static class IterSeries {
		final List<Integer> iter = new ArrayList<>();
		final List<Double> best = new ArrayList<>();
		final List<Double> avg = new ArrayList<>();
		Double finalLength = null;
	}

	static class EpochSeries {
		final List<Integer> epoch = new ArrayList<>();
		final List<Double> val = new ArrayList<>();
		Double finalLength = null;
	}

	public static class Run {
		public final String name;
		final Class<?> clazz;
		final String[] args;
		public final boolean isEpoch;

		public Run(String name, Class<?> clazz, boolean isEpoch, String... args) {
			this.name = name;
			this.clazz = clazz;
			this.args = args;
			this.isEpoch = isEpoch;
		}
	}
	// -------------------- Minimal Experiment Scaffolding --------------------

	public static class ExperimentPlan {
	    // City / problem instance
	    int cityCount = N;
	    long citySeed = CITY_SEED;
	    double spread = SPREAD;

	    // Batch dimensions
	    public List<Long> seeds = List.of(42L);     // runner RNG seeds (not the city seed)
	    public List<Integer> cityCounts = List.of(N);

	    // Alignment
	    // "alignedPoints" = the number of X points you want on the plots across all runners.
	    // Iter runners: set --iters = alignedPoints
	    // Epoch runners: set --epochs / --somEpochs = alignedPoints
	    // Step runners: set --steps = alignedPoints * decodeEvery (or iterEvery)
	    public int alignedPoints = ITERS;

	    // Parallelism
	    public int threads = Math.max(1, Runtime.getRuntime().availableProcessors() - 1);
	}
	public interface ProgressCallback {
	    void onRunFinished(String runName);
	}
	public interface LogSink {
	    void log(String line);
	}
	
	public static List<Run> buildBaseRuns() {
	    List<Run> runs = new ArrayList<>();
		// Hybrid field runner in ACO mode (baseline inside that runner)
        runs.add(new Run("HybridField_ACOmode",
                HybridAcoSomFieldMain.class,
                false,
                "--mode", "aco",
                "--csv", CITIES_CSV,
                "--iters", String.valueOf(ITERS),
                "--ants", String.valueOf(ANTS),
                "--alpha", "1.0", "--beta", "3.0", "--rho", "0.2",
                "--Q", "100.0", "--tau0", "1.0", "--candK", "25",
                "--deposit", "as",
                "--seed", "42"
                ,"--vizDir ","viz_data/haco"
        ));
     // Hybrid field runner in ACO mode (baseline inside that runner)
        runs.add(new Run("HybridField_SOMmode",
                HybridAcoSomFieldMain.class,
                true, // <-- this IS epoch-like behavior (no iter loop)
                "--mode", "som",
                "--csv", CITIES_CSV,
                "--neurons", "800",
                "--somEpochs", "60000",
                "--somLr0", "0.8",
                "--somSigma0", "12.0",
                "--somSigmaMin", "0.7",
                "--seed", "42"
                ,"--vizDir","viz_data/hsom"
        ));

        // Hybrid field runner in hybrid mode
        runs.add(new Run("HybridField",
                HybridAcoSomFieldMain.class,
                false,
                "--mode", "hybrid",
                "--csv", CITIES_CSV,
                "--iters", String.valueOf(ITERS),
                "--ants", String.valueOf(ANTS),
                "--alpha", "1.0", "--beta", "3.0", "--rho", "0.2",
                "--Q", "100.0", "--tau0", "1.0", "--candK", "25",
                "--deposit", "as",
                "--gamma", "0.30", "--somFieldSigma", "6.0",
                "--seed", "42"
                ,"--vizDir ","viz_data/hybrid"
        ));
     // --- Consistent Benchmark Runs ---

     // 1. ACO Baseline (500 Iterations)
     runs.add(new Run("ACO", AcoTspMain.class, false,
             "--csv", CITIES_CSV, "--iters", String.valueOf(ITERS), "--ants", String.valueOf(ANTS),
             "--alpha", "1.0", "--beta", "3.0", "--rho", "0.2", "--candK", "25","--vizDir", "viz_data/aco"));

     // 2. Species Ant (500 Iterations)
     runs.add(new Run("SpeciesAnt",
    	        SpeciesAntTspMain.class,
    	        false,
    	        "--csv", CITIES_CSV,
    	        "--iters", String.valueOf(ITERS),
    	        "--ants", String.valueOf(ANTS),

    	        // Core ACO
    	        "--alpha", "1.0",
    	        "--beta", "2.5",
    	        "--rho", "0.6",

    	        // Max-Min control
    	        "--tau0", "1.0",
    	        "--tauMin", "0.01",
    	        "--tauMax", "1.0",

    	        // Elitist reinforcement
    	        "--qTour", "1.5",
    	        "--eliteWeight", "1.3",

    	        // Restart if stagnating
    	        "--stagnationIters", "70",

    	        // Species behavior
    	        "--candK", "20",          // tighter candidate set
    	        "--bins", "4",           // fewer bins

    	        // Learning
    	        "--prefLr", "0.07",       // slightly slower learning
    	        "--explore0", "2.0",      // lower exploration early
    	        "--exploreMin", "0.5",

    	        // Feature discretization
    	        "--featBins", "6"
    	        ,"--vizDir", "viz_data/species"
    	        
    	));
     // 3. Ants Landscape STDP (20,000 steps / 40 = 500 aligned points)
  // Aligned to cities.csv with D=2
     runs.add(new Run("Ants_Landscape_STDP",
    	        AntsLandscapeStdPRunner.class,
    	        false,

    	        "--csv", CITIES_CSV,
    	        "--steps", "1000",
    	        "--ants", String.valueOf(ANTS),

    	        // Landscape SOM
    	        "--lr", "0.005",
    	        "--sigma", "3.0",
    	        "--initScale", "100.0",

    	        // Pheromone
    	        "--pherEvap", "0.012",   // slightly faster evaporation
    	        "--pherDeposit", "0.15", // slightly stronger deposit
    	        "--pherCap", "2.5",      // tighter cap

    	        // Movement
    	        "--neigh8", "1",
    	        "--exploreEps", "0.1",  // slightly higher epsilon for exploration
    	        "--visitWeight", "0.10", // stronger visit penalty

    	        // STDP Brain
    	        "--hW", "8",
    	        "--hH", "8",
    	        "--hLr", "0.06",         // slightly faster learning
    	        "--stdpAlpha", "0.14",
    	        "--eligDecay", "0.89",   // slight decay increase
    	        "--rewardScale", "1.2",  // scale reward slightly

    	        // Alignment
    	        "--decodeEvery", "2","--vizDir","viz_data/antSTDP"
    	));

     runs.add(new Run("Ants_Hierarchical_Subset",
    	        AntsHierarchicalSubsetRunner.class,
    	        false,
    	        "--csv", CITIES_CSV,
    	        "--steps", "1000",
    	        "--ants", String.valueOf(ANTS),

    	        // Global SOM
    	        "--W", "32",
    	        "--H", "32",
    	        "--lr", "0.05",    // Slightly stronger global learning rate
    	        "--sigma", "3.5",
    	        "--sigmaMin", "1.2",
    	        "--sigmaDecay", "0.9999", // slower decay

    	        // Local SOM
    	        "--lW", "12",
    	        "--lH", "12",

    	        // Sync
    	        "--syncEvery", "20",
    	        "--syncAlphaUp", "0.25",
    	        "--syncAlphaDown", "0.15",

    	        "--globalLrScale", "0.30",
    	        "--initScale", "100.0",

    	        "--iterEvery", "2","--vizDir","viz_data/hierSubset"
    	));
        runs.add(new Run("SOM",
                SomTspMain.class,
                true,
                "--csv", CITIES_CSV,
                "--epochs", "12000",
                "--neurons", "800",
                "--lr0", "0.8",
                "--sigma0", "12.0",
                "--sigmaMin", "0.7",
                "--seed", "42","--vizDir","viz_data/som"
        ));
        runs.add(new Run("RingHierSOM",
        	    RingHierSomTspMain.class,
        	    true,
        	    "--csv", CITIES_CSV,
        	    "--ringNodes", "800",
        	    "--epochs", "12000",
        	    "--lr0", "0.8",
        	    "--lr1", "0.05",
        	    "--sigma0", "12.0",
        	    "--sigmaMin", "0.7",
        	    "--metaIters", "800",
        	    "--candidates", "60",
        	    "--blockMin", "3",
        	    "--blockMax", "40",
        	    "--seed", "42",
        	    "--metaSeed", "123",
        	    "--vizDir", "viz_data/ringHier",
        	    "--label", "Ring Hier SOM"
        	));
        runs.add(new Run("RingGridHierSOM",
        	    RingGridHierSomTspMain.class,
        	    true,
        	    "--csv", CITIES_CSV,
        	    "--ringNodes", "800",
        	    "--epochs", "12000",
        	    "--lr0", "0.8",
        	    "--lr1", "0.05",
        	    "--sigma0", "12.0",
        	    "--sigmaMin", "0.7",
        	    "--gridW", "16",
        	    "--gridH", "16",
        	    "--gridEpochs", "4000",
        	    "--gridLr0", "0.6",
        	    "--gridLr1", "0.05",
        	    "--gridSigma0", "6.0",
        	    "--gridSigmaMin", "0.8",
        	    "--hierRounds", "8",
        	    "--twoOptPasses", "2",
        	    "--vizDir", "viz_data/ringGridHier",
        	    "--label", "Ring+Grid Hier SOM"
        	));
        
     // 6. Knot Untwist (crossing-energy 2-opt)
        runs.add(new Run("KnotUntwist",
                KnotUntwistTspRunner.class,
                false,
                "--csv", CITIES_CSV,
                "--iters", String.valueOf(ITERS),

                // optional: keep bench arg style consistent
                "--ants", String.valueOf(ANTS),

                // knot/tsp params
                "--movesPerIter", "2400",
                "--lambdaCross", "0.25",
                "--preferUncross", "1",

                "--seed", "42",
                "--vizDir", "viz_data/knot"
        ));
     // 2b. Honeybee ABC (500 Iterations)
        runs.add(new Run("HoneybeeABC",
                HoneybeeTspMain.class,
                false,
                "--csv", CITIES_CSV,
                "--iters", String.valueOf(ITERS),
                "--bees", String.valueOf(ANTS),          // reuse ANTS as colony size baseline
                "--limit", "60",
                "--neighborSwaps", "1",
                "--intensityEvap", "0.20",
                "--intensityQ", "1.0",
                "--intensityMax", "5.0",
                "--vizDir", "viz_data/bee",
                "--vizEvery", "1",
                "--vizCompress", "true"
        ));
        runs.add(new Run("ArtisticBeeHive",
                ArtisticHoneybeeHiveTspMain.class,
                false,
                "--csv", CITIES_CSV,
                "--iters", String.valueOf(ITERS),
                "--seed", "42",
                "--vizDir", "viz_data/artBee",
                "--vizEvery", "2",
                "--vizCompress", "2",
                "--foragingSteps" ,"12",
                "--waggleDepositQ" ,"12.0",
                "--waggleDecayPerStep" ,"0.01",
                "--nectarDecayOnVisit" ,"0.14",
                "--nectarRecoverRate" ,"0.06",
                "--local2OptIters" ,"0"
                ,"--danceIterDecay" ,"0.4"
                		, "--danceClearEvery","25"
                		,"--completionGreedyK", "4"
                		,"--alphaDance" ,"1.5"
                		,"--gammaDist", "0.7"
        ));
        runs.add(new Run("ArtisticBeeHivereconcved",
        		ArtisticHoneybeeHiveTspMain_reconceived.class,
                false,
                "--csv", CITIES_CSV,
                "--iters", String.valueOf(ITERS),
                "--seed", "42",
                "--vizDir", "viz_data/artBeere"
                ,"--hives", "3"
                ,"--beesPerHive","70"
                ,"--onlookersPerHive", "40"
                ,"--scoutLimit","80"
                ,"--neighborOps","2"
                ,"--danceEvap","0.18"
                ,"--waggleDepositQ","4"
                ,"--waggleTopK","6"
                ,"--alphaDance","1.4"
                ,"--gammaDist","1.05"
                ,"--nectarVisitDecay","0.06"
                ,"--nectarRecoverRate","0.04"
                ,"--nectarBonusWeight","0.06"
                ,"--vizEvery","1"
                ,"--vizPherThreshold","0.0"
                ,"--printEvery","5"
                ,"--queenLifetime","70"
                ,"--maxHives","8"
                ,"--acceptWorseProb","0.005"
        ));
        runs.add(new Run("ArtisticBeeHivereconceived_v2",
                ArtisticHoneybeeHiveTspMain_reconceived_v2.class,
                false,
                "--csv", CITIES_CSV,
                "--iters", String.valueOf(ITERS),
                "--seed", "42",
                "--vizDir", "viz_data/artBeerev2",

                "--hives", "3",
                "--beesPerHive", "70",
                "--onlookersPerHive", "40",
                "--scoutLimit", "80",
                "--neighborOps", "3",

                "--danceEvap", "0.18",
                "--waggleDepositQ", "6",
                "--waggleTopK", "8",
                "--alphaDance", "1.9",
                "--gammaDist", "1.00",

                // ---- NEW WAGGLE HEURISTICS ----
                "--momentumAlpha", "0.88",
                "--momentumWeight", "1.15",

                "--entropyEwma", "0.12",
                "--entropyWeight", "0.60",

                "--nectarMidWeight", "0.55",

                // ---- Nectar ecology ----
                "--nectarVisitDecay", "0.06",
                "--nectarRecoverRate", "0.04",
                "--nectarBonusWeight", "0.06",

                "--vizEvery", "1",
                "--vizPherThreshold", "0.0",
                "--printEvery", "5",

                "--queenLifetime", "70",
                "--maxHives", "8",
                "--acceptWorseProb", "0.005"
        ));
        
        runs.add(new Run("ArtisticBeeHivereconceived_v3_intensifyExploreSafe",
                ArtisticHoneybeeHiveTspMain_reconceived_v3.class,
                false,
                "--csv", CITIES_CSV,
                "--iters", String.valueOf(ITERS),
                "--seed", "42",
                "--vizDir", "viz_data/artBeerev3_int_safe",

                "--hives", "4",
                "--beesPerHive", "60",
                "--onlookersPerHive", "60",
                "--scoutLimit", "55",
                "--neighborOps", "4",

                "--danceEvap", "0.22",
                "--waggleDepositQ", "6",
                "--waggleTopK", "10",
                "--alphaDance", "2.1",
                "--gammaDist", "0.90",

                // ---- NEW WAGGLE HEURISTICS ----
                "--momentumAlpha", "0.86",
                "--momentumWeight", "1.10",

                "--entropyEwma", "0.15",
                "--entropyWeight", "0.85",

                "--nectarMidWeight", "0.65",

                // ---- NEW INTENSIFICATION ----
                "--intensifyStartIter", "220",
                "--intensifyRampIters", "650",
                "--intensifyMaxWeight", "1.6",
                "--stallWindow", "80",
                "--stallEps", "1e-6",
                "--stallBoost", "0.8",

                // ---- Nectar ecology ----
                "--nectarVisitDecay", "0.07",
                "--nectarRecoverRate", "0.05",
                "--nectarBonusWeight", "0.07",

                "--vizEvery", "1",
                "--vizPherThreshold", "0.0",
                "--printEvery", "5",

                "--queenLifetime", "70",
                "--maxHives", "8",
                "--acceptWorseProb", "0.007"
        ));
	    return runs;
	}
	
	public static List<Run> expandRunsForPlan(List<Run> baseRuns, ExperimentPlan plan) throws IOException {
	    List<Run> expanded = new ArrayList<>();

	    for (int cityCount : plan.cityCounts) {
	        Path csv = ensureCitiesCsvVariant(cityCount, plan.citySeed, plan.spread);

	        for (long seed : plan.seeds) {
	            for (Run r : baseRuns) {
	                String newName = r.name + "_n" + cityCount + "_seed" + seed;

	                String[] a = r.args;

	                // Force csv
	                a = setOrReplaceArg(a, "--csv", csv.toString());

	                // Force seed (only if runner uses --seed or if you want to append it always)
	                // I recommend: set if present, else append (so all runners become seedable consistently)
	                a = setOrAppendArg(a, "--seed", String.valueOf(seed));

	                // Alignment rules (minimal, mechanical)
	                a = applyAlignment(a, plan.alignedPoints);

	                expanded.add(new Run(newName, r.clazz, r.isEpoch, a));
	            }
	        }
	    }

	    return expanded;
	}
	public static List<Run> expandRunsForPlanSchema(List<RunnerSchema> baseRuns, ExperimentPlan plan) throws IOException {
	    List<Run> expanded = new ArrayList<>();

	    for (int cityCount : plan.cityCounts) {
	        Path csv = ensureCitiesCsvVariant(cityCount, plan.citySeed, plan.spread);

	        for (long seed : plan.seeds) {
	            for (RunnerSchema r : baseRuns) {
	                String newName = r.displayName() + "_n" + cityCount + "_seed" + seed;

	                String[] a = r.defaultArgs();

	                // Force csv
	                a = setOrReplaceArg(a, "--csv", csv.toString());

	                // Force seed (only if runner uses --seed or if you want to append it always)
	                // I recommend: set if present, else append (so all runners become seedable consistently)
	                a = setOrAppendArg(a, "--seed", String.valueOf(seed));

	                // Alignment rules (minimal, mechanical)
	                a = applyAlignment(a, plan.alignedPoints);

	                expanded.add(new Run(newName, r.getClass(), r.isEpoch(), a));
	            }
	        }
	    }

	    return expanded;
	}
	/** Writes/returns a unique cities CSV per (n, citySeed, spread). */
	static Path ensureCitiesCsvVariant(int n, long citySeed, double spread) throws IOException {
	    String fname = "cities_n" + n + "_seed" + citySeed + "_spread" + ((int)spread) + ".csv";
	    Path p = Paths.get(fname);
	    ensureCitiesCsv(p, n, citySeed, spread);
	    return p;
	}
	static void ensureCitiesCsv(Path path, int n, long seed, double spread) throws IOException {
		if (Files.exists(path)) {
			System.out.println("Using existing " + path.toAbsolutePath());
			return;
		}
		Random r = new Random(seed);
		try (BufferedWriter bw = Files.newBufferedWriter(path, StandardCharsets.UTF_8)) {
			bw.write("x,y\n");
			for (int i = 0; i < n; i++) {
				double x = r.nextDouble() * spread;
				double y = r.nextDouble() * spread;
				bw.write(x + "," + y + "\n");
			}
		}
		System.out.println("Generated " + path.toAbsolutePath() + " n=" + n + " seed=" + seed);
	}
	/** Apply simple alignment to args so all runners produce comparable-length series. */
	static String[] applyAlignment(String[] args, int alignedPoints) {
	    // Iteration-based runners
	    if (hasArg(args, "--iters")) {
	        args = setOrReplaceArg(args, "--iters", String.valueOf(alignedPoints));
	    }

	    // Epoch-based runners
	    if (hasArg(args, "--epochs")) {
	        args = setOrReplaceArg(args, "--epochs", String.valueOf(alignedPoints));
	    }
	    if (hasArg(args, "--somEpochs")) {
	        args = setOrReplaceArg(args, "--somEpochs", String.valueOf(alignedPoints));
	    }
	    if (hasArg(args, "--gridEpochs")) {
	        // Keep relative shape: scale grid epochs proportionally or pin to alignedPoints.
	        // Minimal: pin to alignedPoints/3 with a floor (you can tune later).
	        int grid = Math.max(1, alignedPoints / 3);
	        args = setOrReplaceArg(args, "--gridEpochs", String.valueOf(grid));
	    }

	    // Step-based runners (AntsLandscapeStdPRunner / AntsHierarchicalSubsetRunner)
	    // Your pattern: alignedPoints = steps / decodeEvery (or iterEvery).
	    if (hasArg(args, "--steps")) {
	        int stride = 1;
	        if (hasArg(args, "--decodeEvery")) stride = getIntArg(args, "--decodeEvery", 1);
	        else if (hasArg(args, "--iterEvery")) stride = getIntArg(args, "--iterEvery", 1);
	        else if (hasArg(args, "--syncEvery")) stride = getIntArg(args, "--syncEvery", 1);

	        int steps = alignedPoints * Math.max(1, stride);
	        args = setOrReplaceArg(args, "--steps", String.valueOf(steps));
	    }

	    return args;
	}

	static boolean hasArg(String[] args, String key) {
	    for (int i = 0; i < args.length; i++) {
	        if (key.equals(args[i])) return true;
	    }
	    return false;
	}

	static int getIntArg(String[] args, String key, int def) {
	    for (int i = 0; i < args.length - 1; i++) {
	        if (key.equals(args[i])) {
	            try { return Integer.parseInt(args[i + 1].trim()); }
	            catch (Exception ignored) { return def; }
	        }
	    }
	    return def;
	}

	/** Replace key's value if present; otherwise leave args unchanged. */
	static String[] setOrReplaceArg(String[] args, String key, String value) {
	    String[] out = Arrays.copyOf(args, args.length);
	    for (int i = 0; i < out.length - 1; i++) {
	        if (key.equals(out[i])) {
	            out[i + 1] = value;
	            return out;
	        }
	    }
	    return out;
	}

	/** Replace if present; otherwise append key/value. */
	static String[] setOrAppendArg(String[] args, String key, String value) {
	    for (int i = 0; i < args.length - 1; i++) {
	        if (key.equals(args[i])) {
	            String[] out = Arrays.copyOf(args, args.length);
	            out[i + 1] = value;
	            return out;
	        }
	    }
	    String[] out = Arrays.copyOf(args, args.length + 2);
	    out[out.length - 2] = key;
	    out[out.length - 1] = value;
	    return out;
	}
	static String buildHtml(Map<String, IterSeries> iter, Map<String, EpochSeries> epoch, Map<String, Double> finals) {

		StringBuilder js = new StringBuilder();

// 1. Serialize Iteration Data (ACO, SpeciesAnt, etc.)
		js.append("const iterSeries = {};\n");
		for (var e : iter.entrySet()) {
			IterSeries s = e.getValue();
			js.append(String.format(Locale.US, "iterSeries[%s] = { x: %s, best: %s, avg: %s };\n", jsStr(e.getKey()),
					jsIntArray(s.iter), jsDoubleArray(s.best), jsDoubleArray(s.avg)));
		}

// 2. Serialize Epoch/SOM Data
		js.append("const epochSeries = {};\n");
		for (var e : epoch.entrySet()) {
			EpochSeries s = e.getValue();
			js.append(String.format(Locale.US, "epochSeries[%s] = { x: %s, y: %s };\n", jsStr(e.getKey()),
					jsIntArray(s.epoch), jsDoubleArray(s.val)));
		}

// 3. Serialize Finals Data with fixed Locale to prevent comma-decimal syntax errors
		js.append("const finals = {\n");
		int c = 0;
		for (var e : finals.entrySet()) {
			if (c++ > 0)
				js.append(",\n");
			js.append(String.format(Locale.US, "  %s: %.6f", jsStr(e.getKey()), e.getValue()));
		}
		js.append("\n};\n");

		return """
				<!doctype html>
				<html>
				<head>
				<meta charset="utf-8"/>
				<title>TSP Benchmark Plots</title>
				<style>
				body { font-family: 'Segoe UI', Tahoma, Geneva, Verdana, sans-serif; margin: 20px; background: #f4f7f6; color: #333; }
				.grid { display: grid; grid-template-columns: 1fr; gap: 30px; }
				.chart-container { background: white; padding: 20px; border-radius: 12px; box-shadow: 0 4px 15px rgba(0,0,0,0.08); }
				canvas { width: 100% !important; max-height: 500px; }
				h2 { border-bottom: 2px solid #ddd; padding-bottom: 10px; }
				.note { margin-bottom: 20px; font-style: italic; color: #666; }
				</style>
				</head>
				<body>
				<h2>TSP Benchmark Results</h2>
				<div class="note">
				Note: The Final Comparison chart uses a <b>Logarithmic Scale</b> to show both large tour lengths and small quality metrics simultaneously.
				</div>

				<div class="grid">
				<div class="chart-container"><canvas id="bestChart"></canvas></div>
				<div class="chart-container"><canvas id="avgChart"></canvas></div>
				<div class="chart-container"><canvas id="somChart"></canvas></div>
				<div class="chart-container"><canvas id="finalChart"></canvas></div>
				</div>

				<script src="https://cdn.jsdelivr.net/npm/chart.js"></script>
				<script>
				"""
				+ js + """

						// Helper to build datasets for line charts
						const makeDatasets = (dataMap, yKey, labelSuffix) => Object.keys(dataMap).map(name => ({
						label: name + " " + labelSuffix,
						data: dataMap[name].x.map((x, i) => ({ x, y: dataMap[name][yKey][i] })),
						borderWidth: 2,
						pointRadius: 0,
						tension: 0.1
						}));

						// --- Best vs Iter ---
						new Chart(document.getElementById("bestChart"), {
						type: "line",
						data: { datasets: makeDatasets(iterSeries, 'best', 'best') },
						options: {
						scales: { x: { type: "linear", title: { display: true, text: "Iteration" } },
						      y: { title: { display: true, text: "Tour Length / Value" } } },
						plugins: { title: { display: true, text: "Best value vs iteration" } }
						}
						});

						// --- Avg vs Iter ---
						new Chart(document.getElementById("avgChart"), {
						type: "line",
						data: { datasets: makeDatasets(iterSeries, 'avg', 'avg') },
						options: {
						scales: { x: { type: "linear", title: { display: true, text: "Iteration" } },
						      y: { title: { display: true, text: "Tour Length / Value" } } },
						plugins: { title: { display: true, text: "Average value vs iteration" } }
						}
						});

						// --- SOM Traces ---
						const somDatasets = Object.keys(epochSeries).map(name => ({
						label: name + " L~",
						data: epochSeries[name].x.map((x, i) => ({ x, y: epochSeries[name].y[i] })),
						borderWidth: 2,
						pointRadius: 0,
						tension: 0.1
						}));

						new Chart(document.getElementById("somChart"), {
						type: "line",
						data: { datasets: somDatasets },
						options: {
						scales: { x: { type: "linear", title: { display: true, text: "Epoch" } },
						      y: { title: { display: true, text: "Approx length (normalized)" } } },
						plugins: { title: { display: true, text: "SOM training traces" } }
						}
						});

						// --- Final Comparison (The logic you liked) ---
						const finalLabels = Object.keys(finals);
						const finalValues = finalLabels.map(k => finals[k]);

						new Chart(document.getElementById("finalChart"), {
						type: "bar",
						data: {
						labels: finalLabels,
						datasets: [{
						label: "Final Outcome",
						data: finalValues,
						backgroundColor: 'rgba(54, 162, 235, 0.7)',
						borderColor: 'rgba(54, 162, 235, 1)',
						borderWidth: 1
						}]
						},
						options: {
						plugins: {
						title: { display: true, text: "Final Value Comparison (Log Scale)" },
						tooltip: { callbacks: { label: (ctx) => "Value: " + ctx.raw.toFixed(4) } }
						},
						scales: {
						y: {
						    type: 'logarithmic',
						    title: { display: true, text: "Value (Logarithmic)" },
						    min: 0.1
						}
						}
						}
						});
						</script>
						</body>
						</html>
						""";
	}
	static void generatePDF(Path path, Map<String, IterSeries> iter, Map<String, EpochSeries> epoch, Map<String, Double> finals) throws Exception {
	    com.lowagie.text.Document document = new com.lowagie.text.Document(com.lowagie.text.PageSize.A4);
	    com.lowagie.text.pdf.PdfWriter.getInstance(document, Files.newOutputStream(path));
	    document.open();

	    com.lowagie.text.Font titleFont = new com.lowagie.text.Font(com.lowagie.text.Font.HELVETICA, 18, com.lowagie.text.Font.BOLD);
	    com.lowagie.text.Font headerFont = new com.lowagie.text.Font(com.lowagie.text.Font.HELVETICA, 14, com.lowagie.text.Font.ITALIC);

	    document.add(new com.lowagie.text.Paragraph("TSP Benchmark Analysis Report", titleFont));
	    document.add(new com.lowagie.text.Paragraph("Generated on: " + new Date().toString()));
	    document.add(new com.lowagie.text.Paragraph(" "));

	    // --- Section 1: Individual Runner Plots ---
	    for (var entry : iter.entrySet()) {
	        String runnerName = entry.getKey();
	        IterSeries s = entry.getValue();
	        org.jfree.data.xy.XYSeriesCollection dataset = new org.jfree.data.xy.XYSeriesCollection();
	        org.jfree.data.xy.XYSeries bestSeries = new org.jfree.data.xy.XYSeries("Best Tour");
	        org.jfree.data.xy.XYSeries avgSeries = new org.jfree.data.xy.XYSeries("Average Tour");

	        for (int i = 0; i < s.iter.size(); i++) {
	            bestSeries.add(s.iter.get(i), s.best.get(i));
	            avgSeries.add(s.iter.get(i), s.avg.get(i));
	        }
	        dataset.addSeries(bestSeries);
	        dataset.addSeries(avgSeries);

	        org.jfree.chart.JFreeChart chart = org.jfree.chart.ChartFactory.createXYLineChart(
	            "Progress: " + runnerName, "Iteration", "Tour Length", dataset,
	            PlotOrientation.VERTICAL, true, true, false
	        );
	        document.add(chartToImage(chart, 500, 320));
	        document.newPage();
	    }

	    // --- Section 2: SOM Training Traces ---
	    if (!epoch.isEmpty()) {
	        document.add(new com.lowagie.text.Paragraph("Section 2: SOM Training Traces", headerFont));
	        org.jfree.data.xy.XYSeriesCollection somDataset = new org.jfree.data.xy.XYSeriesCollection();
	        for (var entry : epoch.entrySet()) {
	            org.jfree.data.xy.XYSeries series = new org.jfree.data.xy.XYSeries(entry.getKey());
	            for (int i = 0; i < entry.getValue().epoch.size(); i++) {
	                series.add(entry.getValue().epoch.get(i), entry.getValue().val.get(i));
	            }
	            somDataset.addSeries(series);
	        }
	        org.jfree.chart.JFreeChart somChart = org.jfree.chart.ChartFactory.createXYLineChart("SOM Convergence", "Epoch", "Approx Length", somDataset);
	        document.add(chartToImage(somChart, 500, 350));
	        document.newPage();
	    }

	    // --- Section 3: Final Comparison (FIXED LABELS) ---
	    document.add(new com.lowagie.text.Paragraph("Section 3: Final Performance Comparison", headerFont));
	    document.add(new com.lowagie.text.Paragraph("Comparison of final best tour lengths (Linear Scale)."));
	    document.add(new com.lowagie.text.Paragraph(" "));

	    org.jfree.data.category.DefaultCategoryDataset barDataset = new org.jfree.data.category.DefaultCategoryDataset();
	    for (var entry : finals.entrySet()) {
	        barDataset.addValue(entry.getValue(), "Distance", entry.getKey());
	    }

	    org.jfree.chart.JFreeChart barChart = org.jfree.chart.ChartFactory.createBarChart(
	        "Final Best Tour Comparison", "Algorithm", "Tour Distance", barDataset,
	        PlotOrientation.VERTICAL, false, true, false
	    );

	    // --- FIX: Rotate X-Axis Labels ---
	    CategoryPlot plot = barChart.getCategoryPlot();
	    CategoryAxis domainAxis = plot.getDomainAxis();
	    // Slant labels 45 degrees upward to prevent cutting off
	    domainAxis.setCategoryLabelPositions(CategoryLabelPositions.UP_45); 
	    
	    // Optional: Add some padding so the labels have room to breathe
	    domainAxis.setLowerMargin(0.02);
	    domainAxis.setUpperMargin(0.02);

	    // Increase image height to 450 to accommodate slanted labels
	    document.add(chartToImage(barChart, 500, 450)); 

	    document.close();
	}
	public static Path runBatch(List<Run> runs, ExperimentPlan plan, Path outDir,
            ProgressCallback progress,
            LogSink log) throws Exception {

Files.createDirectories(outDir);

// parallelism from plan
int threads = Math.max(1, plan.threads);
ExecutorService pool = Executors.newFixedThreadPool(threads);

List<Future<RunResult>> futures = new ArrayList<>();
for (Run r : runs) {
futures.add(pool.submit(() -> {
if (log != null) log.log("\n=== RUN (parallel): " + r.name + " ===\n");

PreparedRun pr = prepareRun(r);
String output = runMainCapturingStdoutInNewJvm(r.clazz, pr.args);

RunResult rr;
if (!r.isEpoch) {
IterSeries s = parseIter(output);
rr = new RunResult(pr, output, s, null);
} else {
EpochSeries s = parseEpoch(output);
rr = new RunResult(pr, output, null, s);
}

if (progress != null) progress.onRunFinished(r.name);
return rr;
}));
}

pool.shutdown();

List<PreparedRun> produced = new ArrayList<>();


Map<String, IterSeries> iterData = new LinkedHashMap<>();
Map<String, EpochSeries> epochData = new LinkedHashMap<>();
Map<String, Double> finals = new LinkedHashMap<>();

for (Future<RunResult> f : futures) {
RunResult rr = f.get();
produced.add(rr.prepared);
if (rr.iterSeries != null) {
iterData.put(rr.prepared.run.name, rr.iterSeries);
if (rr.iterSeries.finalLength != null) finals.put(rr.prepared.run.name, rr.iterSeries.finalLength);
} else if (rr.epochSeries != null) {
epochData.put(rr.prepared.run.name, rr.epochSeries);
if (rr.epochSeries.finalLength != null) finals.put(rr.prepared.run.name, rr.epochSeries.finalLength);
}
}

Path plots = outDir.resolve("plots.html");
Files.writeString(plots, buildHtml(iterData, epochData, finals), StandardCharsets.UTF_8);

Path pdf = outDir.resolve("report.pdf");
generatePDF(pdf, iterData, epochData, finals);

if (log != null) log.log("PDF Report generated: " + pdf.toAbsolutePath() + "\n");

// Update viz_data/index.json so ACO_Visualizer.html can discover newly stamped runs
writeOrMergeIndexJson(Paths.get("viz_data", "index.json"), produced);

return plots;
}
	static IterSeries parseIter(String text) {
		IterSeries s = new IterSeries();
		for (String line : text.split("\\R")) {
			Matcher m = ITER_ANY.matcher(line);
			if (m.find()) {
				s.iter.add(Integer.parseInt(m.group(1)));
				s.best.add(Double.parseDouble(m.group(2)));
				s.avg.add(Double.parseDouble(m.group(3)));
			}

			// Always try to update finalLength if a better match appears
			s.finalLength = pickFinal(line, s.finalLength);
		}
		return s;
	}

	static EpochSeries parseEpoch(String text) {
		EpochSeries s = new EpochSeries();
		for (String line : text.split("\\R")) {
			Matcher m = EPOCH_P.matcher(line);
			if (m.find()) {
				s.epoch.add(Integer.parseInt(m.group(1)));
				s.val.add(Double.parseDouble(m.group(2)));
			}
			s.finalLength = pickFinal(line, s.finalLength);
		}
		return s;
	}
	
	// Updated pickFinal to catch the "[final] best=..." format as a backup
	static Double pickFinal(String line, Double current) {
		Matcher a = FINAL1.matcher(line);
		if (a.find())
			return Double.parseDouble(a.group(1));

		// Backup check for standard [final] tags
		if (line.contains("[final]")) {
			Matcher m = Pattern.compile("best=([0-9.]+)").matcher(line);
			if (m.find())
				return Double.parseDouble(m.group(1));
		}
		return current;
	}
	// ------------ Write CSVs ------------

	static void writeIterCsv(Path path, IterSeries s) throws IOException {
		try (BufferedWriter bw = Files.newBufferedWriter(path, StandardCharsets.UTF_8)) {
			bw.write("iter,best,avg\n");
			for (int i = 0; i < s.iter.size(); i++) {
				bw.write(s.iter.get(i) + "," + s.best.get(i) + "," + s.avg.get(i) + "\n");
			}
		}
	}

	static void writeEpochCsv(Path path, EpochSeries s) throws IOException {
		try (BufferedWriter bw = Files.newBufferedWriter(path, StandardCharsets.UTF_8)) {
			bw.write("epoch,value\n");
			for (int i = 0; i < s.epoch.size(); i++) {
				bw.write(s.epoch.get(i) + "," + s.val.get(i) + "\n");
			}
		}
	}
	public static void main(String[] args) throws Exception {
	    Path out = Paths.get(OUT_DIR);
	    Files.createDirectories(out);

	    // Optional: keep this if you still want the legacy fixed cities.csv available
	    ensureCitiesCsv(Paths.get(CITIES_CSV), N, CITY_SEED, SPREAD);

	    ExperimentPlan plan = new ExperimentPlan();
	    plan.seeds = List.of(42L);
	    plan.cityCounts = List.of(N);
	    plan.alignedPoints = ITERS;
	    // plan.threads = ... (optional)

	    List<Run> base = buildBaseRuns();
	    List<Run> expanded = expandRunsForPlan(base, plan);

	    runBatch(expanded, plan, out,
	            (name) -> System.out.println("Finished: " + name),
	            (s) -> System.out.print(s));
	}
	


		static class PreparedRun {
	    final Run run;
	    final String[] args;
	    final String vizDir;    // full path (e.g., viz_data/RunName_20260302_231953)
	    final String id;        // basename of vizDir (used by visualizer index.json)
	    final String label;     // human label shown in UI

	    PreparedRun(Run run, String[] args, String vizDir, String id, String label) {
	        this.run = run;
	        this.args = args;
	        this.vizDir = vizDir;
	        this.id = id;
	        this.label = label;
	    }
	}

	static class RunResult {
	    final PreparedRun prepared;
	    final String output;
	    final IterSeries iterSeries;
	    final EpochSeries epochSeries;

	    RunResult(PreparedRun prepared, String output, IterSeries it, EpochSeries ep) {
	        this.prepared = prepared;
	        this.output = output;
	        this.iterSeries = it;
	        this.epochSeries = ep;
	    }
	}

static String runMainCapturingStdoutInNewJvm(Class<?> clazz, String[] args) throws Exception {
	    String javaBin = Paths.get(System.getProperty("java.home"), "bin", "java").toString();
	    String classpath = System.getProperty("java.class.path");

	    List<String> cmd = new ArrayList<>();
	    cmd.add(javaBin);
	    cmd.add("-cp");
	    cmd.add(classpath);
	    cmd.add(clazz.getName());
	    cmd.addAll(Arrays.asList(args));

	    ProcessBuilder pb = new ProcessBuilder(cmd);
	    pb.redirectErrorStream(true); // merge stderr into stdout
	    Process p = pb.start();

	    ByteArrayOutputStream baos = new ByteArrayOutputStream();
	    try (InputStream is = p.getInputStream()) {
	        is.transferTo(baos);
	    }

	    // Optional: timeout guard (avoid deadlocks / infinite loops)
	    boolean finished = p.waitFor(60, TimeUnit.MINUTES);
	    if (!finished) {
	        p.destroyForcibly();
	        throw new RuntimeException("Run timed out: " + clazz.getName());
	    }
	    int code = p.exitValue();
	    String out = baos.toString(StandardCharsets.UTF_8);

	    if (code != 0) {
	        // keep stdout for debugging
	        throw new RuntimeException("Run failed (exit=" + code + "): " + clazz.getName() + "\n" + out);
	    }
	    return out;
	}

		static PreparedRun prepareRun(Run r) throws IOException {
	    // Ensure each runner writes to its own viz directory to avoid file collisions.
	    // Index.json will use the folder basename as the "id".
	    String safe = sanitizeForPath(r.name);

	    String stamp = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss").format(LocalDateTime.now());
	    String vizDir = Paths.get("viz_data", safe + "_" + stamp).toString();

	    List<String> out = new ArrayList<>(Arrays.asList(r.args));
	    int idx = out.indexOf("--vizDir");
	    if (idx >= 0 && idx + 1 < out.size()) {
	        out.set(idx + 1, vizDir);
	    } else {
	        out.add("--vizDir");
	        out.add(vizDir);
	    }

	    Files.createDirectories(Paths.get(vizDir));

	    String id = Paths.get(vizDir).getFileName().toString();
	    String label = buildDisplayLabel(r, out.toArray(new String[0]), id);

	    return new PreparedRun(r, out.toArray(new String[0]), vizDir, id, label);
	}

		static String sanitizeForPath(String s) {
		    return s.replaceAll("[^a-zA-Z0-9._-]+", "_");
		}
		
	static String buildDisplayLabel(Run r, String[] args, String id) {
	    // Prefer explicit --label if present
	    String explicit = getStringArg(args, "--label", null);
	    String base = (explicit != null && !explicit.isBlank()) ? explicit : r.name;

	    // If r.name has batch suffixes (_n###_seed###), surface them in label
	    Integer n = null;
	    Long seed = null;
	    Matcher mN = Pattern.compile("_n(\\d+)").matcher(r.name);
	    if (mN.find()) n = Integer.parseInt(mN.group(1));
	    Matcher mS = Pattern.compile("_seed(\\d+)").matcher(r.name);
	    if (mS.find()) seed = Long.parseLong(mS.group(1));

	    StringBuilder sb = new StringBuilder();
	    sb.append(base);

	    // Keep the label "nice" but still informative
	    if (n != null || seed != null) {
	        sb.append(" (");
	        boolean first = true;
	        if (n != null) { sb.append("n=").append(n); first = false; }
	        if (seed != null) { if (!first) sb.append(", "); sb.append("seed=").append(seed); }
	        sb.append(")");
	    }

	    // The visualizer often needs to correlate label->folder; include the id lightly
	    sb.append(" — ").append(id);

	    return sb.toString();
	}

	static String getStringArg(String[] args, String key, String def) {
	    for (int i = 0; i < args.length - 1; i++) {
	        if (key.equals(args[i])) return args[i + 1];
	    }
	    return def;
	}

	static void writeOrMergeIndexJson(Path indexJson, List<PreparedRun> produced) throws IOException {
	    Files.createDirectories(indexJson.getParent());

	    // Parse existing entries if present (very small, lenient parser: extracts "id" and "label")
	    LinkedHashMap<String, String> merged = new LinkedHashMap<>();
	    if (Files.exists(indexJson)) {
	        String existing = Files.readString(indexJson, StandardCharsets.UTF_8);
	        Matcher m = Pattern.compile("\"id\"\\s*:\\s*\"([^\"]+)\"\\s*,\\s*\"label\"\\s*:\\s*\"([^\"]*)\"").matcher(existing);
	        while (m.find()) {
	            String id = m.group(1);
	            String label = m.group(2);
	            merged.putIfAbsent(id, label);
	        }
	    }

	    // Add/override with freshly produced runs (latest should win)
	    for (PreparedRun pr : produced) {
	        merged.put(pr.id, pr.label);
	    }

	    // Write stable, simple JSON
	    StringBuilder sb = new StringBuilder();
	    sb.append("{\n  \"runs\": [\n");
	    int i = 0;
	    for (var e : merged.entrySet()) {
	        if (i++ > 0) sb.append(",\n");
	        sb.append("    { \"id\": ").append(jsStr(e.getKey()))
	          .append(", \"label\": ").append(jsStr(e.getValue())).append(" }");
	    }
	    sb.append("\n  ]\n}\n");

	    Files.writeString(indexJson, sb.toString(), StandardCharsets.UTF_8);

	    System.out.println("Wrote visualizer index: " + indexJson.toAbsolutePath());
	}
	static String jsStr(String s) {
		return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
	}

	static String jsIntArray(List<Integer> xs) {
		StringBuilder sb = new StringBuilder("[");
		for (int i = 0; i < xs.size(); i++) {
			if (i > 0)
				sb.append(",");
			sb.append(xs.get(i));
		}
		sb.append("]");
		return sb.toString();
	}

	static String jsDoubleArray(List<Double> xs) {
		StringBuilder sb = new StringBuilder("[");
		for (int i = 0; i < xs.size(); i++) {
			if (i > 0)
				sb.append(",");
			sb.append(xs.get(i));
		}
		sb.append("]");
		return sb.toString();
	}

/**
 * Helper to convert a JFreeChart into a high-quality PDF-compatible image.
 */
static com.lowagie.text.Image chartToImage(org.jfree.chart.JFreeChart chart, int width, int height) throws Exception {
    java.awt.image.BufferedImage bufferedImage = chart.createBufferedImage(width, height);
    com.lowagie.text.Image image = com.lowagie.text.Image.getInstance(bufferedImage, null);
    image.setAlignment(com.lowagie.text.Element.ALIGN_CENTER);
    return image;
}
	static void addChartToPdf(PdfWriter writer, Document doc, JFreeChart chart, int width, int height) {
		PdfContentByte cb = writer.getDirectContent();
		PdfTemplate tp = cb.createTemplate(width, height);
		Graphics2D g2d = tp.createGraphics(width, height);
		Rectangle2D r2d = new Rectangle2D.Double(0, 0, width, height);
		chart.draw(g2d, r2d);
		g2d.dispose();
		cb.addTemplate(tp, (doc.getPageSize().getWidth() - width) / 2, writer.getVerticalPosition(true) - height);
	}

	// ... (Keep ensureCitiesCsv, runMainCapturingStdout, pickFinal, parseIter, etc.
	// from your current code) ...
}