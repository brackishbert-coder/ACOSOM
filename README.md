# ACOSOM

**Ant Colony Optimization meets Self-Organizing Maps** — a sandbox for tackling the
**Traveling Salesman Problem**. It explores ACO, SOM, hybrid approaches, and a menagerie of
bio-inspired and geometric strategies. Pure algorithmic research with a combinatorial soul.

Concretely it's a **JavaFX benchmarking lab** — internally *BenchAll* — that runs every
solver against the **same problem** (a fixed 100-city set, seed 42), logs each one's tour
length over time, and lets you compare them side by side. Every strategy is a self-describing
**Runner** with its own tunable parameters; the harness sweeps them, writes CSVs/logs to
`bench_out/`, dumps per-run frames to `viz_data/`, and renders comparison charts (JFreeChart)
with PDF export (OpenPDF). A standalone `aco_visualizer.html` replays captured runs in a
browser.

Entry point: `uiafterdark.BenchAllFxAppCSS`.

---

## Architecture

A small framework turns each experiment into a parameterized, benchmarkable module:

- `base/RunnerSchema`, `ui/SimpleRunnerSchema`, `ui/RunnerRegistry`, `ui/BuiltInRunnerSchemas`
  — declare each solver, its display name, and its sliders/parameters.
- `ui/BenchAllFxApp` + `uiafterdark/BenchAllFxAppCSS` — the benchmarking UI.
- `viz/VisualizationLogger`, `viz/AcoTspMainViz` — frame capture / visualization.
- The solvers live under `base/`, `experiment/`, and `experimentalbase/`.

Common parameters exposed in the UI include pheromone `alpha`, heuristic `beta`, evaporation
`rho`, elite weight, candidate-K, bees per hive, onlookers/scouts, SOM grid sizes, landscape
dimensions, STDP learning rates, and iteration counts.

---

## Areas of exploration — the experiments

| Strategy | What it is |
|----------|-----------|
| **ACO** | Classic Ant Colony Optimization. Ants lay pheromone on good edges; evaporation + elitism shape the trail. The baseline. |
| **SOM** | A Self-Organizing Map as an elastic ring pulled toward the cities until it relaxes into a tour. Geometry, not pheromone. |
| **Hybrid ACO + SOM Field** | The two ideas fused — a pheromone field and a SOM field tug together (also has an ACO-only mode for comparison). |
| **Ants Hierarchical Subset (SOM field)** | Ants over hierarchical subsets of cities laid out on a SOM grid — divide, solve, recombine. |
| **Ants Landscape STDP** | Ants crossing a learned landscape (W×H), updating preferences with spike-timing-dependent plasticity + action bins. |
| **Honeybee (ABC)** | Artificial Bee Colony — employed bees, onlookers, scouts, with a waggle-dance deposit/evaporation. |
| **Species Ant (ACO + bins)** | Speciated ants binned by feature, so sub-populations explore different regions. |
| **Knot Untwist (2-opt crossings)** | Purely geometric — treat the tour as a tangled loop and remove its self-crossings, untwisting toward a clean cycle. |
| **Ring Hier SOM (Ring + Meta reorder)** | A hierarchical ring SOM with a meta-level reordering pass over the base ring. |
| **Ring + Grid Hier SOM** | Combines a ring SOM with a grid SOM in a hierarchy — circular + lattice organization. |
| **Artistic Bee Hive (v1 / v2 / v3)** | Three successive re-conceptions of the honeybee-hive solver, each rethinking how the hive forms and refines a tour. |

---

## Requirements

- **JDK 17+** (`maven.compiler.release = 17`).
- **Maven**, which pulls:
  - JavaFX 21 (`controls`, `graphics`, `base`, `fxml`, `media`),
  - JFreeChart 1.5.3 (charts),
  - OpenPDF 1.3.30 (PDF export).

---

## Build & run

```bash
git clone https://github.com/brackishbert-coder/ACOSOM
cd ACOSOM

mvn compile
mvn javafx:run          # launches the bench app (uiafterdark.BenchAllFxAppCSS)
```

### Self-contained native image (jlink)

The build defines a jlink runtime with a launcher named **MidnightManuscript**:

```bash
mvn javafx:jlink        # or: mvn package
./target/custom-runtime/bin/MidnightManuscript
```

### Visualizer

Open `aco_visualizer.html` in a browser to replay the runs captured under `viz_data/`
(`viz_data/index.json` is the manifest).

### Eclipse

Import the folder (`.project` / `.classpath` included) and run `BenchAllFxAppCSS`.

---

## Repo layout of note

```
ACOSOM/
├── pom.xml                                   Maven (groupId: THE, JDK 17, JavaFX 21, JFreeChart, OpenPDF)
├── src/main/java/
│   ├── base/        AcoTspMain, SomTspMain, RunnerSchema, BenchAllMain2
│   ├── experiment/  the strategy roster (Honeybee, KnotUntwist, SpeciesAnt, Ring*/Grid SOMs,
│   │                AntsLandscapeStdP, AntsHierarchicalSubset, ArtisticHoneybeeHive v1–v3)
│   ├── experimentalbase/  HybridAcoSomFieldMain
│   ├── ui/          BenchAllFxApp, BuiltInRunnerSchemas, RunnerRegistry, SimpleRunnerSchema
│   ├── uiafterdark/ BenchAllFxAppCSS  (entry point)
│   └── viz/         VisualizationLogger, AcoTspMainViz
├── cities*.csv                               problem instances (100 cities, seed 42, spread 100)
├── bench_out/                                per-strategy CSV + log output
├── viz_data/                                 captured run frames (+ index.json)
├── aco_visualizer.html                       browser replay of viz_data
└── README.md
```

---

*Part of the broader experimental ecosystem. The ants go marching one by one — and the route
is what's left in the dirt after enough of them have passed.*
