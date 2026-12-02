# Debugging Concurrent Failures

[![Java](https://img.shields.io/badge/Java-21%2B-orange?logo=java)](https://www.oracle.com/java/technologies/javase-downloads.html)

A pedagogical lab showing that concurrent bugs are hard to debug with the usual tools: they are intermittent, they hide when you attach a debugger or add logging, and their symptom appears far from their cause. It reproduces two families of failures and demonstrates the techniques used to tame them: repeated execution, scheduling perturbation, low-overhead event recording, record/replay of a failing schedule, and repeated thread dumps.

This project is part of the **Concurrent Programming** module at the [Federal University of Rio Grande do Norte (UFRN)](https://www.ufrn.br), Natal, Brazil.

> **Declaration on the use of generative Artificial Intelligence.** The instructor has designed and implemented this repository with the assistance of a generative Artificial Intelligence tool (specifically, GitHub Copilot powered by the Claude Sonnet 5.5 model), under his direction, review, and validation. The instructor remains fully responsible for the resulting artifacts and their content, which were subjected to review and testing. Nonetheless, errors or potential inconsistencies may still exist.

## 📚 Description

The lab has two independent parts, selected by the first CLI argument.

### Part A – `race`: a Check-then-Act Race Condition

`StockLab` is a stock-reservation component with an initial stock of 10 units. Two threads
(`reserve-1`, `reserve-2`) each try to reserve 6 units. Every reservation does:

1. _Check_: read `stock` and see whether it is greater than zero.
2. _Act_: decrement `stock` and add the order to the list of reservations.

Each step is correct on its own, but the sequence is not atomic. If both threads pass the check
before either decrements, the stock goes negative and more than 10 reservations succeed (overselling).
The failure is only detected after the threads finish, in a different stage and thread, long after
the faulty interleaving happened.

The lab then shows how to hunt it:

| Technique | Slide | What it demonstrates |
|---|---|---|
| Repeated execution | 6 | Run the scenario thousands of times to measure the failure rate |
| Scheduling perturbation | 6 | Randomized yields and short sleeps at synchronization points raise the failure rate |
| Breakpoint effect (`pause`) | 4 | Pausing one thread, like a debugger breakpoint, changes timing and can hide the bug |
| Synchronous logging (`synclog`) | 4 | Logging at the decision point also changes timing |
| Event recording (`once`) | 3 | A lock-free in-memory ring buffer yields a cross-thread timeline with negligible perturbation |
| Record and replay | 6 | Serialize threads, record the order of hand-offs of a failing run, then replay it deterministically |

The **`fixed`** variant wraps the check-and-act in one `synchronized` block, making it atomic.
The failure rate drops to zero.

### Part B – `hang`: What Repeated Thread Dumps Show

A single thread dump rarely explains a hang. `HangClassifier` takes four dumps 500 ms apart for a
set of worker threads and classifies the behaviour from thread states, stacks, CPU time and jobs
completed:

| Scenario | Mechanism | Signature in the dumps |
|---|---|---|
| `deadlock` | Two workers take locks A and B in opposite order | No jobs, threads `BLOCKED` on the same stacks every dump, idle CPU |
| `livelock` | Workers retry an always-failing call with no back-off | No jobs, threads `RUNNABLE`, high CPU |
| `starvation` | Three workers on an unfair (LIFO) `SynchronousQueue` | Some jobs overall, but at least one worker never gets any |
| `slow` | Each job is 4 × (90 ms sleep + 10 ms busy) = 400 ms | Every worker progresses, but below half the healthy 50 jobs/s |

## 📂 Repository Structure

```
java-debuglab/
├── README.md
└── src/
    └── debuglab/
        ├── DebugLab.java                 # Entry point; parses CLI arguments and dispatches
        ├── event/                        # Low-overhead event recording (slide 3)
        │   ├── Event.java                # Immutable record: timestamp, thread, kind, detail
        │   └── EventLog.java             # Lock-free fixed-size ring buffer
        ├── schedule/                     # Scheduling control (slide 6)
        │   └── Scheduler.java            # OFF / PERTURB / RECORD / REPLAY modes
        ├── util/
        │   └── Threads.java              # Unchecked sleep, busy-wait, named daemon threads
        ├── race/                         # Part A
        │   └── StockLab.java             # Component, scenario runner, reporting and commands
        └── hang/                         # Part B
            ├── HangScenarios.java        # Starts deadlocked / livelocked / starved / slow workers
            └── HangClassifier.java       # Takes thread dumps and applies the classification rule
```

Dependencies point one way: `race` and `hang` use `event`, `schedule` and `util`; `schedule` uses
`util`. Nothing depends on `DebugLab` or on the lab packages.

### How the pieces work

- **`EventLog`**: `record(what, detail)` writes an `Event` into a 256-slot ring buffer indexed by an
  `AtomicLong`. No I/O and no lock, so it barely perturbs timing. Old events are overwritten;
  `events()` returns the survivors sorted by timestamp.
- **`Scheduler`**: the code under test calls `Scheduler.point()` where an interleaving matters
  (thread start, before the check, before the act).

  | Mode | Behaviour at each point |
  |---|---|
  | `OFF` | Nothing |
  | `PERTURB` | With probability ¼ yield, ¼ sleep 200 µs, otherwise nothing (seeded `Random`) |
  | `RECORD` | Threads run one at a time. When every live thread is waiting, one is picked at random and its name appended to the hand-off order |
  | `REPLAY` | Same, but the next thread is read from the saved hand-off order |

  In `RECORD`/`REPLAY` the hand-off order fully determines the execution. `finish()` tells the
  scheduler a thread has no more points; `reset(mode, threads, seed)` is called before each run.
- **`StockLab`**: holds the component (`reserve`/`doReserve`), the scenario (`runOnce`, which returns
  `null` when correct or a symptom string), reporting, and one method per command. Replay compares
  the event sequence of each run with run 1 to show the runs are identical.
- **`HangScenarios`**: `start(kind)` starts the workers and returns their threads together with a
  per-worker completed-jobs counter.
- **`HangClassifier`**: waits 1 s, takes 4 dumps (state, 6-frame stack, CPU time, jobs per thread),
  summarizes each thread, and applies the rule over the 1.5 s window:

  | Verdict | Condition |
  |---|---|
  | DEADLOCK | No jobs, no thread ever `RUNNABLE`, total CPU < 100 ms, identical stack in every dump |
  | LIVELOCK | No jobs, total CPU > 500 ms |
  | STARVATION | Some jobs overall, but at least one thread did none |
  | SLOWNESS | Some jobs, rate per thread < 50 % of the healthy 50 jobs/s |
  | nothing abnormal | Otherwise |

## 🚀 Getting Started

### Prerequisites

* Java Development Kit (JDK) 21 or newer (uses records, switch expressions and `List.getFirst()`)
* A terminal or IDE (IntelliJ, Eclipse, VS Code, etc.)

### Running

Run from the `out` directory so the classes are on the classpath:

```sh
java debuglab.DebugLab <part> <command> [arguments]
```

#### CLI Arguments

**Part A**: `race <command> ...`

| Command | Slide | Description |
|---|---|---|
| `race repeat <variant> <runs>` | 4, 6 | Runs the scenario `<runs>` times and prints the failure rate. `<variant>` is `plain`, `perturb`, `pause`, `synclog` or `fixed` |
| `race once <variant>` | 3 | Tries up to 2000 seeds until one fails, then prints an evidence report with the event timeline |
| `race record` | 6 | Tries up to 5000 recorded runs until one fails and saves its hand-off order to `schedule.txt` |
| `race replay <file>` | 6 | Replays a saved schedule 10 times and checks every run is identical |

**Part B**: `hang <scenario>` where `<scenario>` is `deadlock`, `livelock`, `starvation` or `slow`.

#### Examples of Arguments

1. Measure the failure rate with no help (often 0 % on a fast machine, so the bug hides):

   ```sh
   java debuglab.DebugLab race repeat plain 5000
   ```

2. Raise the failure rate by perturbing the schedule:

   ```sh
   java debuglab.DebugLab race repeat perturb 1000
   ```

3. See how a "breakpoint" or synchronous logging changes timing:

   ```sh
   java debuglab.DebugLab race repeat pause 200
   java debuglab.DebugLab race repeat synclog 200
   ```

4. Get an evidence report for one failure:

   ```sh
   java debuglab.DebugLab race once perturb
   ```

5. Record a failing schedule, then replay it deterministically:

   ```sh
   java debuglab.DebugLab race record
   java debuglab.DebugLab race replay schedule.txt
   ```

6. Confirm the fix:

   ```sh
   java debuglab.DebugLab race repeat fixed 1000
   ```

7. Diagnose a hang:

   ```sh
   java debuglab.DebugLab hang deadlock
   ```

### Output Example

Figures vary with CPU count and load.

1. **Perturbation (`race repeat perturb 300`).** Randomized scheduling exposes the bug:

   ```
   meta: java=25.0.2 cpus=11 mode=perturb syncMode=PERTURB stock=10 attempts/thread=6
   perturb: 52 of 300 runs failed (17.33%), 1 ms per run
   ```

2. **Evidence report (`race once perturb`).** The timeline shows the faulty combination across
   threads; the write that acted on an outdated check is flagged with `<-- STALE`:

   ```
   failed on attempt 12

   === FAILURE: fulfilment failed: 11 reservations for 10 units (stock=-1)
   meta: java=25.0.2 cpus=11 mode=perturb syncMode=PERTURB stock=10 attempts/thread=6 seed=12
   state at failure: stock=-1 reservations=[reserve-1-order-0, ..., reserve-1-order-4]
   event timeline (the faulty combination is across threads, not on one line):
     +     0 us  reserve-1  check reserve-1-order-0 sees stock=10
     +   269 us  reserve-1  act   reserve-1-order-0 reserved, stock now 9
     ...
   ```

3. **Record and replay (`race record`, then `race replay schedule.txt`).** The saved schedule
   reproduces the same failure and the same event sequence every time:

   ```
   failing run recorded on attempt 6, 25 hand-offs saved to schedule.txt

   replay  1: fulfilment failed: 11 reservations for 10 units (stock=-1) ; same event sequence as replay 1: true
   replay  2: fulfilment failed: 11 reservations for 10 units (stock=-1) ; same event sequence as replay 1: true
   replay  3: fulfilment failed: 11 reservations for 10 units (stock=-1) ; same event sequence as replay 1: true
   ...
   ```

4. **Fixed variant (`race repeat fixed 1000`).** The atomic check-and-act never oversells:

   ```
   meta: java=25.0.2 cpus=11 mode=fixed syncMode=OFF stock=10 attempts/thread=6
   fixed: 0 of 1000 runs failed (0.00%), 0 ms per run
   ```

5. **Deadlock diagnosis (`hang deadlock`).**

   ```
   4 dumps, 500 ms apart.
   thread     states seen                          cpu_ms   jobs distinct stacks
   worker-1   [BLOCKED]                                 0      0 1
   worker-2   [BLOCKED]                                 0      0 1

   classification: DEADLOCK: no progress, same threads blocked on the same stacks in every dump, idle CPU (JVM also reports a cycle of 2 threads)
   expected by this scenario: DEADLOCK
   ```

## ⚠️ Notes and Limitations

* State is static and non-reentrant: run one command per JVM. The program ends with `System.exit(0)`.
* Part A failure rates depend on CPU count and load; `plain` may show no failures at all.
* `record` chooses hand-offs with `ThreadLocalRandom`, so recorded schedules differ between runs;
  it is the _replay_ that is deterministic.
* The classifier thresholds are tuned to these scenarios, not general-purpose.
