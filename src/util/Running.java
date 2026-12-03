package util;

import java.util.concurrent.atomic.AtomicLong;

/**
 * Threads that are already started, and the per-worker completed-job counters
 * @param workers  the started worker threads
 * @param jobsDone jobs completed so far, indexed like {@code workers}
 */
public record Running(Thread[] workers, AtomicLong[] jobsDone) {}
