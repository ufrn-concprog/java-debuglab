/**
 * Scheduling control at synchronization points (slide 6).
 *
 * <p>{@link debuglab.schedule.Scheduler} can leave execution alone, perturb it randomly, or
 * serialize threads and record / replay the order of hand-offs so a failing interleaving can be
 * reproduced deterministically.
 */
package schedule;
