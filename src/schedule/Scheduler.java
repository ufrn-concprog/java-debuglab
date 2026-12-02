package schedule;

import util.WorkerThread;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Slide 6: scheduling control at synchronization points.
 *
 * OFF:     nothing.
 * PERTURB: randomized yields and short sleeps at each point.
 * RECORD / REPLAY: threads run one at a time between points. The order of hand-offs is the
 *          "nondeterminism" that is recorded (RECORD) and later injected (REPLAY).
 */
public final class Scheduler {
    public enum Mode { OFF, PERTURB, RECORD, REPLAY }

    private static final Object MONITOR = new Object();
    private static final Random random = new Random();

    public static Mode mode = Mode.OFF;
    /** RECORD: written by the scheduler. REPLAY: read by the scheduler. */
    public static final List<String> handOffOrder = new ArrayList<>();

    // Guarded by MONITOR (RECORD / REPLAY only)
    private static final Set<String> waiting = new LinkedHashSet<>();
    private static int replayPosition;
    private static int liveThreads;
    private static String runningThread;

    private Scheduler() { }

    public static void reset(Mode newMode, int threads, long seed) {
        mode = newMode;
        random.setSeed(seed);
        liveThreads = threads;
        runningThread = null;
        waiting.clear();
        replayPosition = 0;
        if (newMode != Mode.REPLAY) handOffOrder.clear();
    }

    /** Called by each thread at the places where an interleaving may matter. */
    public static void point() {
        switch (mode) {
            case OFF -> { }
            case PERTURB -> perturb();
            case RECORD, REPLAY -> waitForTurn();
        }
    }

    /** Called by a thread when it will reach no more points. */
    public static void finish() {
        if (mode == Mode.OFF || mode == Mode.PERTURB) return;
        synchronized (MONITOR) {
            releaseIfRunning(currentThreadName());
            liveThreads--;
            scheduleNext();
        }
    }

    private static void perturb() {
        switch (random.nextInt(4)) {
            case 0 -> Thread.yield();
            case 1 -> WorkerThread.sleep(0, 200_000);
            default -> { }
        }
    }

    private static void waitForTurn() {
        String me = currentThreadName();
        synchronized (MONITOR) {
            releaseIfRunning(me);
            waiting.add(me);
            scheduleNext();
            while (!me.equals(runningThread)) {
                try {
                    MONITOR.wait();
                } catch (InterruptedException e) {
                    return;
                }
            }
        }
    }

    private static void releaseIfRunning(String thread) {
        if (thread.equals(runningThread)) runningThread = null;
    }

    /** Once every live thread is waiting at a point, picks who runs next. */
    private static void scheduleNext() {
        boolean everyoneWaiting = waiting.size() >= liveThreads && !waiting.isEmpty();
        if (runningThread != null || !everyoneWaiting) return;

        String next;
        if (mode == Mode.RECORD) {
            next = new ArrayList<>(waiting).get(ThreadLocalRandom.current().nextInt(waiting.size()));
            handOffOrder.add(next);
        } else {
            next = handOffOrder.get(replayPosition++);
        }
        waiting.remove(next);
        runningThread = next;
        MONITOR.notifyAll();
    }

    private static String currentThreadName() {
        return Thread.currentThread().getName();
    }
}
