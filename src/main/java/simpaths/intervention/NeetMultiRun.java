package simpaths.intervention;

import simpaths.experiment.SimPathsMultiRun;

/**
 * multirun.jar entry point: SimPathsMultiRun, plus the NEET intervention when the -config file has an
 * {@code intervention_args} block. Without the block it behaves exactly like SimPathsMultiRun.
 */
public final class NeetMultiRun {

    private NeetMultiRun() {}

    public static void main(String[] args) {
        NeetLauncher.Config cfg = NeetLauncher.readConfig(args);
        if (cfg != null) NeetLauncher.install(cfg);
        SimPathsMultiRun.main(args);
    }
}
