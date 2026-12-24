package com.finops.worker.workflow;

import io.temporal.common.InitialVersioningBehavior;
import io.temporal.workflow.ContinueAsNewOptions;
import io.temporal.workflow.Workflow;

/**
 * A workflow stays on the version of the worker that started it, so a change of its code cannot break it.
 * But it can wait for weeks, and the old version would have to run just as long. So after every pause it
 * moves to the new version, if there is one: it starts again there with an empty history and the same id.
 */
final class Versions {

    private Versions() {
    }

    /**
     * Does not return if the workflow moves. Signals that came before are gone then, so the workflow has
     * to look into the database first when it starts again.
     */
    static void moveToNewest(Object... arguments) {
        if (Workflow.getInfo().isTargetWorkerDeploymentVersionChanged()) {
            Workflow.continueAsNew(ContinueAsNewOptions.newBuilder()
                    .setInitialVersioningBehavior(InitialVersioningBehavior.AUTO_UPGRADE).build(), arguments);
        }
    }
}
