package util;

import java.util.Set;

/**
 * Progress and behavior of one thread across all dumps
 * @param name      thread name
 * @param states    set of states observed
 * @param stacks    set of stack traces observed
 * @param cpuMs     total CPU time observed
 * @param jobs      total jobs observed
 */
public record ThreadSummary(String name, Set<String> states, Set<String> stacks, long cpuMs, long jobs) {}
