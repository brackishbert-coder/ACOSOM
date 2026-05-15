# TSP Algorithm Visualization Strategy

## Current State: What's Missing

**Currently logged:**
- ✓ Iteration number
- ✓ Best tour length
- ✓ Average tour length
- ✓ Final tour

**NOT logged (needed for visualization):**
- ✗ Intermediate algorithm state
- ✗ Ant positions/paths during construction
- ✗ Pheromone matrix snapshots
- ✗ SOM neuron positions over time
- ✗ Decision-making processes
- ✗ Learning dynamics (policies, weights)

## Proposed Solution: Snapshot-Based Logging

### Architecture

```
Algorithm Execution
    ↓
Snapshot Logger (configurable frequency)
    ↓
JSON/Binary State Files
    ↓
Web-Based Visualization Tool
    ↓
Interactive Time-Stepping Viewer
```

### Data Requirements by Algorithm

#### 1. AcoTspMain (Classical ACO)

**Per-Iteration Snapshot:**
```json
{
  "iteration": 42,
  "timestamp": 1234567890,
  
  "cities": [[x1,y1], [x2,y2], ...],  // Once at start
  
  "pheromone": [[0.5, 1.2, ...], ...],  // n×n matrix (sparse storage)
  
  "ants": [
    {
      "id": 0,
      "tour": [0, 5, 3, 7, ...],  // partial or complete
      "current_city": 7,
      "unvisited": [1, 2, 4, 6, ...]
    },
    ...
  ],
  
  "best_tour": [0, 3, 5, 1, ...],
  "best_length": 456.78,
  "avg_length": 523.45
}
```

**Visualization Components:**
- City map with current tours being constructed (animated)
- Pheromone heatmap (color intensity = pheromone strength)
- Best tour overlay
- Ant positions as moving dots
- Transition probability visualization (when hovering)

#### 2. SomTspMain (Ring SOM)

**Per-Epoch Snapshot:**
```json
{
  "epoch": 1000,
  
  "cities": [[x1,y1], ...],  // Normalized [0,1]
  
  "neurons": [[x1,y1], [x2,y2], ...],  // M neurons in ring
  
  "bmu_assignments": [3, 7, 2, ...],  // Which neuron each city maps to
  
  "parameters": {
    "learning_rate": 0.5,
    "sigma": 5.2
  },
  
  "current_tour_length": 123.45
}
```

**Visualization Components:**
- Cities as fixed points
- Ring neurons as movable points (animated)
- Edges connecting ring (elastic band)
- BMU connections (city → neuron)
- Learning rate/sigma decay graph

#### 3. SpeciesAntTspMain (Adaptive Policy)

**Per-Iteration Snapshot:**
```json
{
  "iteration": 42,
  
  "cities": [[x1,y1], ...],
  
  "pheromone": [[0.5, ...], ...],
  
  "policy_tables": [  // One per ant
    {
      "ant_id": 0,
      "preferences": {  // state → action preferences
        "state_0": [0.2, 0.3, 0.1, ...],  // Softmax over bins
        "state_1": [0.15, 0.25, ...],
        ...
      }
    },
    ...
  ],
  
  "decision_log": [  // Recent decisions for animation
    {
      "ant_id": 0,
      "step": 5,
      "state": [0.6, 0.3, 0.8],  // Feature vector
      "state_bin": 42,
      "action": 2,  // Which bin chosen
      "candidates": [5, 7, 9, 12, ...],
      "chosen": 7,
      "reward": 0.3
    },
    ...
  ],
  
  "temperature": 1.2
}
```

**Visualization Components:**
- Main view: cities + pheromone + ant tours
- Policy heatmap: state × action preferences per ant
- Decision replay: show feature → state → action → outcome
- Reward history graph
- Temperature schedule

#### 4. HybridAcoSomFieldMain (Field-Biased)

**Per-Iteration Snapshot:**
```json
{
  "iteration": 42,
  
  "cities": [[x1,y1], ...],
  
  "som_ring": [[x1,y1], ...],  // Normalized
  "som_ordering": [3, 7, 1, ...],  // City order from SOM
  
  "pheromone": [[0.5, ...], ...],
  
  "field_strengths": [[0.8, 0.6, ...], ...],  // g(i,j) values
  
  "transition_weights": {  // For one ant mid-construction
    "current_city": 5,
    "candidates": [7, 9, 12],
    "pheromone": [0.8, 1.2, 0.5],
    "distance": [2.3, 1.8, 3.1],
    "field": [0.9, 0.7, 0.4],
    "combined": [0.65, 0.88, 0.22]  // After alpha, beta, gamma
  }
}
```

**Visualization Components:**
- Split view: TSP space + SOM ring space
- SOM field overlay (gradient showing attraction)
- Transition probability breakdown (pie chart)
- Hybrid weighting formula visualization

#### 5. HybridSomAcoTspMain (Ecosystem)

**Per-Iteration Snapshot:**
```json
{
  "iteration": 42,
  
  "cities": [[x1,y1], ...],
  
  "terrain_som": {
    "neurons": [[x1,y1], ...],
    "ordering": [3, 7, 1, ...]
  },
  
  "ants": [
    {
      "id": 0,
      "tour": [0, 5, 3, ...],
      "mini_som": {
        "neurons": [[f1, f2, f3], ...],  // Feature space
        "preferences": [[0.2, 0.3, ...], ...]  // Per neuron
      },
      "last_decision": {
        "situation": [0.6, 0.8, 0.5],
        "bmu": 12,
        "action": 2
      }
    },
    ...
  ],
  
  "pheromone": [[0.5, ...], ...]
}
```

**Visualization Components:**
- Main view: terrain SOM + ant tours
- Per-ant mini-SOM view (small multiples)
- Situation space clustering
- Multi-level decision flow

#### 6. AntsLandscapeStdPRunner (Landscape + STDP)

**Per-Step Snapshot:**
```json
{
  "step": 1000,
  
  "cities": [[x1,y1], ...],
  
  "landscape": {
    "width": 32,
    "height": 32,
    "neurons": [[[x,y], [x,y], ...], ...],  // W×H grid
    "pheromone": [[0.5, 0.8, ...], ...]  // W×H grid
  },
  
  "ants": [
    {
      "id": 0,
      "position": [12, 18],  // Grid coordinates
      "path": [[10,15], [11,16], ...],  // Recent moves
      "heuristic_som": {
        "neurons": [[...], ...],  // 8×8 sensory features
        "eligibility": [[0.5, ...], ...]  // STDP traces
      }
    },
    ...
  ],
  
  "decoded_tour": [0, 5, 3, ...],
  "tour_length": 456.78
}
```

**Visualization Components:**
- Landscape grid with neurons (color = coordinates)
- Pheromone overlay (transparency)
- Ant trajectories on grid
- STDP weight visualization (per ant)
- Decoded tour comparison

#### 7. AntsHierarchicalSubsetRunner

**Per-Sync-Cycle Snapshot:**
```json
{
  "step": 1000,
  
  "cities": [[x1,y1], ...],
  
  "global_som": {
    "width": 32,
    "height": 32,
    "neurons": [[[x,y], ...], ...]
  },
  
  "ants": [
    {
      "id": 0,
      "local_som": {
        "width": 10,
        "height": 10,
        "neurons": [[[x,y], ...], ...],
        "offset": [12, 8]  // Position in global space
      }
    },
    ...
  ],
  
  "last_sync": {
    "iteration": 960,
    "changes": [
      {"ant": 0, "avg_delta": 0.05},
      ...
    ]
  }
}
```

**Visualization Components:**
- Global SOM with local viewports highlighted
- Local SOM views (small multiples)
- Synchronization animation (flow between levels)
- Delta heatmap (what changed)

---

## Implementation Plan

### Phase 1: Logging Framework

**Core Logger Class:**
```java
public class VisualizationLogger {
    private final String outputDir;
    private final int snapshotEvery;
    private final boolean compress;
    private int snapshotCount = 0;
    
    public void logSnapshot(String algorithmName, int iteration, 
                           JsonObject state) {
        if (iteration % snapshotEvery != 0) return;
        
        String filename = String.format("%s/snapshot_%05d.json", 
                                       outputDir, snapshotCount++);
        writeJson(filename, state);
    }
    
    public void logMetadata(String algorithmName, 
                           Map<String, Object> config) {
        // Write algorithm config, city data, etc.
    }
}
```

**Integration Pattern:**
```java
// In AcoTspMain.main()
VisualizationLogger vizLog = new VisualizationLogger(
    "viz_data/aco", 
    /*snapshotEvery=*/ 10,
    /*compress=*/ true
);

vizLog.logMetadata("AcoTsp", Map.of(
    "n", n, 
    "iters", a.iters,
    "cities", cities
));

for (int it = 1; it <= a.iters; it++) {
    // ... existing iteration code ...
    
    if (it % 10 == 0) {  // Snapshot frequency
        JsonObject snapshot = buildSnapshot(it, tau, tours, bestTour);
        vizLog.logSnapshot("AcoTsp", it, snapshot);
    }
}
```

### Phase 2: Data Format

**Directory Structure:**
```
viz_data/
├── metadata.json          # Algorithm config, city data
├── snapshots/
│   ├── snapshot_00000.json
│   ├── snapshot_00001.json
│   └── ...
└── summary.json           # Quick stats for timeline
```

**Optimization Strategies:**
1. **Sparse matrices**: Only store non-zero pheromone
2. **Delta encoding**: Store changes from previous snapshot
3. **Compression**: Gzip JSON files
4. **Binary format**: Protocol Buffers for large datasets

### Phase 3: Visualization Tool

**Technology Stack:**
- **Frontend**: HTML5 + Canvas/SVG
- **Library**: D3.js (for complex visualizations)
- **UI**: Custom controls (play/pause/step/speed)
- **Backend**: Static files (no server needed)

**Main Components:**

```html
<!DOCTYPE html>
<html>
<head>
  <title>TSP Algorithm Visualizer</title>
  <script src="https://d3js.org/d3.v7.min.js"></script>
  <style>
    #controls { position: fixed; top: 10px; left: 10px; }
    #timeline { width: 100%; height: 50px; }
    #main-view { width: 800px; height: 800px; }
    #detail-view { width: 400px; height: 400px; }
  </style>
</head>
<body>
  <div id="controls">
    <button id="play">▶</button>
    <button id="pause">⏸</button>
    <button id="step-back">⏮</button>
    <button id="step-forward">⏭</button>
    <input id="speed" type="range" min="1" max="100" value="10">
    <span id="iteration-label">Iteration: 0</span>
  </div>
  
  <canvas id="timeline"></canvas>
  <canvas id="main-view"></canvas>
  <div id="detail-view"></div>
  
  <script src="visualizer.js"></script>
</body>
</html>
```

**Core Visualizer Logic:**
```javascript
class TspVisualizer {
  constructor(dataDir) {
    this.dataDir = dataDir;
    this.snapshots = [];
    this.currentIndex = 0;
    this.playing = false;
  }
  
  async load() {
    const metadata = await fetch(`${this.dataDir}/metadata.json`)
      .then(r => r.json());
    this.metadata = metadata;
    
    const summary = await fetch(`${this.dataDir}/summary.json`)
      .then(r => r.json());
    this.snapshotCount = summary.count;
  }
  
  async loadSnapshot(index) {
    const url = `${this.dataDir}/snapshots/snapshot_${pad(index, 5)}.json`;
    const snapshot = await fetch(url).then(r => r.json());
    return snapshot;
  }
  
  async render(index) {
    const snapshot = await this.loadSnapshot(index);
    this.renderCities(snapshot.cities);
    this.renderPheromone(snapshot.pheromone);
    this.renderAnts(snapshot.ants);
    this.renderBestTour(snapshot.best_tour);
  }
  
  play() {
    this.playing = true;
    this.animate();
  }
  
  async animate() {
    if (!this.playing) return;
    
    await this.render(this.currentIndex);
    this.currentIndex = (this.currentIndex + 1) % this.snapshotCount;
    
    const delay = 1000 / this.speed;
    setTimeout(() => this.animate(), delay);
  }
}
```

### Phase 4: Algorithm-Specific Views

**ACO Visualizer:**
- Cities (fixed dots)
- Pheromone trails (gradient opacity)
- Ant paths (animated lines)
- Best tour (bold line)

**SOM Visualizer:**
- Cities (blue dots)
- Neurons (red dots, animated positions)
- Ring edges (gray lines)
- BMU connections (dashed lines)

**Policy Visualizer:**
- Heatmap grid (state × action)
- Color = preference strength
- Highlight active state-action
- Reward signal animation

---

## File Size Estimates

**For N=100 cities, 500 iterations, snapshot every 10:**

| Algorithm | Data per Snapshot | Total Size | Compressed |
|-----------|------------------|------------|------------|
| ACO | ~50 KB (sparse pheromone) | ~2.5 MB | ~500 KB |
| SOM | ~20 KB (neurons only) | ~1 MB | ~200 KB |
| SpeciesAnt | ~200 KB (policies) | ~10 MB | ~2 MB |
| Ecosystem | ~500 KB (multi-level) | ~25 MB | ~5 MB |
| Landscape | ~150 KB (grid) | ~7.5 MB | ~1.5 MB |

**Conclusion**: Feasible to store and load in browser.

---

## Quick Start Implementation

I'll create:
1. A minimal logging framework
2. Modified AcoTspMain with logging
3. Basic HTML visualizer for ACO
4. Can extend to other algorithms once proven

This will let you:
- ✓ Step through iterations
- ✓ See pheromone evolution
- ✓ Watch ants construct tours
- ✓ Compare against best tour
- ✓ Adjust playback speed

Ready to implement?
