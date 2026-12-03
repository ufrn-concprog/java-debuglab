package schedule;

import util.WorkerThread;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

/** Scheduling control at synchronization points */
public final class Scheduler {

    /** Random number generator */
    private static final Random random = new Random();

    /** Behavior mode */
    public static Mode mode = Mode.OFF;

    /** {@code RECORD}: written by the scheduler; {@code REPLAY} mode: read by the scheduler */
    public static final List<String> handOffOrder = new ArrayList<>();

    /** Synchronization object */
    private static final Object MONITOR = new Object();

    /** Names of the threads blocked at a point, waiting for their turn */
    private static final Set<String> waiting = new LinkedHashSet<>();

    /** {@code REPLAY} mode: index of the next entry of {@link #handOffOrder} to consume */
    private static int replayPosition;

    /** Number of threads that have not yet called {@link #finish()} */
    private static int liveThreads;

    /** Name of the thread currently allowed to run, or {@code null} if none */
    private static String runningThread;

    private Scheduler() {}

    /**
     * Reset the scheduler; the hand-off order is kept only in {@code REPLAY} mode
     * @param newMode behavior mode
     * @param threads number of threads that will reach points
     * @param seed    seed of the random generator used in {@code PERTURB} mode
     */
    public static void reset(Mode newMode, int threads, long seed) {
        mode = newMode;
        random.setSeed(seed);
        liveThreads = threads;
        runningThread = null;
        waiting.clear();
        replayPosition = 0;
        if (newMode != Mode.REPLAY) handOffOrder.clear();
    }

    /** Called by each thread at the places where an interleaving may matter, emulating a breakpoint */
    public static void point() {
        switch (mode) {
            case OFF -> {}
            case PERTURB -> perturb();
            case RECORD, REPLAY -> waitForTurn();
        }
    }

    /** Called by a thread when it will reach no more points */
    public static void finish() {
        if (mode == Mode.OFF || mode == Mode.PERTURB) return;
        synchronized (MONITOR) {
            releaseIfRunning(currentThreadName());
            liveThreads--;
            scheduleNext();
        }
    }

    /** In {@code PERTURB} mode, randomly yields, sleeps briefly, or does nothing, to perturb the thread interleaving */
    private static void perturb() {
        switch (random.nextInt(4)) {
            case 0 -> Thread.yield();
            case 1 -> WorkerThread.sleep(0, 200_000);
            default -> { }
        }
    }

    /**
     * In {@code RECORD} and {@code REPLAY} modes, releases the turn held by the current thread, registers it as
     * waiting, and blocks until the scheduler hands the turn to it. Returns early if the thread is interrupted.
     */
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

    /**
     * Releases the running thread if it is the same as the given thread
     * @param thread the thread to release
     */
    private static void releaseIfRunning(String thread) {
        if (thread.equals(runningThread)) runningThread = null;
    }

    /** Once every live thread is waiting at a point, picks who runs next */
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

    /**
     * Returns the name of the current thread
     * @return the name of the current thread
     */
    private static String currentThreadName() {
        return Thread.currentThread().getName();
    }
}
