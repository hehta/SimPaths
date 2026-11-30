package simpaths.intervention;

import simpaths.experiment.SimPathsStart;

/**
 * singlerun.jar entry point: SimPathsStart, plus the NEET intervention when the config file (-config, default
 * default.yml) has an {@code intervention_args} block. Only that block is read: single runs take their model
 * settings from the GUI or defaults, as before. Without the block it behaves exactly like SimPathsStart.
 */
public final class NeetSingleRun {

    private NeetSingleRun() {}

    public static void main(String[] args) {
        NeetLauncher.Config cfg = NeetLauncher.readConfig(args);
        if (cfg != null) NeetLauncher.install(cfg);
        SimPathsStart.main(NeetLauncher.withoutConfigArg(args));   // SimPathsStart rejects unknown options
    }
}
