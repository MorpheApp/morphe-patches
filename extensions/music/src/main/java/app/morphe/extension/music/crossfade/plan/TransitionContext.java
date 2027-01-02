/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.crossfade.plan;

public final class TransitionContext {

    public static final TransitionContext AUTO_ADVANCE = new TransitionContext(null);

    // used instead of the best scored, null lets the planner choose
    public final TransitionPlan.Candidate choice;

    private TransitionContext(TransitionPlan.Candidate choice) {
        this.choice = choice;
    }

    static TransitionContext at(TransitionPlan.Candidate found) {
        return new TransitionContext(found);
    }
}
