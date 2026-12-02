package event;

/**
 * One structured entry of the in-memory event log (slide 3).
 *
 * @param nanos  {@link System#nanoTime()} when the event was recorded
 * @param thread name of the recording thread
 * @param what   short event kind, e.g. {@code check} or {@code act}
 * @param detail human-readable description of the event
 */
public record Event(long nanos, String thread, String what, String detail) {}
