package race;

import event.Event;
import event.EventLog;
import schedule.Mode;
import schedule.Scheduler;
import util.WorkerThread;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.stream.Collectors;

/**
 * Stock reservation component with a check-then-act race (unless the variant is "fixed"),
 * plus the commands that hunt, report, record and replay the failure.
 */
public final class StockLab {

    /** Initial capacity of the stock */
    private static final int INITIAL_STOCK = 10;

    /** Number of worker threads */
    private static final int THREADS = 2;

    /** Number of attempts per thread */
    private static final int ATTEMPTS_PER_THREAD = 6;

    /** Maximum number of attempts per reservation */
    private static final int MAX_ATTEMPTS_ONCE = 2000;

    /** Maximum number of attempts to record a failure */
    private static final int MAX_ATTEMPTS_RECORD = 5000;

    /** Number of replays */
    private static final int REPLAYS = 10;

    /** Path to the schedule file */
    private static final Path SCHEDULE_FILE = Path.of("schedule.txt");

    /** Current stock */
    private static int stock;

    /** Queue of reservations */
    private static final Queue<String> reservations = new ConcurrentLinkedQueue<>();

    /**
     * Variant of the experiment; one of {@code plain}, {@code perturb}, {@code pause}, {@code synclog},
     * {@code fixed}, {@code record}, or {@code replay}
     */
    private static String variant;

    /** Lock object for synchronization */
    private static final Object LOCK = new Object();

    private StockLab() { }

    /**
     * Reserves one unit of stock for the given task; in the "fixed" variant the whole
     * check-then-act is serialized by a lock
     * @param taskId identifier of the order making the reservation
     */
    public static void reserve(String taskId) {
        if (variant.equals("fixed")) {
            synchronized (LOCK) { doReserve(taskId); }
        } else {
            doReserve(taskId);
        }
    }

    /**
     * Performs the unsynchronized check-then-act: checks that stock is available, then decrements it,
     * with scheduling points in between where another thread may interleave
     * @param taskId identifier of the order making the reservation
     */
    public static void doReserve(String taskId) {
        if (variant.equals("pause") && isFirstOrderOfThread("reserve-1", taskId)) {
            // what a breakpoint does to one thread
            WorkerThread.sleep(200);
        }
        Scheduler.point();
        int seenAtCheck = stock;    // CHECK
        EventLog.record("check", taskId + " sees stock=" + seenAtCheck);    // log at decisions
        if (variant.equals("synclog")) {
            System.err.println("[" + Thread.currentThread().getName() + "] " + taskId + " sees stock=" + seenAtCheck);
        }
        if (seenAtCheck <= 0) return;

        Scheduler.point();
        int seenAtAct = stock;
        stock--;    // ACT (stock may have changed since the check)
        reservations.add(taskId);
        String stale = seenAtAct != seenAtCheck
                ? "   <-- STALE: stock was " + seenAtAct + " at the act, but " + seenAtCheck + " at the check"
                : "";
        EventLog.record("act", taskId + " reserved, stock now " + stock + stale);
    }

    /**
     * Checks whether the current thread has the given name and the task is its first order
     * @param threadName expected name of the current thread
     * @param taskId identifier of the order
     * @return true if both conditions hold
     */
    private static boolean isFirstOrderOfThread(String threadName, String taskId) {
        return Thread.currentThread().getName().equals(threadName) && taskId.endsWith("-0");
    }

    /**
     * Runs the whole scenario once
     * @return null when correct, otherwise the symptom
     * @throws InterruptedException if interrupted while waiting for the worker threads
     */
    public static String runOnce() throws InterruptedException {
        stock = INITIAL_STOCK;
        reservations.clear();
        EventLog.clear();

        Thread[] threads = new Thread[THREADS];
        for (int i = 0; i < THREADS; i++) {
            threads[i] = WorkerThread.daemon("reserve-" + (i + 1), StockLab::reserveBatch);
        }
        for (Thread t : threads) t.start();
        for (Thread t : threads) t.join(10_000);

        // The symptom appears here, in a different stage and thread, long after the faulty interleaving
        if (stock < 0 || reservations.size() > INITIAL_STOCK) {
            return "fulfillment failed: " + reservations.size() + " reservations for "
                    + INITIAL_STOCK + " units (stock=" + stock + ")";
        }
        return null;
    }

    /** Body of each worker thread: attempts a fixed number of reservations, then signals the scheduler it is done */
    private static void reserveBatch() {
        Scheduler.point();
        String threadName = Thread.currentThread().getName();
        for (int i = 0; i < ATTEMPTS_PER_THREAD; i++) {
            reserve(threadName + "-order-" + i);
        }
        Scheduler.finish();
    }

    /**
     * Prints the failure, its metadata, the final state, and the timeline of recorded events
     * @param symptom description of the observed failure
     * @param metaLine execution metadata line
     */
    public static void report(String symptom, String metaLine) {
        System.out.println("\n=== FAILURE: " + symptom);
        System.out.println("meta: " + metaLine);                         // slide 3: execution metadata
        System.out.println("state at failure: stock=" + stock + " reservations=" + reservations);
        System.out.println("event timeline (the faulty combination is across threads, not on one line):");
        List<Event> events = EventLog.events();
        long start = events.isEmpty() ? 0 : events.getFirst().nanos();
        for (Event e : events) {
            System.out.printf("  +%6d us  %-10s %-5s %s%n", (e.nanos() - start) / 1000, e.thread(), e.what(), e.detail());
        }
    }

    /**
     * Describes the execution environment and experiment configuration
     * @return a single line of key=value metadata
     */
    public static String meta() {
        return "java=" + System.getProperty("java.version")
                + " cpus=" + Runtime.getRuntime().availableProcessors()
                + " mode=" + variant
                + " syncMode=" + Scheduler.mode
                + " stock=" + INITIAL_STOCK
                + " attempts/thread=" + ATTEMPTS_PER_THREAD;
    }

    /**
     * Dispatches a race command: {@code repeat <variant> <runs>}, {@code once <variant>},
     * {@code record}, or {@code replay <scheduleFile>}
     * @param args command-line arguments; {@code args[1]} is the command
     * @throws Exception if the command fails
     * @throws IllegalArgumentException if the command is unknown
     */
    public static void run(String[] args) throws Exception {
        switch (args[1]) {
            case "repeat" -> repeat(args[2], Integer.parseInt(args[3]));
            case "once" -> once(args[2]);
            case "record" -> record();
            case "replay" -> replay(args[2]);
            default -> throw new IllegalArgumentException("unknown race command: " + args[1]);
        }
    }

    /**
     * Returns the scheduler mode used by a variant
     * @param variant name of the variant
     * @return {@code PERTURB} for "perturb", otherwise {@code OFF}
     */
    private static Mode schedulerModeFor(String variant) {
        return variant.equals("perturb") ? Mode.PERTURB : Mode.OFF;
    }

    /**
     * Runs the scenario many times and prints the failure rate and average time per run
     * @param variantName name of the variant
     * @param runs number of times to run the scenario
     * @throws Exception if an error occurs during the scenario runs
     */
    private static void repeat(String variantName, int runs) throws Exception {
        variant = variantName;
        Scheduler.reset(schedulerModeFor(variant), THREADS, 1);
        System.out.println("meta: " + meta());

        int failures = 0;
        long start = System.nanoTime();
        for (int i = 0; i < runs; i++) {
            if (runOnce() != null) failures++;
        }
        double msPerRun = (System.nanoTime() - start) / 1e6 / runs;
        System.out.printf("%s: %d of %d runs failed (%.2f%%), %.0f ms per run%n",
                variant, failures, runs, 100.0 * failures / runs, msPerRun);
    }

    /**
     * Runs the scenario with increasing seeds until a failure occurs, then reports it
     * @param variantName name of the variant
     * @throws Exception if an error occurs during the scenario runs
     */
    private static void once(String variantName) throws Exception {
        variant = variantName;
        for (int attempt = 1; attempt <= MAX_ATTEMPTS_ONCE; attempt++) {
            Scheduler.reset(schedulerModeFor(variant), THREADS, attempt);
            String symptom = runOnce();
            if (symptom != null) {
                System.out.println("failed on attempt " + attempt);
                report(symptom, meta() + " seed=" + attempt);
                return;
            }
        }
        System.out.println("no failure in " + MAX_ATTEMPTS_ONCE + " attempts: try `perturb`");
    }

    /**
     * Runs in {@code RECORD} mode until a failure occurs, saves the thread hand-off order to the schedule file,
     * and reports it
     * @throws Exception if an error occurs
     */
    private static void record() throws Exception {
        variant = "record";
        for (int attempt = 1; attempt <= MAX_ATTEMPTS_RECORD; attempt++) {
            Scheduler.reset(Mode.RECORD, THREADS, attempt);
            String symptom = runOnce();
            if (symptom != null) {
                Files.write(SCHEDULE_FILE, Scheduler.handOffOrder);
                System.out.println("failing run recorded on attempt " + attempt + ", "
                        + Scheduler.handOffOrder.size() + " hand-offs saved to " + SCHEDULE_FILE);
                report(symptom, meta());
                return;
            }
        }
        System.out.println("no failure recorded");
    }

    /**
     * Replays a recorded schedule several times, checking that each replay yields the same event sequence
     * @param scheduleFile path to the recorded hand-off order
     * @throws Exception if an error occurs
     */
    private static void replay(String scheduleFile) throws Exception {
        variant = "replay";
        List<String> schedule = Files.readAllLines(Path.of(scheduleFile));
        String firstSignature = null;
        for (int i = 1; i <= REPLAYS; i++) {
            Scheduler.reset(Mode.REPLAY, THREADS, 0);
            Scheduler.handOffOrder.clear();
            Scheduler.handOffOrder.addAll(schedule);

            String symptom = runOnce();
            String signature = EventLog.events().stream()
                    .map(e -> e.thread() + ":" + e.detail())
                    .collect(Collectors.joining("|"));
            if (firstSignature == null) firstSignature = signature;
            System.out.printf("replay %2d: %s ; same event sequence as replay 1: %b%n",
                    i, symptom == null ? "no failure" : symptom, signature.equals(firstSignature));
        }
    }
}
