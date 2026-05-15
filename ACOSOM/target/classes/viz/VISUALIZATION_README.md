# TSP Algorithm Visualization System

## Quick Start

### 1. Run Algorithm with Logging

```bash
# Compile
javac -d bin viz/VisualizationLogger.java base/AcoTspMainViz.java

# Run with visualization
java -cp bin base.AcoTspMainViz \
  --n 30 \
  --iters 200 \
  --ants 20 \
  --vizEvery 5 \
  --vizDir viz_data/aco \
  --vizCompress 0
```

This will create:
```
viz_data/aco/
├── metadata.json           # Cities and configuration
├── summary.json            # Number of snapshots
└── snapshots/
    ├── snapshot_00000.json
    ├── snapshot_00001.json
    └── ...
```

### 2. View Visualization

```bash
# Serve files locally (Python)
cd viz_data
python3 -m http.server 8000

# Or use any other HTTP server
# php -S localhost:8000
# npx serve
```

Open browser to: `http://localhost:8000/aco_visualizer.html`

### 3. Interact

- **▶ Play**: Auto-step through iterations
- **⏸ Pause**: Stop playback
- **⏮/⏭**: Step backward/forward manually
- **⏹ Reset**: Return to start
- **Speed Slider**: Control playback rate (1-100 FPS)

---

## What Gets Visualized

### Main View (Left Panel)
- **Cities**: White dots with indices
- **Best Tour**: Green line showing current best solution
- **Real-time updates**: Watch tour improve over iterations

### Pheromone Heatmap (Right Panel)
- **Trails**: Yellow lines (brightness = pheromone strength)
- **Thickness**: Indicates pheromone concentration
- **See convergence**: Watch trails strengthen on good paths

### Timeline (Bottom)
- **Convergence curve**: Green line showing best tour length over time
- **Red marker**: Current iteration position
- **Quick navigation**: Click to jump to specific iteration

---

## Customization

### Snapshot Frequency

Trade-off between file size and temporal resolution:

```bash
--vizEvery 1    # Every iteration (large files, smooth playback)
--vizEvery 10   # Every 10th iteration (smaller, jumpier)
--vizEvery 50   # Sparse sampling (minimal storage)
```

### Pheromone Threshold

Control what gets logged:

```bash
--vizPherThreshold 0.1   # Log edges with pheromone > 0.1
--vizPherThreshold 0.5   # Only strong trails (smaller files)
--vizPherThreshold 0.0   # Log everything (large files)
```

### Compression

```bash
--vizCompress 1   # Gzip snapshots (smaller, requires decompression)
--vizCompress 0   # Plain JSON (larger, faster to load)
```

---

## Extending to Other Algorithms

### SOM Ring Visualizer

For `SomTspMain`, log these snapshots:

```java
vizLog.startSnapshot(epoch);
vizLog.add("neurons", ringNeurons);           // Ring positions
vizLog.add("bmu_assignments", assignments);   // City → neuron mapping
vizLog.add("learning_rate", lr);
vizLog.add("sigma", sigma);
vizLog.add("decoded_tour", currentTour);
vizLog.endSnapshot();
```

Visualize as:
- Cities (fixed blue dots)
- Neurons (moving red dots with connecting edges)
- Animated elastic band contraction

### Species Ant Policy Visualizer

```java
vizLog.startSnapshot(iteration);
vizLog.add("policy_heatmap", policyTable);    // State × action preferences
vizLog.add("recent_decisions", decisionLog);  // Last N decisions
vizLog.add("feature_states", featureVectors); // What ants are seeing
vizLog.endSnapshot();
```

Visualize as:
- Heatmap: rows = states, cols = actions, color = preference
- Decision replay: feature → state bin → action → outcome
- Reward timeline

### Landscape STDP Visualizer

```java
vizLog.startSnapshot(step);
vizLog.add("landscape_grid", landscapeSOM);   // W×H grid
vizLog.add("pheromone_grid", pheromoneOverlay);
vizLog.add("ant_positions", antPositions);    // (x,y) on grid
vizLog.add("ant_paths", recentPaths);         // Trajectories
vizLog.add("stdp_weights", heuristicSOMs);    // Per-ant brains
vizLog.endSnapshot();
```

Visualize as:
- Grid cells colored by coordinates
- Pheromone as transparency overlay
- Ants as moving dots with trails
- Mini heatmaps for STDP weights

---

## File Size Management

### Typical Sizes (N=100 cities, 500 iterations)

| vizEvery | vizCompress | Total Size | Load Time |
|----------|-------------|------------|-----------|
| 1        | No          | 50 MB      | ~2 sec    |
| 1        | Yes         | 5 MB       | ~3 sec    |
| 10       | No          | 5 MB       | <1 sec    |
| 10       | Yes         | 500 KB     | <1 sec    |
| 50       | No          | 1 MB       | <1 sec    |

**Recommendation**: Start with `--vizEvery 10 --vizCompress 0` for rapid iteration.

### For Large Problems (N > 200)

1. **Sparse pheromone only** (already implemented)
2. **Delta encoding**: Only log changes from previous snapshot
3. **On-demand loading**: Fetch snapshots as needed, don't preload all
4. **Binary format**: Use Protocol Buffers or MessagePack

---

## Troubleshooting

### "Failed to load data"

**Problem**: Browser can't access local files

**Solution**: Must serve via HTTP server, not file:// protocol

```bash
python3 -m http.server 8000
# Then open http://localhost:8000/aco_visualizer.html
```

### "TypeError: Cannot read property 'cities' of undefined"

**Problem**: metadata.json not found or malformed

**Solution**: Check that visualization logger wrote files correctly

```bash
ls -lh viz_data/aco/
cat viz_data/aco/metadata.json
```

### "Snapshots load but nothing renders"

**Problem**: City coordinates may be NaN or out of bounds

**Solution**: Check metadata.json for valid city data

```bash
# Verify cities format
cat viz_data/aco/metadata.json | jq '.cities'
```

### Compressed files (.gz) don't load

**Problem**: Browser doesn't automatically decompress

**Solution**: Either:
1. Use `--vizCompress 0` (no compression)
2. Add pako.js library for gzip decompression:

```html
<script src="https://cdnjs.cloudflare.com/ajax/libs/pako/2.1.0/pako.min.js"></script>
```

Then modify loadSnapshot():

```javascript
const response = await fetch(gzUrl);
const buffer = await response.arrayBuffer();
const decompressed = pako.ungzip(new Uint8Array(buffer), { to: 'string' });
return JSON.parse(decompressed);
```

---

## Next Steps

### 1. Add More Visualizations

Create specialized views for:
- **3D pheromone landscape**: Use Three.js for height = pheromone
- **Ant-eye view**: Show what one ant sees during construction
- **Decision tree**: Visualize probabilistic choices at each step

### 2. Comparative Visualization

Run multiple algorithms on same problem:

```bash
java base.AcoTspMainViz --csv cities.csv --vizDir viz_data/aco
java base.SomTspMainViz --csv cities.csv --vizDir viz_data/som
java base.SpeciesAntTspMainViz --csv cities.csv --vizDir viz_data/species
```

Then create side-by-side visualizer showing all three simultaneously.

### 3. Export Video

Use HTML Canvas Recorder:

```javascript
// Add to visualizer
const stream = mainCanvas.captureStream(30); // 30 FPS
const recorder = new MediaRecorder(stream);
const chunks = [];

recorder.ondataavailable = e => chunks.push(e.data);
recorder.onstop = () => {
    const blob = new Blob(chunks, { type: 'video/webm' });
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = 'aco_visualization.webm';
    a.click();
};

recorder.start();
// ... play through visualization ...
recorder.stop();
```

### 4. Interactive Analysis

Add controls to:
- **Highlight specific ants**: Click to track one ant's journey
- **Zoom/pan**: Examine specific regions
- **Toggle layers**: Show/hide pheromone, tours, cities
- **Annotation**: Mark interesting events (improvements, stagnation)
- **Diff view**: Compare two iterations side-by-side

---

## Architecture Summary

```
Algorithm Code
    ↓
VisualizationLogger
    ↓ (writes snapshots periodically)
JSON Files
    ↓ (served via HTTP)
HTML/JavaScript Visualizer
    ↓ (renders on Canvas)
Interactive Playback
```

**Key Benefits**:
1. ✅ **Decoupled**: Algorithm and visualizer are separate
2. ✅ **Portable**: Just HTML + JSON, runs anywhere
3. ✅ **Extensible**: Easy to add new views
4. ✅ **Debuggable**: Inspect raw JSON to understand state
5. ✅ **Shareable**: Email zip of viz_data to colleagues

---

## Contributing

To add visualization support to your own algorithm:

1. **Add VisualizationLogger** to your main class
2. **Log metadata** (cities, config) once at start
3. **Start snapshots** at regular intervals
4. **Add relevant state** (pheromone, tours, decisions, etc.)
5. **End snapshots** to write to disk
6. **Close logger** at end of run
7. **Create custom HTML visualizer** for your algorithm's unique features

See `AcoTspMainViz.java` as reference implementation.

---

## License

MIT License - do whatever you want with this code!

## Credits

Built for TSP algorithm research and education.
