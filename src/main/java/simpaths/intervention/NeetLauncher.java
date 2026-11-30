package simpaths.intervention;

import microsim.engine.EngineListener;
import microsim.engine.MultiRun;
import microsim.engine.SimulationEngine;
import microsim.engine.SimulationManager;
import microsim.event.SystemEventType;
import org.yaml.snakeyaml.Yaml;
import simpaths.model.SimPathsModel;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/** Start-up code shared by NeetSingleRun and NeetMultiRun. */
final class NeetLauncher {

    /** The {@code intervention_args} block of the YAML config file. */
    record Config(int startYear, boolean returnToWork, boolean mcsShock, double mcsShockSize) {}

    private NeetLauncher() {}

    /** Value after {@code -config} (first occurrence, as in SimPathsMultiRun), or null when not given. */
    static String configArg(String[] args) {
        for (int i = 0; i < args.length - 1; i++) {
            if (args[i].equals("-config")) return args[i + 1];
        }
        return null;
    }

    /** {@code args} without {@code -config <file>}, which SimPathsStart's command-line parser rejects. */
    static String[] withoutConfigArg(String[] args) {
        List<String> rest = new ArrayList<>(Arrays.asList(args));
        int i = rest.indexOf("-config");
        if (i >= 0 && i < rest.size() - 1) rest.subList(i, i + 2).clear();
        return rest.toArray(String[]::new);
    }

    /**
     * Reads {@code intervention_args} from config/&lt;file named by -config, default default.yml&gt;.
     * Returns null when the block is absent, in which case SimPaths runs unchanged.
     */
    static Config readConfig(String[] args) {
        String explicit = configArg(args);
        Path path = Path.of("config", explicit != null ? explicit : "default.yml");
        if (Files.notExists(path)) {
            if (explicit != null) throw new IllegalArgumentException("Config file " + path + " not found");
            return null;
        }
        try (InputStream in = Files.newInputStream(path)) {
            Object root = new Yaml().load(in);
            if (!(root instanceof Map<?, ?> config) || !(config.get("intervention_args") instanceof Map<?, ?> block))
                return null;
            if (!(block.get("neetStartYear") instanceof Number startYear))
                throw new IllegalArgumentException("intervention_args.neetStartYear (a year) is required in " + path);
            return new Config(startYear.intValue(),
                    Boolean.TRUE.equals(block.get("neetReturnToWork")),
                    Boolean.TRUE.equals(block.get("neetMcsShock")),
                    block.get("neetMcsShockSize") instanceof Number size ? size.doubleValue() : 0.);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Adds a NeetInterventionManager to every engine SimPaths sets up from now on. Call before SimPaths' main. */
    static void install(Config cfg) {
        SimulationEngine.getInstance().addEngineListener(new Installer(cfg));
    }

    /**
     * Fires when an engine's experiment builder has added SimPathsModel and its collector, before any manager is
     * built, so the intervention manager is built last and can extend the model's schedule.
     */
    private record Installer(Config cfg) implements EngineListener {

        @Override
        public void onEngineEvent(SystemEventType event) {
            if (event != SystemEventType.Setup) return;
            SimulationEngine engine = SimulationEngine.getInstance();   // during a multirun, the current run's engine
            // A multirun builds a new engine for each run and copies the builder's engine listeners onto it.
            if (engine.getExperimentBuilder() instanceof MultiRun multiRun && !multiRun.getEngineListeners().contains(this))
                multiRun.getEngineListeners().add(this);
            SimulationManager[] managers = engine.getModelArray();
            if (Arrays.stream(managers).anyMatch(NeetInterventionManager.class::isInstance)) return;
            SimPathsModel model = Arrays.stream(managers)
                    .filter(SimPathsModel.class::isInstance).map(SimPathsModel.class::cast).findFirst()
                    .orElseThrow(() -> new IllegalStateException("NEET intervention: no SimPathsModel in the engine"));
            engine.addSimulationManager(new NeetInterventionManager(model, cfg));
        }
    }
}
