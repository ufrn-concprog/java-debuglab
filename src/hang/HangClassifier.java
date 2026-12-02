package hang;

import util.WorkerThread;

import java.lang.management.ManagementFactory;
import java.lang.management.ThreadInfo;
import java.lang.management.ThreadMXBean;
import java.util.HashSet;
import java.util.Set;
import java.util.TreeSet;

/** PART B diagnosis (slide 5): several thread dumps a few hundred ms apart, then the classification rule. */
public final class HangClassifier {
    static final int DUMPS = 4;
    static final long DUMP_INTERVAL_MS = 500;
    static final double OBSERVED_SECONDS = (DUMPS - 1) * DUMP_INTERVAL_MS / 1000.0;
    static final double EXPECTED_JOBS_PER_S = 50;           // healthy: a 20 ms job
    static final int STACK_DEPTH = 6;
    static final int IDLE_CPU_MS = 100;                     // total CPU below this is "idle"
    static final int BUSY_CPU_MS = 500;                     // total CPU above this is "burning CPU"

    private static final ThreadMXBean threadBean = ManagementFactory.getThreadMXBean();

    /** What one dump saw for one thread. */
    record Sample(String state, String stack, long cpuMs, long jobs) {}

    /** Progress and behaviour of one thread across all dumps. */
    record ThreadSummary(String name, Set<String> states, Set<String> stacks, long cpuMs, long jobs) {}

    private HangClassifier() { }

    public static void classify(String kind, HangScenarios.Running running) {
        Thread[] workers = running.workers();
        WorkerThread.sleep(1000);                                      // let the scenario settle

        Sample[][] samples = takeDumps(workers, running);
        ThreadSummary[] summaries = summarize(workers, samples);
        printTable(summaries);

        String verdict = verdict(summaries);
        System.out.println("\nclassification: " + verdict + "\nexpected by this scenario: " + kind.toUpperCase());
        System.out.println("\nstack of " + workers[0].getName() + " in dump 1: " + samples[0][0].stack());
    }

    // ---- sampling ----

    /** Returns samples indexed as [dump][thread]. */
    private static Sample[][] takeDumps(Thread[] workers, HangScenarios.Running running) {
        Sample[][] samples = new Sample[DUMPS][workers.length];
        for (int d = 0; d < DUMPS; d++) {
            for (int t = 0; t < workers.length; t++) {
                samples[d][t] = sample(workers[t], running.jobsDone()[t].get());
            }
            if (d < DUMPS - 1) WorkerThread.sleep(DUMP_INTERVAL_MS);
        }
        return samples;
    }

    private static Sample sample(Thread worker, long jobsDone) {
        ThreadInfo info = threadBean.getThreadInfo(worker.threadId(), STACK_DEPTH);
        StringBuilder stack = new StringBuilder();
        for (StackTraceElement frame : info.getStackTrace()) {
            stack.append(frame.getClassName()).append('.').append(frame.getMethodName())
                 .append(':').append(frame.getLineNumber()).append(' ');
        }
        long cpuMs = threadBean.getThreadCpuTime(worker.threadId()) / 1_000_000;
        return new Sample(info.getThreadState().toString(), stack.toString(), cpuMs, jobsDone);
    }

    private static ThreadSummary[] summarize(Thread[] workers, Sample[][] samples) {
        ThreadSummary[] summaries = new ThreadSummary[workers.length];
        for (int t = 0; t < workers.length; t++) {
            Set<String> states = new TreeSet<>();
            Set<String> stacks = new HashSet<>();
            for (Sample[] dump : samples) {
                states.add(dump[t].state());
                stacks.add(dump[t].stack());
            }
            Sample first = samples[0][t], last = samples[DUMPS - 1][t];
            summaries[t] = new ThreadSummary(workers[t].getName(), states, stacks,
                    last.cpuMs() - first.cpuMs(), last.jobs() - first.jobs());
        }
        return summaries;
    }

    // ---- rule ----

    private static String verdict(ThreadSummary[] threads) {
        long totalJobs = 0, totalCpu = 0;
        boolean allWaiting = true, anyStarved = false, allSameStack = true;
        int maxDistinctStacks = 1;
        for (ThreadSummary s : threads) {
            totalJobs += s.jobs();
            totalCpu += s.cpuMs();
            allWaiting &= !s.states().contains("RUNNABLE");
            allSameStack &= s.stacks().size() == 1;
            maxDistinctStacks = Math.max(maxDistinctStacks, s.stacks().size());
            anyStarved |= s.jobs() == 0;
        }
        double jobsPerSecondPerThread = totalJobs / OBSERVED_SECONDS / threads.length;
        long[] jvmDeadlocked = threadBean.findDeadlockedThreads();

        if (totalJobs == 0 && allWaiting && totalCpu < IDLE_CPU_MS && allSameStack) {
            return "DEADLOCK: no progress, same threads blocked on the same stacks in every dump, idle CPU"
                    + (jvmDeadlocked != null ? " (JVM also reports a cycle of " + jvmDeadlocked.length + " threads)" : "");
        }
        if (totalJobs == 0 && totalCpu > BUSY_CPU_MS) {
            return "LIVELOCK: threads RUNNABLE and burning CPU but no useful progress (distinct stacks across the dumps: "
                    + maxDistinctStacks + ")";
        }
        if (totalJobs > 0 && anyStarved) {
            return "STARVATION: some threads make progress while others stay blocked and never get the resource";
        }
        if (totalJobs > 0 && jobsPerSecondPerThread < 0.5 * EXPECTED_JOBS_PER_S) {
            return String.format("SLOWNESS: every thread progresses (%.1f jobs/s per thread vs %.0f healthy), "
                    + "no thread is stuck: look at what they spend time on (here CPU is low, so waiting on I/O)",
                    jobsPerSecondPerThread, EXPECTED_JOBS_PER_S);
        }
        return "nothing abnormal";
    }

    // ---- output ----

    private static void printTable(ThreadSummary[] threads) {
        System.out.printf("%d dumps, %d ms apart.%n%-10s %-34s %8s %6s %s%n",
                DUMPS, DUMP_INTERVAL_MS, "thread", "states seen", "cpu_ms", "jobs", "distinct stacks");
        for (ThreadSummary s : threads) {
            System.out.printf("%-10s %-34s %8d %6d %d%n", s.name(), s.states(), s.cpuMs(), s.jobs(), s.stacks().size());
        }
    }
}
