import hang.HangClassifier;
import hang.HangScenarios;
import race.StockLab;

/**
 * {@link DebugLab} has two independent parts, selected by the first CLI argument.
 *
 * <p><strong>A Check-then-Act Race Condition {@code race})</strong>:
 * an overselling bug in a stock reservation component ({@link race.StockLab}).</p>
 *
 * Running: {@code java DebugLab <part> <command> [arguments]}
 *
 * <pre>
 *   java DebugLab race repeat plain    5000    repeated execution, failure rate
 *   java DebugLab race repeat perturb  1000    scheduling perturbation
 *   java DebugLab race repeat pause    200     emulating a breakpoint (one thread paused) changes timing
 *   java DebugLab race repeat synclog  200     synchronous logging changes timing
 *   java DebugLab race once   perturb          evidence report for one failure
 *   java DebugLab race record                  record a failing run, save its schedule
 *   java DebugLab race replay schedule.txt     replay it deterministically
 *   java DebugLab race repeat fixed    1000    fix
 * </pre>
 *
 * <p><strong>What Repeated Thread Dumps Show ({@code hang})</strong></p>
 *
 * Running: {@code java DebugLab hang deadlock | livelock | starvation | slow}
 */
public class DebugLab {
    private DebugLab() {}

    /**
     * Entry point: runs the {@code race} part or, for any other first argument, the {@code hang} part
     * @param args {@code <part> <command> [arguments]}
     * @throws Exception if the selected part fails
     */
    public static void main(String[] args) throws Exception {
        if (args.length < 2) {
            System.out.println("see the usage in the file header");
            return;
        }
        if (args[0].equals("race")) {
            StockLab.run(args);
        } else {
            HangClassifier.classify(args[1], HangScenarios.start(args[1]));
        }
        System.exit(0);
    }
}
