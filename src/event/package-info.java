/**
 * Low-overhead, structured, in-memory event recording (slide 3).
 *
 * <p>{@link debuglab.event.EventLog} is a lock-free ring buffer of {@link debuglab.event.Event}s,
 * used to build a cross-thread timeline of a failure without the timing cost of I/O logging.
 */
package event;
