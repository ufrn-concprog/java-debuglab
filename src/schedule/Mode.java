package schedule;

/** Behavior mode of the scheduling layer, i.e., how threads are controlled at each scheduling point */
public enum Mode {
    /** Nothing done */
    OFF,

    /** Randomly yields and sleeps briefly at each scheduling point to expose different interleavings */
    PERTURB,

    /** Runs threads one at a time between points and records the order of hand-offs */
    RECORD,

    /** Runs threads one at a time between points, reproducing a previously recorded order of hand-offs. */
    REPLAY
}
