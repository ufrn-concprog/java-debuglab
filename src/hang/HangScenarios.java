package hang;

import util.WorkerThread;

import java.io.IOException;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.atomic.AtomicLong;

/** PART B scenarios: each starts its worker threads and counts the jobs they complete. */
public final class HangScenarios {
    /**
     * Threads that are already started, and the per-worker completed-job counters.
     *
     * @param workers  the started worker threads
     * @param jobsDone jobs completed so far, indexed like {@code workers}
     */
    public record Running(Thread[] workers, AtomicLong[] jobsDone) {}

    private static final int MAX_WORKERS = 3;

    private final AtomicLong[] jobsDone = { new AtomicLong(), new AtomicLong(), new AtomicLong() };

    private HangScenarios() { }

    public static Running start(String kind) {
        return new HangScenarios().startScenario(kind);
    }

    private Running startScenario(String kind) {
        Thread[] workers = switch (kind) {
            case "deadlock" -> deadlockWorkers();
            case "livelock" -> new Thread[] {
                    worker(0, () -> retryForever(0)),
                    worker(1, () -> retryForever(1)) };
            case "starvation" -> starvationWorkers();
            case "slow" -> new Thread[] {
                    worker(0, () -> slowJobs(0)),
                    worker(1, () -> slowJobs(1)) };
            default -> throw new IllegalArgumentException(kind);
        };
        if (!kind.equals("starvation")) {                             // starvation staggers its own start-up
            for (Thread t : workers) t.start();
        }
        return new Running(workers, jobsDone);
    }

    private static Thread worker(int index, Runnable body) {
        return WorkerThread.daemon("worker-" + (index + 1), body);         // named threads
    }

    /** Two workers take the same two locks in opposite order. */
    private Thread[] deadlockWorkers() {
        Object lockA = new Object(), lockB = new Object();
        return new Thread[] {
                worker(0, () -> lockInOrder(0, lockA, lockB)),
                worker(1, () -> lockInOrder(1, lockB, lockA)) };
    }

    private void lockInOrder(int index, Object first, Object second) {
        while (true) {
            synchronized (first) {
                WorkerThread.sleep(20);
                synchronized (second) { jobsDone[index].incrementAndGet(); }
            }
        }
    }

    /** Workers wait on an unfair (LIFO) hand-off queue, so the first one queued is never served. */
    private Thread[] starvationWorkers() {
        SynchronousQueue<Integer> queue = new SynchronousQueue<>(false);
        Thread[] workers = new Thread[MAX_WORKERS];
        for (int i = 0; i < MAX_WORKERS; i++) {
            int index = i;
            workers[i] = worker(i, () -> consume(index, queue));
        }
        Thread producer = WorkerThread.daemon("producer", () -> produce(queue));

        for (Thread w : workers) {                                    // workers queue up in order 1,2,3
            w.start();
            WorkerThread.sleep(50);
        }
        producer.start();
        return workers;
    }

    private void consume(int index, SynchronousQueue<Integer> queue) {
        try {
            while (true) {
                queue.take();
                jobsDone[index].incrementAndGet();
            }
        } catch (InterruptedException e) {
            throw new RuntimeException(e);
        }
    }

    private static void produce(SynchronousQueue<Integer> queue) {
        try {
            for (int i = 0; ; i++) {
                queue.put(i);
                WorkerThread.sleep(1);
            }
        } catch (InterruptedException e) {
            throw new RuntimeException(e);
        }
    }

    /** Retry loop with no back-off and no limit. */
    private void retryForever(int index) {
        while (true) {
            try {
                callDownstream();
                jobsDone[index].incrementAndGet();
            } catch (IOException e) {
                // try again immediately
            }
        }
    }

    private static void callDownstream() throws IOException {
        throw new IOException("503 from downstream");
    }

    /** 400 ms per job, almost all of it waiting. */
    private void slowJobs(int index) {
        while (true) {
            for (int step = 0; step < 4; step++) {
                WorkerThread.sleep(90);
                WorkerThread.busyWait(10);
            }
            jobsDone[index].incrementAndGet();
        }
    }
}
