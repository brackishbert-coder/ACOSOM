package ui;

import base.RunnerSchema;
import experiment.*;

import java.util.ArrayList;
import java.util.List;

public final class BuiltInRunnerSchemas {
    private BuiltInRunnerSchemas() {}

    public static List<RunnerSchema> all() {
        List<RunnerSchema> out = new ArrayList<>();

        // =========================================================
        // SpeciesAntTspMain (iter-based)
        // =========================================================
        out.add(new SimpleRunnerSchema(
                        "SpeciesAnt",
                        "Species Ant (ACO + bins)",
                        SpeciesAntTspMain.class,
                        false,
                        "--n","40",
                        "--iters","400",
                        "--ants","30",
                        "--alpha","1.0",
                        "--beta","2.5",
                        "--rho","0.15",
                        "--qStep","1.0",
                        "--tau0","1.0",
                        "--tauMin","0.05",
                        "--tauMax","5.0",
                        "--qTour","0.0",
                        "--eliteWeight","1.0",
                        "--stagnationIters","0",
                        "--localDeposit","1",
                        "--candK","25",
                        "--bins","6",
                        "--terrainBias","0.0",
                        "--prefLr","0.10",
                        "--explore0","2.5",
                        "--exploreMin","0.6",
                        "--featBins","6",
                        "--vizDir","viz_data/species",
                        "--vizEvery","10",
                        "--vizCompress","0",
                        "--vizPherThreshold","0.1"
                )
                .intParam("--n", "City count (n)", 40, 3, 5000)
                .stringParam("--csv", "Cities CSV", "")
                .longParam("--seed", "Seed", 1L)

                .intParam("--iters", "Iterations", 400, 1, 5_000_000)
                .intParam("--ants", "Ants", 30, 1, 1_000_000)

                .doubleParam("--alpha", "Alpha (pheromone)", 1.0, 0.0, 50.0)
                .doubleParam("--beta", "Beta (heuristic)", 2.5, 0.0, 50.0)
                .doubleParam("--rho", "Evaporation (rho)", 0.15, 0.0, 0.999999)
                .doubleParam("--qStep", "Deposit per step (qStep)", 1.0, 0.0, 1e9)

                .doubleParam("--tau0", "tau0", 1.0, 0.0, 1e9)
                .doubleParam("--tauMin", "tauMin", 0.05, 0.0, 1e9)
                .doubleParam("--tauMax", "tauMax (<=0 disables)", 5.0, -1e9, 1e9)
                .doubleParam("--qTour", "Deposit per tour edge (qTour)", 0.0, 0.0, 1e9)
                .doubleParam("--eliteWeight", "Elite weight", 1.0, 0.0, 1e9)
                .intParam("--stagnationIters", "Stagnation iters", 0, 0, 1_000_000)
                .bool01Param("--localDeposit", "Local deposit (0/1)", true)

                .intParam("--candK", "Candidate K", 25, 1, 5000)
                .intParam("--bins", "Action bins", 6, 2, 5000)
                .doubleParam("--terrainBias", "Terrain bias (terrainBias)", 0.0, 0.0, 1.0)

                .doubleParam("--prefLr", "Preference LR", 0.10, 0.0, 1.0)
                .doubleParam("--explore0", "Explore0 (temperature)", 2.5, 0.0, 1e6)
                .doubleParam("--exploreMin", "ExploreMin", 0.6, 0.0, 1e6)

                .intParam("--featBins", "Feature bins", 6, 2, 5000)

                .stringParam("--vizDir", "vizDir", "viz_data/species")
                .intParam("--vizEvery", "vizEvery", 10, 1, 1_000_000)
                .bool01Param("--vizCompress", "vizCompress (0/1)", false)
                .doubleParam("--vizPherThreshold", "vizPherThreshold", 0.1, 0.0, 1e9)
        );

        // =========================================================
        // HoneybeeTspMain (iter-based)
        // =========================================================
        out.add(new SimpleRunnerSchema(
                        "Honeybee",
                        "Honeybee (ABC)",
                        HoneybeeTspMain.class,
                        false,
                        "--n","40",
                        "--iters","500",
                        "--bees","80",
                        "--sources","0",
                        "--limit","60",
                        "--neighborSwaps","1",
                        "--intensityEvap","0.20",
                        "--intensityQ","1.0",
                        "--intensityMin","0.0",
                        "--intensityMax","5.0",
                        "--vizDir","",
                        "--vizEvery","1",
                        "--vizCompress","1",
                        "--vizPherThreshold","0.0"
                )
                .intParam("--n", "City count (n)", 40, 3, 5000)
                .stringParam("--csv", "Cities CSV", "")
                .longParam("--seed", "Seed", 1L)
                .choiceParam("--metric", "metric", "euclidean", "euclidean", "manhattan")

                .intParam("--iters", "Iterations", 500, 1, 5_000_000)
                .intParam("--bees", "Bees", 80, 1, 1_000_000)
                .intParam("--sources", "Food sources (0 => bees/2)", 0, 0, 1_000_000)
                .intParam("--limit", "Scout limit", 60, 1, 1_000_000)
                .intParam("--neighborSwaps", "Neighbor swaps", 1, 1, 1_000_000)

                .doubleParam("--intensityEvap", "Dance evap", 0.20, 0.0, 0.999999)
                .doubleParam("--intensityQ", "Dance deposit Q", 1.0, 0.0, 1e9)
                .doubleParam("--intensityMin", "Dance min clamp", 0.0, 0.0, 1e9)
                .doubleParam("--intensityMax", "Dance max clamp (<=0 disables)", 5.0, -1e9, 1e9)

                .stringParam("--vizDir", "vizDir", "")
                .intParam("--vizEvery", "vizEvery", 1, 1, 1_000_000)
                .bool01Param("--vizCompress", "vizCompress (0/1)", true)
                .doubleParam("--vizPherThreshold", "vizPherThreshold", 0.0, 0.0, 1e9)
        );

        // =========================================================
        // AntsHierarchicalSubsetRunner (iter-based via decode cadence)
        // =========================================================
        out.add(new SimpleRunnerSchema(
                        "AntsHierSubset",
                        "Ants Hierarchical Subset (SOM field)",
                        AntsHierarchicalSubsetRunner.class,
                        false,
                        "--W","32",
                        "--H","32",
                        "--ants","32",
                        "--steps","20000",
                        "--lW","10",
                        "--lH","10",
                        "--syncEvery","40",
                        "--syncAlphaUp","0.20",
                        "--syncAlphaDown","0.30",
                        "--lr","0.04",
                        "--sigma","2.5",
                        "--sigmaMin","0.8",
                        "--sigmaDecay","0.99995",
                        "--globalLrScale","0.25",
                        "--initScale","100.0",
                        "--iterEvery","40",
                        "--csv","cities.csv",
                        "--seed","2",
                        "--vizDir","viz_data/hierSubset",
                        "--vizEvery","1",
                        "--vizCompress","0"
                )
                .intParam("--W", "SOM W", 32, 2, 4096)
                .intParam("--H", "SOM H", 32, 2, 4096)
                .intParam("--ants", "Ants", 32, 1, 1_000_000)
                .intParam("--steps", "Steps", 20000, 1, 500_000_000)

                .intParam("--lW", "Local grid W (lW)", 10, 1, 4096)
                .intParam("--lH", "Local grid H (lH)", 10, 1, 4096)

                .intParam("--syncEvery", "syncEvery", 40, 1, 1_000_000)
                .doubleParam("--syncAlphaUp", "syncAlphaUp", 0.20, 0.0, 10.0)
                .doubleParam("--syncAlphaDown", "syncAlphaDown", 0.30, 0.0, 10.0)

                .doubleParam("--lr", "lr", 0.04, 0.0, 10.0)
                .doubleParam("--sigma", "sigma", 2.5, 0.0, 1e9)
                .doubleParam("--sigmaMin", "sigmaMin", 0.8, 0.0, 1e9)
                .doubleParam("--sigmaDecay", "sigmaDecay", 0.99995, 0.0, 1.0)
                .doubleParam("--globalLrScale", "globalLrScale", 0.25, 0.0, 10.0)
                .doubleParam("--initScale", "initScale", 100.0, 0.0, 1e12)

                .intParam("--iterEvery", "iterEvery (decode cadence)", 40, 1, 1_000_000)
                .stringParam("--csv", "Cities CSV", "cities.csv")
                .longParam("--seed", "Seed", 2L)

                .stringParam("--vizDir", "vizDir", "viz_data/hierSubset")
                .intParam("--vizEvery", "vizEvery", 1, 1, 1_000_000)
                .bool01Param("--vizCompress", "vizCompress (0/1)", false)
        );

        // =========================================================
        // AntsLandscapeStdPRunner (iter-based via decode cadence)
        // FULL schema (not abbreviated)
        // =========================================================
        out.add(new SimpleRunnerSchema(
                        "AntsLandscapeSTDP",
                        "Ants Landscape STDP",
                        AntsLandscapeStdPRunner.class,
                        false,
                        "--W","32",
                        "--H","32",
                        "--ants","64",
                        "--steps","20000",
                        "--lr","0.05",
                        "--sigma","3.0",
                        "--pherEvap","0.01",
                        "--pherDeposit","0.10",
                        "--pherCap","5.0",
                        "--seed","1",
                        "--hW","8",
                        "--hH","8",
                        "--hLr","0.10",
                        "--stdpAlpha","0.15",
                        "--eligDecay","0.92",
                        "--rewardScale","1.0",
                        "--visitWeight","0.05",
                        "--exploreEps","0.02",
                        "--neigh8","0",
                        "--decodeEvery","40",
                        "--initScale","100.0",
                        "--csv","cities.csv",
                        "--vizDir","viz_data/antSTDP",
                        "--vizEvery","1",
                        "--vizCompress","0",
                        "--twoOptBudget","2000",
                        "--twoOptGateFrac","1.10",
                        "--stagnationIters","40",
                        "--pherMinFrac","0.02",
                        "--smoothEps","0.015",
                        "--smoothEveryDecodeBlocks","8",
                        "--restartCoolLambda","0.35"
                )
                .intParam("--W", "Landscape W", 32, 2, 4096)
                .intParam("--H", "Landscape H", 32, 2, 4096)
                .intParam("--ants", "Ants", 64, 1, 1_000_000)
                .intParam("--steps", "Steps", 20000, 1, 500_000_000)

                .doubleParam("--lr", "lr", 0.05, 0.0, 10.0)
                .doubleParam("--sigma", "sigma", 3.0, 0.0, 1e9)

                .doubleParam("--pherEvap", "pherEvap", 0.01, 0.0, 0.999999)
                .doubleParam("--pherDeposit", "pherDeposit", 0.10, 0.0, 1e9)
                .doubleParam("--pherCap", "pherCap", 5.0, 0.0, 1e12)

                .longParam("--seed", "Seed", 1L)

                .intParam("--hW", "Heuristic SOM W (hW)", 8, 1, 4096)
                .intParam("--hH", "Heuristic SOM H (hH)", 8, 1, 4096)
                .doubleParam("--hLr", "Heuristic lr (hLr)", 0.10, 0.0, 10.0)
                .doubleParam("--stdpAlpha", "stdpAlpha", 0.15, 0.0, 10.0)
                .doubleParam("--eligDecay", "eligDecay", 0.92, 0.0, 1.0)
                .doubleParam("--rewardScale", "rewardScale", 1.0, 0.0, 1e9)

                .doubleParam("--visitWeight", "visitWeight", 0.05, 0.0, 1e9)
                .doubleParam("--exploreEps", "exploreEps", 0.02, 0.0, 1.0)
                .bool01Param("--neigh8", "neigh8 (0/1)", false)

                .intParam("--decodeEvery", "decodeEvery", 40, 1, 1_000_000)
                .doubleParam("--initScale", "initScale", 100.0, 0.0, 1e12)
                .stringParam("--csv", "Cities CSV", "cities.csv")

                .stringParam("--vizDir", "vizDir", "viz_data/antSTDP")
                .intParam("--vizEvery", "vizEvery", 1, 1, 1_000_000)
                .bool01Param("--vizCompress", "vizCompress (0/1)", false)

                .intParam("--twoOptBudget", "twoOptBudget", 2000, 0, 1_000_000_000)
                .doubleParam("--twoOptGateFrac", "twoOptGateFrac", 1.10, 0.0, 1000.0)
                .intParam("--stagnationIters", "stagnationIters", 40, 0, 1_000_000_000)
                .doubleParam("--pherMinFrac", "pherMinFrac", 0.02, 0.0, 1.0)
                .doubleParam("--smoothEps", "smoothEps", 0.015, 0.0, 1.0)
                .intParam("--smoothEveryDecodeBlocks", "smoothEveryDecodeBlocks", 8, 1, 1_000_000_000)
                .doubleParam("--restartCoolLambda", "restartCoolLambda", 0.35, 0.0, 1.0)
        );

        // =========================================================
        // KnotUntwistTspRunner (iter-based)
        // =========================================================
        out.add(new SimpleRunnerSchema(
                        "KnotUntwist",
                        "Knot Untwist (2-opt crossings)",
                        KnotUntwistTspRunner.class,
                        false,
                        "--n","30",
                        "--seed","42",
                        "--iters","500",
                        "--movesPerIter","2000",
                        "--lambdaCross","0.25",
                        "--preferUncross","1",
                        "--vizDir","",
                        "--vizEvery","1",
                        "--vizCompress","0"
                )
                .stringParam("--csv", "Cities CSV", "")
                .intParam("--n", "City count (n)", 30, 3, 5000)
                .longParam("--seed", "Seed", 42L)

                .intParam("--iters", "Iterations", 500, 1, 5_000_000)
                .intParam("--movesPerIter", "Moves per iter", 2000, 1, 500_000_000)

                .doubleParam("--lambdaCross", "lambdaCross", 0.25, 0.0, 1e9)
                .bool01Param("--preferUncross", "preferUncross (0/1)", true)

                .stringParam("--vizDir", "vizDir", "")
                .intParam("--vizEvery", "vizEvery", 1, 1, 1_000_000)
                .bool01Param("--vizCompress", "vizCompress (0/1)", false)
        );

        // =========================================================
        // ArtisticHoneybeeHiveTspMain_reconceived (iter-based)
        // =========================================================
        out.add(new SimpleRunnerSchema(
                        "ArtisticBeeHive_v1",
                        "Artistic Bee Hive (reconceived v1)",
                        ArtisticHoneybeeHiveTspMain_reconceived.class,
                        false,
                        "--csv","cities.csv",
                        "--seed","1",
                        "--iters","500",
                        "--hives","2",
                        "--beesPerHive","40",
                        "--onlookersPerHive","40",
                        "--scoutLimit","60",
                        "--neighborOps","2",
                        "--acceptWorseProb","0.02",
                        "--danceEvap","0.20",
                        "--waggleDepositQ","4.0",
                        "--waggleTopK","6",
                        "--alphaDance","1.6",
                        "--gammaDist","1.0",
                        "--nectarMin","0.12",
                        "--nectarMax","2.2",
                        "--nectarVisitDecay","0.08",
                        "--nectarRecoverRate","0.05",
                        "--hiveDistanceScale","0.75",
                        "--layersMin","2",
                        "--layersMax","6",
                        "--gridW","10",
                        "--gridH","10",
                        "--broodInitFrac","0.18",
                        "--foodInitFrac","0.14",
                        "--queenLifetime","40",
                        "--vizDir","viz_data/artBee",
                        "--vizEvery","1",
                        "--vizCompress","0",
                        "--vizPherThreshold","0.0",
                        "--printEvery","5"
                )
                .stringParam("--csv", "Cities CSV", "cities.csv")
                .longParam("--seed", "Seed", 1L)
                .intParam("--iters", "Iterations", 500, 1, 5_000_000)

                .intParam("--hives", "Hives", 2, 1, 1000)
                .intParam("--beesPerHive", "Bees per hive", 40, 1, 1_000_000)
                .intParam("--onlookersPerHive", "Onlookers per hive", 40, 0, 1_000_000)
                .intParam("--scoutLimit", "Scout limit", 60, 1, 1_000_000)

                .intParam("--neighborOps", "Neighbor ops", 2, 0, 1_000_000)
                .doubleParam("--acceptWorseProb", "acceptWorseProb", 0.02, 0.0, 1.0)

                .doubleParam("--danceEvap", "danceEvap", 0.20, 0.0, 0.999999)
                .doubleParam("--waggleDepositQ", "waggleDepositQ", 4.0, 0.0, 1e9)
                .intParam("--waggleTopK", "waggleTopK", 6, 1, 1_000_000)
                .doubleParam("--alphaDance", "alphaDance", 1.6, 0.0, 1e9)
                .doubleParam("--gammaDist", "gammaDist", 1.0, 0.0, 1e9)

                .doubleParam("--nectarMin", "nectarMin", 0.12, 0.0, 1e9)
                .doubleParam("--nectarMax", "nectarMax", 2.2, 0.0, 1e9)
                .doubleParam("--nectarVisitDecay", "nectarVisitDecay", 0.08, 0.0, 1.0)
                .doubleParam("--nectarRecoverRate", "nectarRecoverRate", 0.05, 0.0, 1.0)
                .doubleParam("--hiveDistanceScale", "hiveDistanceScale", 0.75, 0.0, 1e9)

                .intParam("--layersMin", "layersMin", 2, 0, 1_000_000)
                .intParam("--layersMax", "layersMax", 6, 0, 1_000_000)
                .intParam("--gridW", "gridW", 10, 1, 4096)
                .intParam("--gridH", "gridH", 10, 1, 4096)
                .doubleParam("--broodInitFrac", "broodInitFrac", 0.18, 0.0, 1.0)
                .doubleParam("--foodInitFrac", "foodInitFrac", 0.14, 0.0, 1.0)
                .intParam("--queenLifetime", "queenLifetime", 40, 0, 1_000_000)

                .stringParam("--vizDir", "vizDir", "viz_data/artBee")
                .intParam("--vizEvery", "vizEvery", 1, 1, 1_000_000)
                .bool01Param("--vizCompress", "vizCompress (0/1)", false)
                .doubleParam("--vizPherThreshold", "vizPherThreshold", 0.0, 0.0, 1e9)
                .intParam("--printEvery", "printEvery", 5, 1, 1_000_000)
        );

        // =========================================================
        // ArtisticHoneybeeHiveTspMain_reconceived_v2 (iter-based)
        // =========================================================
        out.add(new SimpleRunnerSchema(
                        "ArtisticBeeHive_v2",
                        "Artistic Bee Hive (reconceived v2)",
                        ArtisticHoneybeeHiveTspMain_reconceived_v2.class,
                        false,
                        "--csv","cities.csv",
                        "--seed","1",
                        "--iters","500",

                        "--hives","2",
                        "--beesPerHive","40",
                        "--onlookersPerHive","40",
                        "--scoutLimit","60",
                        "--neighborOps","2",

                        "--danceEvap","0.20",
                        "--waggleDepositQ","4.0",
                        "--waggleTopK","6",
                        "--alphaDance","1.6",
                        "--gammaDist","1.0",

                        "--nectarMin","0.12",
                        "--nectarMax","2.2",
                        "--nectarVisitDecay","0.08",
                        "--nectarRecoverRate","0.05",
                        "--hiveDistanceScale","0.75",

                        "--vizDir","viz_data/artBee_v2",
                        "--vizEvery","1",
                        "--vizCompress","0",
                        "--vizPherThreshold","0.0",
                        "--printEvery","5"
                )
                .stringParam("--csv", "Cities CSV", "cities.csv")
                .longParam("--seed", "Seed", 1L)
                .intParam("--iters", "Iterations", 500, 1, 5_000_000)

                .intParam("--hives", "Hives", 2, 1, 1000)
                .intParam("--beesPerHive", "Bees per hive", 40, 1, 1_000_000)
                .intParam("--onlookersPerHive", "Onlookers per hive", 40, 0, 1_000_000)
                .intParam("--scoutLimit", "Scout limit", 60, 1, 1_000_000)
                .intParam("--neighborOps", "Neighbor ops", 2, 0, 1_000_000)

                .doubleParam("--danceEvap", "danceEvap", 0.20, 0.0, 0.999999)
                .doubleParam("--waggleDepositQ", "waggleDepositQ", 4.0, 0.0, 1e9)
                .intParam("--waggleTopK", "waggleTopK", 6, 1, 1_000_000)
                .doubleParam("--alphaDance", "alphaDance", 1.6, 0.0, 1e9)
                .doubleParam("--gammaDist", "gammaDist", 1.0, 0.0, 1e9)

                .doubleParam("--nectarMin", "nectarMin", 0.12, 0.0, 1e9)
                .doubleParam("--nectarMax", "nectarMax", 2.2, 0.0, 1e9)
                .doubleParam("--nectarVisitDecay", "nectarVisitDecay", 0.08, 0.0, 1.0)
                .doubleParam("--nectarRecoverRate", "nectarRecoverRate", 0.05, 0.0, 1.0)
                .doubleParam("--hiveDistanceScale", "hiveDistanceScale", 0.75, 0.0, 1e9)

                .stringParam("--vizDir", "vizDir", "viz_data/artBee_v2")
                .intParam("--vizEvery", "vizEvery", 1, 1, 1_000_000)
                .bool01Param("--vizCompress", "vizCompress (0/1)", false)
                .doubleParam("--vizPherThreshold", "vizPherThreshold", 0.0, 0.0, 1e9)
                .intParam("--printEvery", "printEvery", 5, 1, 1_000_000)
        );

        // =========================================================
        // ArtisticHoneybeeHiveTspMain_reconceived_v3 (iter-based)
        // (includes your NEW waggle heuristics knobs)
        // =========================================================
        out.add(new SimpleRunnerSchema(
                        "ArtisticBeeHive_v3",
                        "Artistic Bee Hive (reconceived v3)",
                        ArtisticHoneybeeHiveTspMain_reconceived_v3.class,
                        false,
                        "--csv","cities.csv",
                        "--seed","1",
                        "--iters","500",

                        "--hives","2",
                        "--beesPerHive","40",
                        "--onlookersPerHive","40",
                        "--scoutLimit","60",
                        "--neighborOps","2",
                        "--acceptWorseProb","0.02",

                        "--danceEvap","0.20",
                        "--waggleDepositQ","4.0",
                        "--waggleTopK","6",
                        "--alphaDance","1.6",
                        "--gammaDist","1.0",

                        "--momentumAlpha","0.85",
                        "--momentumWeight","0.90",
                        "--entropyEwma","0.10",
                        "--entropyWeight","0.55",
                        "--nectarMidWeight","0.60",

                        "--vizDir","viz_data/artBee_v3",
                        "--vizEvery","1",
                        "--vizCompress","0",
                        "--vizPherThreshold","0.0",
                        "--printEvery","5"
                )
                .stringParam("--csv", "Cities CSV", "cities.csv")
                .longParam("--seed", "Seed", 1L)
                .intParam("--iters", "Iterations", 500, 1, 5_000_000)

                .intParam("--hives", "Hives", 2, 1, 1000)
                .intParam("--beesPerHive", "Bees per hive", 40, 1, 1_000_000)
                .intParam("--onlookersPerHive", "Onlookers per hive", 40, 0, 1_000_000)
                .intParam("--scoutLimit", "Scout limit", 60, 1, 1_000_000)
                .intParam("--neighborOps", "Neighbor ops", 2, 0, 1_000_000)
                .doubleParam("--acceptWorseProb", "acceptWorseProb", 0.02, 0.0, 1.0)

                .doubleParam("--danceEvap", "danceEvap", 0.20, 0.0, 0.999999)
                .doubleParam("--waggleDepositQ", "waggleDepositQ", 4.0, 0.0, 1e9)
                .intParam("--waggleTopK", "waggleTopK", 6, 1, 1_000_000)
                .doubleParam("--alphaDance", "alphaDance", 1.6, 0.0, 1e9)
                .doubleParam("--gammaDist", "gammaDist", 1.0, 0.0, 1e9)

                .doubleParam("--momentumAlpha", "momentumAlpha", 0.85, 0.0, 1.0)
                .doubleParam("--momentumWeight", "momentumWeight", 0.90, 0.0, 1e9)
                .doubleParam("--entropyEwma", "entropyEwma", 0.10, 0.0, 1.0)
                .doubleParam("--entropyWeight", "entropyWeight", 0.55, 0.0, 1e9)
                .doubleParam("--nectarMidWeight", "nectarMidWeight", 0.60, 0.0, 1e9)

                .stringParam("--vizDir", "vizDir", "viz_data/artBee_v3")
                .intParam("--vizEvery", "vizEvery", 1, 1, 1_000_000)
                .bool01Param("--vizCompress", "vizCompress (0/1)", false)
                .doubleParam("--vizPherThreshold", "vizPherThreshold", 0.0, 0.0, 1e9)
                .intParam("--printEvery", "printEvery", 5, 1, 1_000_000)
        );

        // =========================================================
        // RingHierSomTspMain (epoch-based)
        // IMPORTANT: your runner uses --noIndex (flag-only) not --updateIndexJson.
        // We'll expose it as a bool01 that writes "1/0" via a value flag? No—better:
        // keep schema parameter as "--noIndex" choice (true => present, false => absent)
        // But RunnerSchema.Param expects flag/value. So: we control it by setting --noIndex true/false
        // only if your parse supported it (it doesn't).
        // So for now: expose only value-based knobs and leave index update always-on by default.
        // =========================================================
        out.add(new SimpleRunnerSchema(
                        "RingHierSOM",
                        "Ring Hier SOM (Ring + Meta reorder)",
                        RingHierSomTspMain.class,
                        true,
                        "--csv","cities.csv",
                        "--ringNodes","800",
                        "--epochs","60000",
                        "--lr0","0.8",
                        "--lr1","0.05",
                        "--sigma0","12.0",
                        "--sigmaMin","0.7",
                        "--seed","42",
                        "--metaIters","800",
                        "--candidates","60",
                        "--blockMin","3",
                        "--blockMax","40",
                        "--metaSeed","123",
                        "--snapEveryEpoch","200",
                        "--snapEveryMeta","10",
                        "--vizDir","viz_data/ringHier",
                        "--label","Ring Hier SOM"
                )
                .stringParam("--csv", "Cities CSV", "cities.csv")

                .intParam("--ringNodes", "ringNodes", 800, 4, 2_000_000)
                .intParam("--epochs", "epochs", 60000, 1, 50_000_000)
                .doubleParam("--lr0", "lr0", 0.8, 0.0, 10.0)
                .doubleParam("--lr1", "lr1", 0.05, 0.0, 10.0)
                .doubleParam("--sigma0", "sigma0", 12.0, 0.0, 1e9)
                .doubleParam("--sigmaMin", "sigmaMin", 0.7, 0.0, 1e9)
                .longParam("--seed", "seed", 42L)

                .intParam("--metaIters", "metaIters", 800, 0, 50_000_000)
                .intParam("--candidates", "candidatesPerIter (--candidates)", 60, 1, 1_000_000)
                .intParam("--blockMin", "blockMin", 3, 1, 1_000_000)
                .intParam("--blockMax", "blockMax", 40, 1, 1_000_000)
                .longParam("--metaSeed", "metaSeed", 123L)

                .intParam("--snapEveryEpoch", "snapEveryEpoch", 200, 1, 1_000_000)
                .intParam("--snapEveryMeta", "snapEveryMeta", 10, 1, 1_000_000)

                .stringParam("--vizDir", "vizDir", "viz_data/ringHier")
                .stringParam("--label", "label", "Ring Hier SOM")
        );

        // =========================================================
        // RingGridHierSomTspMain (epoch-based)
        // =========================================================
        out.add(new SimpleRunnerSchema(
                        "RingGridHierSOM",
                        "Ring+Grid Hier SOM",
                        RingGridHierSomTspMain.class,
                        true,
                        "--csv","cities.csv",
                        "--seed","42",
                        "--ringNodes","800",
                        "--epochs","60000",
                        "--lr0","0.8",
                        "--lr1","0.05",
                        "--sigma0","12.0",
                        "--sigmaMin","0.7",
                        "--snapEveryEpoch","200",

                        "--gridW","16",
                        "--gridH","16",
                        "--gridEpochs","4000",
                        "--gridLr0","0.6",
                        "--gridLr1","0.05",
                        "--gridSigma0","6.0",
                        "--gridSigmaMin","0.8",

                        "--hierRounds","8",
                        "--snapEveryRound","1",
                        "--twoOptPasses","2",

                        "--vizDir","viz_data/ringGridHier",
                        "--label","Ring+Grid Hier SOM"
                )
                .stringParam("--csv", "Cities CSV", "cities.csv")
                .longParam("--seed", "Seed", 42L)

                .intParam("--ringNodes", "ringNodes", 800, 4, 2_000_000)
                .intParam("--epochs", "epochs", 60000, 1, 50_000_000)
                .doubleParam("--lr0", "lr0", 0.8, 0.0, 10.0)
                .doubleParam("--lr1", "lr1", 0.05, 0.0, 10.0)
                .doubleParam("--sigma0", "sigma0", 12.0, 0.0, 1e9)
                .doubleParam("--sigmaMin", "sigmaMin", 0.7, 0.0, 1e9)
                .intParam("--snapEveryEpoch", "snapEveryEpoch", 200, 1, 1_000_000)

                .intParam("--gridW", "gridW", 16, 2, 4096)
                .intParam("--gridH", "gridH", 16, 2, 4096)
                .intParam("--gridEpochs", "gridEpochs", 4000, 1, 50_000_000)
                .doubleParam("--gridLr0", "gridLr0", 0.6, 0.0, 10.0)
                .doubleParam("--gridLr1", "gridLr1", 0.05, 0.0, 10.0)
                .doubleParam("--gridSigma0", "gridSigma0", 6.0, 0.0, 1e9)
                .doubleParam("--gridSigmaMin", "gridSigmaMin", 0.8, 0.0, 1e9)

                .intParam("--hierRounds", "hierRounds", 8, 1, 1_000_000)
                .intParam("--snapEveryRound", "snapEveryRound", 1, 1, 1_000_000)
                .intParam("--twoOptPasses", "twoOptPasses", 2, 0, 1_000_000)

                .stringParam("--vizDir", "vizDir", "viz_data/ringGridHier")
                .stringParam("--label", "label", "Ring+Grid Hier SOM")
        );

        return out;
    }
}