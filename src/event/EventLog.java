package event;

import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;

/** A fixed-size ring buffer; recording does no I/O and takes no lock. */
public final class EventLog {

    /** A fixed-size ring buffer */
    private static final Event[] ring = new Event[256];

    /** The next slot to record an event */
    private static final AtomicLong nextSlot = new AtomicLong();

    private EventLog() { }

    /**
     * Record an event, stamped with the current time and thread name; the oldest entries are overwritten when full
     * @param what   short event kind
     * @param detail human-readable description
     */
    public static void record(String what, String detail) {
        int slot = (int) (nextSlot.getAndIncrement() % ring.length);
        ring[slot] = new Event(System.nanoTime(), Thread.currentThread().getName(), what, detail);
    }

    /**
     * Return surviving events in chronological order
     * @return surviving events in chronological order
     */
    public static List<Event> events() {
        return Arrays.stream(ring)
                .filter(Objects::nonNull)
                .sorted(Comparator.comparingLong(Event::nanos))
                .toList();
    }

    /** Clear the event log */
    public static void clear() {
        nextSlot.set(0);
        Arrays.fill(ring, null);
    }
}
