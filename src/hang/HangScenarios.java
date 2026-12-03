package hang;

import util.Running;
import util.WorkerThread;

import java.io.IOException;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.atomic.AtomicLong;

/** Each scenario starts its worker threads and counts the jobs they complete */
public final class HangScenarios {

    /** Number of workers in the starvation scenario */
    private static final int MAX_WORKERS = 3;

    /** Completed jobs per worker */
    private final AtomicLong[] jobsDone = { new AtomicLong(), new AtomicLong(), new AtomicLong() };

    private HangScenarios() { }

    /**
     * Creates the workers of a scenario and starts them
     * @param kind one of {@code deadlock}, {@code livelock}, {@code starvation}, {@code slow}
     * @return the running workers and their job counters
     * @throws IllegalArgumentException if the scenario is unknown
     */
    public static Running start(String kind) {
        return new HangScenarios().startScenario(kind);
    }

    /**
     * Builds the workers for the scenario and starts them, unless the scenario starts them itself
     * @param kind one of {@code deadlock}, {@code livelock}, {@code starvation}, or {@code slow}
     */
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

    /**
     * Creates a daemon thread named {@code worker-<index+1>}
     * @param index  worker index
     * @param body   the thread body
     * @return       the created thread
     */
    private static Thread worker(int index, Runnable body) {
        return WorkerThread.daemon("worker-" + (index + 1), body);         // named threads
    }

    /**
     * Two workers take the same two locks in opposite order
     * @return deadlocked threads
     */
    private Thread[] deadlockWorkers() {
        Object lockA = new Object(), lockB = new Object();
        return new Thread[] {
                worker(0, () -> lockInOrder(0, lockA, lockB)),
                worker(1, () -> lockInOrder(1, lockB, lockA)) };
    }

    /**
     * Repeatedly takes two locks in the given order, pausing between them so that opposite orders deadlock
     * @param index  worker index
     * @param first  lock taken first
     * @param second lock taken second
     */
    @SuppressWarnings("InfiniteLoopStatement")
    private void lockInOrder(int index, Object first, Object second) {
        while (true) {
            synchronized (first) {
                WorkerThread.sleep(20);
                synchronized (second) { jobsDone[index].incrementAndGet(); }
            }
        }
    }

    /**
     * Workers wait on an unfair (LIFO) hand-off queue, so the first one queued is never served
     * @return starved threads
     */
    private Thread[] starvationWorkers() {
        SynchronousQueue<Integer> queue = new SynchronousQueue<>(false);
        Thread[] workers = new Thread[MAX_WORKERS];
        for (int i = 0; i < MAX_WORKERS; i++) {
            int index = i;
            workers[i] = worker(i, () -> consume(index, queue));
        }
        Thread producer = WorkerThread.daemon("producer", () -> produce(queue));

        for (Thread w : workers) {          // workers queue up in order 1,2,3
            w.start();
            WorkerThread.sleep(50);
        }
        producer.start();
        return workers;
    }

    /**
     * Takes items from the queue forever, counting each as a job
     * @param index  worker index
     * @param queue  the queue
     */
    @SuppressWarnings("InfiniteLoopStatement")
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

    /**
     * Offers items to the queue forever, one at a time
     * @param queue  the queue
     */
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

    /**
     * Retry loop with no back-off and no limit
     * @param index  worker index
     */
    @SuppressWarnings("InfiniteLoopStatement")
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

    /**
     * Simulates a downstream service that always fails
     * @throws IOException Exception
     */
    private static void callDownstream() throws IOException {
        throw new IOException("503 from downstream");
    }

    /**
     * 400 ms per job, almost all of it waiting
     * @param index  worker index
     */
    @SuppressWarnings("InfiniteLoopStatement")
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
