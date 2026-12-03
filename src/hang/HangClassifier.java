package hang;

import util.Running;
import util.ThreadSummary;
import util.WorkerThread;

import java.lang.management.ManagementFactory;
import java.lang.management.ThreadInfo;
import java.lang.management.ThreadMXBean;
import java.util.HashSet;
import java.util.Set;
import java.util.TreeSet;

/** Several thread dumps a few hundred ms apart, then the classification rule */
public final class HangClassifier {

    /** Number of thread dumps taken */
    private static final int DUMPS = 4;

    /** Time between consecutive dumps, in milliseconds */
    private static final long DUMP_INTERVAL_MS = 500;

    /** Length of the observation window, in seconds */
    private static final double OBSERVED_SECONDS = (DUMPS - 1) * DUMP_INTERVAL_MS / 1000.0;

    /** Jobs per second per thread of a healthy run */
    private static final double EXPECTED_JOBS_PER_S = 50;           // healthy: a 20 ms job

    /** Maximum number of stack frames captured per thread */
    private static final int STACK_DEPTH = 6;

    /** Idle threshold, in milliseconds of CPU time */
    private static final int IDLE_CPU_MS = 100;                     // total CPU below this is "idle"

    /** Busy threshold, in milliseconds of CPU time */
    private static final int BUSY_CPU_MS = 500;                     // total CPU above this is "burning CPU"

    /** JVM thread inspection interface */
    private static final ThreadMXBean threadBean = ManagementFactory.getThreadMXBean();

    /** What one dump sees for one thread. */
    record Sample(String state, String stack, long cpuMs, long jobs) {}

    private HangClassifier() { }

    /**
     * Observes the scenario's workers over several dumps and prints the per-thread table and the classification
     * @param kind    scenario name, printed as the expected classification
     * @param running the started workers and their job counters
     */
    public static void classify(String kind, Running running) {
        Thread[] workers = running.workers();
        WorkerThread.sleep(1000);                                      // let the scenario settle

        Sample[][] samples = takeDumps(workers, running);
        ThreadSummary[] summaries = summarize(workers, samples);
        printTable(summaries);

        String verdict = verdict(summaries);
        System.out.println("\nclassification: " + verdict + "\nexpected by this scenario: " + kind.toUpperCase());
        System.out.println("\nstack of " + workers[0].getName() + " in dump 1: " + samples[0][0].stack());
    }

    /**
     * Returns dump samples
     * @param workers the worker threads
     * @param running the started workers and their job counters
     * @return samples indexed as [dump][thread]
     */
    private static Sample[][] takeDumps(Thread[] workers, Running running) {
        Sample[][] samples = new Sample[DUMPS][workers.length];
        for (int d = 0; d < DUMPS; d++) {
            for (int t = 0; t < workers.length; t++) {
                samples[d][t] = sample(workers[t], running.jobsDone()[t].get());
            }
            if (d < DUMPS - 1) WorkerThread.sleep(DUMP_INTERVAL_MS);
        }
        return samples;
    }

    /**
     * Captures the state, stack, CPU time and job count of one thread
     * @param worker   thread to inspect
     * @param jobsDone jobs completed by the thread so far
     * @return the sample
     */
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

    /**
     * Condenses the samples of each thread into states seen, distinct stacks, and CPU and jobs deltas
     * @param workers the observed threads
     * @param samples samples indexed as [dump][thread]
     * @return one summary per thread
     */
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

    /**
     * Applies the classification rule: deadlock, livelock, starvation, slowness, or nothing abnormal
     * @param threads per-thread summaries
     * @return a description of the diagnosed behavior
     */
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

    /**
     * Prints one row per thread with states seen, CPU time, jobs, and distinct stacks
     * @param threads the thread summaries
     */
    private static void printTable(ThreadSummary[] threads) {
        System.out.printf("%d dumps, %d ms apart.%n%-10s %-34s %8s %6s %s%n",
                DUMPS, DUMP_INTERVAL_MS, "thread", "states seen", "cpu_ms", "jobs", "distinct stacks");
        for (ThreadSummary s : threads) {
            System.out.printf("%-10s %-34s %8d %6d %d%n", s.name(), s.states(), s.cpuMs(), s.jobs(), s.stacks().size());
        }
    }
}
