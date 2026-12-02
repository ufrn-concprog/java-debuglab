package event;

import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;

/** Slide 3: fixed-size ring buffer; recording does no I/O and takes no lock. */
public final class EventLog {
    private static final Event[] ring = new Event[256];
    private static final AtomicLong nextSlot = new AtomicLong();

    private EventLog() { }

    public static void record(String what, String detail) {
        int slot = (int) (nextSlot.getAndIncrement() % ring.length);
        ring[slot] = new Event(System.nanoTime(), Thread.currentThread().getName(), what, detail);
    }

    /** Surviving events in chronological order. */
    public static List<Event> events() {
        return Arrays.stream(ring)
                .filter(Objects::nonNull)
                .sorted(Comparator.comparingLong(Event::nanos))
                .toList();
    }

    public static void clear() {
        nextSlot.set(0);
        Arrays.fill(ring, null);
    }
}
