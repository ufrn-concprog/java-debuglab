package schedule;

/**
 * Behavior mode
 * <ul>
 *     <li>{@code OFF}: nothing</li>
 *     <li>{@code PERTURB}: randomized yields and short sleeps at each point.</li>
 *     <li>{@code RECORD}/{@code REPLAY}: threads run one at a time between points. The order of hand-offs is the
 *     nondeterminism that is recorded ({@code RECORD}) and later injected ({@code REPLAY}).</li>
 * </ul>
 */
public enum Mode {
    OFF, PERTURB, RECORD, REPLAY
}
