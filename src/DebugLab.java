import java.io.*;
import java.lang.management.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/**
 * EXAMPLE 1: DEBUGGING concurrent failures  (deck slides 3, 4, 5, 6)
 *
 * PART A  "race": an overselling bug in a stock-reservation component.
 *   java DebugLab race repeat plain    5000     slide 6  repeated execution, failure rate
 *   java DebugLab race repeat perturb  1000     slide 6  scheduling perturbation
 *   java DebugLab race repeat pause    200      slide 4  a "breakpoint" (one thread paused) changes timing
 *   java DebugLab race repeat synclog  200      slide 4  synchronous logging changes timing
 *   java DebugLab race once   perturb           slide 3  evidence report for one failure
 *   java DebugLab race record                   slide 6  record a failing run, save its schedule
 *   java DebugLab race replay schedule.txt      slide 6  replay it deterministically
 *   java DebugLab race repeat fixed    1000     the fix
 * PART B  "hang": what repeated dumps show (slide 5)
 *   java DebugLab hang deadlock | livelock | starvation | slow
 */
public class DebugLab {

    // ====== slide 3: low-overhead, structured, in-memory event recording ======
    record Event(long nanos, String thread, String what, String detail) {}
    static final Event[] ring = new Event[256];                 // fixed ring buffer: no I/O, no lock
    static final AtomicLong nextEvent = new AtomicLong();
    static void rec(String what, String detail) {
        ring[(int) (nextEvent.getAndIncrement() % ring.length)] =
            new Event(System.nanoTime(), Thread.currentThread().getName(), what, detail);
    }
    static List<Event> events() {
        return Arrays.stream(ring).filter(Objects::nonNull).sorted(Comparator.comparingLong(Event::nanos)).toList();
    }

    // ====== slide 6: scheduling control at synchronization points ======
    // OFF: nothing.  PERTURB: randomized yields and short sleeps at points.
    // RECORD/REPLAY: threads run one at a time between points; the order of hand-offs is the
    // "nondeterminism" that is recorded and later injected.
    static class Sync {
        enum Mode { OFF, PERTURB, RECORD, REPLAY }
        static Mode mode = Mode.OFF;
        static Random rnd = new Random(1);
        static final Object M = new Object();
        static final List<String> order = new ArrayList<>();    // RECORD: written, REPLAY: read
        static int pos, live;
        static String holder;
        static final Set<String> waiting = new LinkedHashSet<>();

        static void reset(Mode m, int threads, long seed) {
            mode = m; rnd = new Random(seed); live = threads; holder = null; waiting.clear(); pos = 0;
            if (m != Mode.REPLAY) order.clear();
        }
        static void point(String where) {
            String me = Thread.currentThread().getName();
            switch (mode) {
                case OFF -> { }
                case PERTURB -> { int d; synchronized (rnd) { d = rnd.nextInt(4); } if (d == 0) Thread.yield(); else if (d == 1) { try { Thread.sleep(0, 200_000); } catch (InterruptedException e) { } } }
                default -> { synchronized (M) {
                    if (me.equals(holder)) holder = null;
                    waiting.add(me);
                    schedule();
                    while (!me.equals(holder)) { try { M.wait(); } catch (InterruptedException e) { return; } }
                } }
            }
        }
        static void finish() {                                   // a thread leaves the schedule
            if (mode == Mode.OFF || mode == Mode.PERTURB) return;
            synchronized (M) { if (Thread.currentThread().getName().equals(holder)) holder = null; live--; schedule(); }
        }
        // pick who runs next once every live thread is waiting at a point
        private static void schedule() {
            if (holder != null || waiting.size() < live || waiting.isEmpty()) return;
            String next;
            if (mode == Mode.RECORD) { next = new ArrayList<>(waiting).get(ThreadLocalRandom.current().nextInt(waiting.size())); order.add(next); }
            else { next = order.get(pos++); }
            waiting.remove(next); holder = next; M.notifyAll();
        }
    }

    // ====== PART A: the component under test ======
    static final int INITIAL_STOCK = 10, ATTEMPTS = 6;
    static int stock;
    static final Queue<String> reservations = new ConcurrentLinkedQueue<>();
    static String mode;
    static final Object LOCK = new Object();

    static void reserve(String taskId) {
        if (mode.equals("fixed")) { synchronized (LOCK) { doReserve(taskId); } } else doReserve(taskId);
    }
    static void doReserve(String taskId) {
        if (mode.equals("pause") && Thread.currentThread().getName().equals("reserve-1") && taskId.endsWith("-0")) pauseLikeBreakpoint();
        Sync.point("check");
        int s = stock;                                                           // CHECK
        rec("check", taskId + " sees stock=" + s);                                // log at decisions
        if (mode.equals("synclog")) System.err.println("[" + Thread.currentThread().getName() + "] " + taskId + " sees stock=" + s);
        if (s > 0) {
            Sync.point("act");
            int before = stock;
            stock--;                                                             // ACT (stock may have changed since the check)
            reservations.add(taskId);
            rec("act", taskId + " reserved, stock now " + stock + (before != s ? "   <-- STALE: stock was " + before + " at the act, but " + s + " at the check" : ""));
        }
    }
    static void pauseLikeBreakpoint() { try { Thread.sleep(200); } catch (InterruptedException e) { } }   // what a breakpoint does to one thread

    /** One execution of the whole scenario; returns null when correct, otherwise the symptom. */
    static String runOnce() throws Exception {
        stock = INITIAL_STOCK; reservations.clear(); nextEvent.set(0); Arrays.fill(ring, null);
        Thread[] ts = new Thread[2];
        for (int t = 0; t < 2; t++) {
            String name = "reserve-" + (t + 1);                                  // slide 3: name threads and tasks
            ts[t] = new Thread(() -> {
                Sync.point("start");
                for (int i = 0; i < ATTEMPTS; i++) { reserve(Thread.currentThread().getName() + "-order-" + i); }
                Sync.finish();
            }, name);
            ts[t].setDaemon(true);
        }
        for (Thread t : ts) t.start();
        for (Thread t : ts) t.join(10_000);
        // The symptom appears HERE, in a different stage and thread, long after the faulty interleaving:
        if (stock < 0 || reservations.size() > INITIAL_STOCK)
            return "fulfilment failed: " + reservations.size() + " reservations for " + INITIAL_STOCK + " units (stock=" + stock + ")";
        return null;
    }

    static void report(String symptom, String metaLine) {
        System.out.println("\n=== FAILURE: " + symptom);
        System.out.println("meta: " + metaLine);                                   // slide 3: execution metadata
        System.out.println("state at failure: stock=" + stock + " reservations=" + reservations);
        System.out.println("event timeline (the faulty combination is across threads, not on one line):");
        long t0 = events().isEmpty() ? 0 : events().get(0).nanos();
        for (Event e : events()) System.out.printf("  +%6d us  %-10s %-5s %s%n", (e.nanos() - t0) / 1000, e.thread(), e.what(), e.detail());
    }
    static String meta() {
        return "java=" + System.getProperty("java.version") + " cpus=" + Runtime.getRuntime().availableProcessors()
             + " mode=" + mode + " syncMode=" + Sync.mode + " stock=" + INITIAL_STOCK + " attempts/thread=" + ATTEMPTS;
    }

    static void race(String[] a) throws Exception {
        String cmd = a[1];
        if (cmd.equals("repeat")) {
            mode = a[2]; int n = Integer.parseInt(a[3]);
            Sync.reset(mode.equals("perturb") ? Sync.Mode.PERTURB : Sync.Mode.OFF, 2, 1);
            System.out.println("meta: " + meta());
            int fail = 0; long t0 = System.nanoTime();
            for (int i = 0; i < n; i++) if (runOnce() != null) fail++;
            System.out.printf("%s: %d of %d runs failed (%.2f%%), %.0f ms per run%n", mode, fail, n, 100.0 * fail / n, (System.nanoTime() - t0) / 1e6 / n);
        } else if (cmd.equals("once")) {
            mode = a[2];
            for (int i = 1; i <= 2000; i++) {
                Sync.reset(mode.equals("perturb") ? Sync.Mode.PERTURB : Sync.Mode.OFF, 2, i);
                String s = runOnce();
                if (s != null) { System.out.println("failed on attempt " + i); report(s, meta() + " seed=" + i); return; }
            }
            System.out.println("no failure in 2000 attempts: try `perturb`");
        } else if (cmd.equals("record")) {
            mode = "record";
            for (int i = 1; i <= 5000; i++) {
                Sync.reset(Sync.Mode.RECORD, 2, i);
                String s = runOnce();
                if (s != null) {
                    Files.write(Path.of("schedule.txt"), Sync.order);
                    System.out.println("failing run recorded on attempt " + i + ", " + Sync.order.size() + " hand-offs saved to schedule.txt");
                    report(s, meta()); return;
                }
            }
            System.out.println("no failure recorded");
        } else if (cmd.equals("replay")) {
            mode = "replay";
            List<String> sched = Files.readAllLines(Path.of(a[2]));
            String first = null;
            for (int i = 1; i <= 10; i++) {
                Sync.reset(Sync.Mode.REPLAY, 2, 0); Sync.order.clear(); Sync.order.addAll(sched);
                String s = runOnce();
                String sig = events().stream().map(e -> e.thread() + ":" + e.detail()).reduce("", (x, y) -> x + "|" + y);
                if (first == null) first = sig;
                System.out.printf("replay %2d: %s ; same event sequence as replay 1: %b%n", i, s == null ? "no failure" : s, sig.equals(first));
            }
        }
    }

    // ====== PART B: what repeated dumps show (slide 5) ======
    static final ThreadMXBean mx = ManagementFactory.getThreadMXBean();
    static final int WORKERS = 3; static final double EXPECTED_JOBS_PER_S = 50;     // healthy: a 20 ms job
    static final AtomicLong[] done = { new AtomicLong(), new AtomicLong(), new AtomicLong() };
    static Thread[] ws;
    static void busy(long ms) { long end = System.nanoTime() + ms * 1_000_000; while (System.nanoTime() < end) { } }
    static void nap(long ms) { try { Thread.sleep(ms); } catch (InterruptedException e) { } }

    static Thread worker(int i, Runnable body) {
        Thread t = new Thread(body, "worker-" + (i + 1)); t.setDaemon(true); return t;     // named threads
    }
    static void downstreamDown() throws IOException { throw new IOException("503 from downstream"); }

    static void hang(String kind) throws Exception {
        Object A = new Object(), B = new Object();
        SynchronousQueue<Integer> q = new SynchronousQueue<>(false);    // unfair (LIFO) hand-off
        switch (kind) {
            case "deadlock" -> { ws = new Thread[]{ worker(0, () -> { while (true) synchronized (A) { nap(20); synchronized (B) { done[0].incrementAndGet(); } } }),
                                                    worker(1, () -> { while (true) synchronized (B) { nap(20); synchronized (A) { done[1].incrementAndGet(); } } }) }; }
            case "livelock" -> { ws = new Thread[]{ worker(0, () -> retryForever(0)), worker(1, () -> retryForever(1)) }; }
            case "starvation" -> {
                ws = new Thread[WORKERS];
                for (int i = 0; i < WORKERS; i++) { int k = i; ws[i] = worker(i, () -> { try { while (true) { q.take(); done[k].incrementAndGet(); } } catch (InterruptedException e) { } }); }
                Thread p = new Thread(() -> { try { for (int i = 0; ; i++) { q.put(i); nap(1); } } catch (InterruptedException e) { } }, "producer"); p.setDaemon(true);
                for (Thread t : ws) { t.start(); nap(50); }               // workers queue up in order 1,2,3
                p.start(); ws = new Thread[]{ ws[0], ws[1], ws[2] }; classify(kind); return;
            }
            case "slow" -> { ws = new Thread[]{ worker(0, () -> slowJobs(0)), worker(1, () -> slowJobs(1)) }; }
            default -> throw new IllegalArgumentException(kind);
        }
        for (Thread t : ws) t.start();
        classify(kind);
    }
    static void retryForever(int i) {               // retry loop: no back-off, no limit
        while (true) { try { downstreamDown(); done[i].incrementAndGet(); } catch (IOException e) { /* try again immediately */ } }
    }
    static void slowJobs(int i) { while (true) { for (int s = 0; s < 4; s++) { nap(90); busy(10); } done[i].incrementAndGet(); } }   // 400 ms per job

    /** Four dumps 500 ms apart, then the rule from the slide. */
    static void classify(String kind) throws Exception {
        nap(1000);
        int N = 4, T = ws.length;
        String[][] stack = new String[N][T]; String[][] state = new String[N][T]; long[][] cpu = new long[N][T]; long[][] jobs = new long[N][T];
        for (int s = 0; s < N; s++) {
            for (int t = 0; t < T; t++) {
                ThreadInfo ti = mx.getThreadInfo(ws[t].threadId(), 6);
                state[s][t] = ti.getThreadState().toString();
                StringBuilder sb = new StringBuilder();
                for (StackTraceElement e : ti.getStackTrace()) sb.append(e.getClassName()).append('.').append(e.getMethodName()).append(':').append(e.getLineNumber()).append(' ');
                stack[s][t] = sb.toString(); cpu[s][t] = mx.getThreadCpuTime(ws[t].threadId()) / 1_000_000; jobs[s][t] = done[t].get();
            }
            if (s < N - 1) nap(500);
        }
        System.out.printf("%d dumps, 500 ms apart.%n%-10s %-34s %8s %6s %s%n", N, "thread", "states seen", "cpu_ms", "jobs", "distinct stacks");
        long totalJobs = 0, totalCpu = 0; boolean allWaiting = true, anyStarved = false, allSameStack = true; int maxDistinct = 1;
        for (int t = 0; t < T; t++) {
            Set<String> st = new TreeSet<>(), sk = new HashSet<>();
            for (int s = 0; s < N; s++) { st.add(state[s][t]); sk.add(stack[s][t]); }
            long dj = jobs[N - 1][t] - jobs[0][t], dc = cpu[N - 1][t] - cpu[0][t];
            totalJobs += dj; totalCpu += dc;
            boolean waiting = !st.contains("RUNNABLE") ;
            allWaiting &= waiting; allSameStack &= sk.size() == 1; maxDistinct = Math.max(maxDistinct, sk.size()); if (dj == 0) anyStarved = true;
            System.out.printf("%-10s %-34s %8d %6d %d%n", ws[t].getName(), st, dc, dj, sk.size());
        }
        long[] dead = mx.findDeadlockedThreads();
        double rate = totalJobs / 1.5 / T;
        String verdict;
        if (totalJobs == 0 && allWaiting && totalCpu < 100 && allSameStack) verdict = "DEADLOCK: no progress, same threads blocked on the same stacks in every dump, idle CPU" + (dead != null ? " (JVM also reports a cycle of " + dead.length + " threads)" : "");
        else if (totalJobs == 0 && totalCpu > 500) verdict = "LIVELOCK: threads RUNNABLE and burning CPU but no useful progress (distinct stacks across the dumps: " + maxDistinct + ")";
        else if (totalJobs > 0 && anyStarved) verdict = "STARVATION: some threads make progress while others stay blocked and never get the resource";
        else if (totalJobs > 0 && rate < 0.5 * EXPECTED_JOBS_PER_S) verdict = String.format("SLOWNESS: every thread progresses (%.1f jobs/s per thread vs %.0f healthy), no thread is stuck: look at what they spend time on (here CPU is low, so waiting on I/O)", rate, EXPECTED_JOBS_PER_S);
        else verdict = "nothing abnormal";
        System.out.println("\nclassification: " + verdict + "\nexpected by this scenario: " + kind.toUpperCase());
        System.out.println("\nstack of " + ws[0].getName() + " in dump 1: " + stack[0][0]);
    }

    public static void main(String[] a) throws Exception {
        if (a.length < 2) { System.out.println("see the usage in the file header"); return; }
        if (a[0].equals("race")) race(a); else hang(a[1]);
        System.exit(0);
    }
}
