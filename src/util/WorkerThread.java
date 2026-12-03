package util;

/** Worker thread */
public final class WorkerThread {
    private WorkerThread() { }

    /**
     * Sleeps for the given time
     * @param millis time to sleep, in milliseconds
     * @throws RuntimeException if the thread is interrupted
     */
    public static void sleep(long millis) {
        sleep(millis, 0);
    }

    /**
     * Sleeps for the given time
     * @param millis time to sleep, in milliseconds
     * @param nanos  additional nanoseconds to sleep, in the range 0-999999
     * @throws RuntimeException if the thread is interrupted
     */
    public static void sleep(long millis, int nanos) {
        try {
            Thread.sleep(millis, nanos);
        } catch (InterruptedException e) {
            throw new RuntimeException(e);
        }
    }

    /**
     * Burns CPU in a spin loop, without sleeping
     * @param millis duration of the busy wait, in milliseconds
     */
    public static void busyWait(long millis) {
        long end = System.nanoTime() + millis * 1_000_000;
        while (System.nanoTime() < end) {}
    }

    /**
     * Creates, without starting, a named daemon thread
     * @param name thread name
     * @param body code the thread will run
     * @return the new, unstarted thread
     */
    public static Thread daemon(String name, Runnable body) {
        Thread thread = new Thread(body, name);
        thread.setDaemon(true);
        return thread;
    }
}
