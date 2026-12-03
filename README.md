# Debugging Concurrent Failures

[![Java](https://img.shields.io/badge/Java-21%2B-orange?logo=java)](https://www.oracle.com/java/technologies/javase-downloads.html)
[![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg)](LICENSE)
[![Docs](https://img.shields.io/badge/docs-Javadoc-green)](./doc/index.html)

This repository features a pedagogical lab showing that concurrent bugs are hard to debug with the usual tools: they are intermittent, hide when a debugger is attached or logging is added, and their symptoms appear far from their cause. The lab reproduces two families of failures and demonstrates the techniques used to tame them: repeated execution, scheduling perturbation, low-overhead event recording, record/replay of a failing schedule, and repeated thread dumps.

This project is part of the **Concurrent Programming** module at the [Federal University of Rio Grande do Norte (UFRN)](https://www.ufrn.br), Natal, Brazil.

> **Declaration on the use of generative Artificial Intelligence.** The instructor has designed and implemented this repository with the assistance of a generative Artificial Intelligence tool (specifically, GitHub Copilot powered by the Claude Sonnet 5.5 model), under his direction, review, and validation. The instructor remains fully responsible for the resulting artifacts and their content, and has reviewed and tested them. Nonetheless, errors or potential inconsistencies may still exist.

## 📚 Description

The lab has two independent parts, selected by the first CLI argument.

### A Check-then-Act Race Condition (`race`)

[`StockLab`](race/StockLab.java) is a stock reservation component with an initial stock of ten units. Two threads, `reserve-1` and `reserve-2`, each try to reserve six units. Every reservation does:

1. _Check_: read `stock` and see whether it is greater than zero.
2. _Act_: decrement `stock` and add the order to the list of reservations.

Each step is correct on its own, but the sequence is not atomic. If both threads pass the check before either decrements, the stock goes negative and more than ten reservations succeed (overselling). The failure is only detected after the threads finish, in a different stage and thread, long after the faulty interleaving happened.

The lab shows how to collect evidence and diagnose the problem:

| Technique | What it demonstrates |
| :-------- | :------------------- |
| Repeated execution | Run the scenario thousands of times to measure the failure rate |
| Scheduling perturbation | Randomized yields and short sleeps at synchronization points raise the failure rate |
| Breakpoint effect (`pause`) | Pausing one thread, like a debugger breakpoint, changes timing and can hide the bug |
| Synchronous logging (`synclog`) | Logging at the decision point also changes timing |
| Event recording (`once`) | A lock-free in-memory ring buffer yields a cross-thread timeline with negligible perturbation |
| Record and replay | Serialize threads, record the order of hand-offs of a failing run, then replay it deterministically |

The `fixed` variant of the lab wraps the check-and-act in one `synchronized` block, making it atomic. In this case, the failure rate drops to zero.

### What Repeated Thread Dumps Show (`hang`)

A single thread dump rarely explains a program hang. [`HangClassifier`](hang/HangClassifier.java) takes four dumps 500 ms apart for a set of worker threads and classifies the behavior from thread states, stacks, CPU time, and jobs completed:

| Scenario | Mechanism | Signature in the dumps |
| :------- | :-------- | :--------------------- |
| Deadlock | Two workers take locks *A* and *B* in opposite order | No jobs, threads blocked on the same stacks every dump, idle CPU |
| Livelock | Workers retry an always-failing call with no back-off | No jobs, threads in a runnable state, high CPU usage |
| Starvation | Three workers on an unfair policy (LIFO) | Some jobs proceed, but at least one worker never does |
| Slowness | Each job lasts 4 × (90 ms sleep + 10 ms busy) = 400 ms | Every worker progresses, but below half the healthy 50 jobs/second (low throughput) |

## 📂 Repository Structure

```plain
java-debuglab/
├── README.md
└── src/
    ├── DebugLab.java                 # Entry point; parses CLI arguments and dispatches
    ├── event/                        # Low-overhead event recording
    │   ├── Event.java                # Immutable record: timestamp, thread, kind, detail
    │   └── EventLog.java             # Lock-free, fixed-size ring buffer
    ├── schedule/                     # Scheduling control
    │   └── Scheduler.java            # OFF / PERTURB / RECORD / REPLAY modes
    ├── util/
    │   └── Threads.java              # Unchecked sleep, busy-wait, named daemon threads
    ├── race/                         # Part II
    │   └── StockLab.java             # Component, scenario runner, reporting and commands
    └── hang/                         # Part II
        ├── HangScenarios.java        # Starts deadlocked / livelocked / starved / slow workers
        └── HangClassifier.java       # Takes thread dumps and applies the classification rule
```

### Work Pieces

- [`EventLog`](event/EventLog.java):  `record(what, detail)` writes an [`Event`](event/Event.java) into a 256-slot ring buffer indexed by a [`java.util.concurrent.atomic.AtomicLong`](https://docs.oracle.com/en/java/javase/26/docs/api/java.base/java/util/concurrent/atomic/AtomicLong.html) object. There is no I/O or lock, so it barely perturbs timing. Old events are overwritten.
- [`Scheduler`](schedule/Scheduler.java): the code under test calls `point()` where an interleaving matters (thread start, before the check, before the act), emulating a debugging breakpoint.

  | Mode | Behavior at each point |
  | :--- | :--------------------- |
  | `OFF` | Nothing |
  | `PERTURB` | With probability ¼ yield, ¼ sleep 200 µs, otherwise nothing (seeded at random) |
  | `RECORD` | Threads run one at a time. When every live thread is waiting, one is picked at random and its name appended to the hand-off order |
  | `REPLAY` | Same, but the next thread is read from the saved hand-off order |

  In `RECORD`/`REPLAY`, the hand-off order fully determines the execution. `finish()` tells the scheduler a thread has no more points; `reset(mode, threads, seed)` is called before each run.
- [`StockLab`](race/StockLab.java): holds the component (`reserve`/`doReserve`), the scenario (`runOnce`, which returns `null` when correct or a symptom string), reporting, and one method per command. Replay compares each run's event sequence with run 1 to show the runs are identical.
- [`HangScenarios`](hang/HangScenarios.java): `start(kind)` starts the workers and returns their threads together with a per-worker completed jobs counter.
- [`HangClassifier`](hang/HangClassifier.java): waits one second, takes four dumps (state, six frame stack, CPU time, jobs per thread), summarizes each thread, and applies the rule over a 1.5 s window:

  | Verdict | Condition |
  | :------ | :-------- |
  | Deadlock | No jobs, blocked state, total CPU < 100 ms, identical stack in every dump |
  | Livelock | No jobs, runnable state, total CPU > 500 ms (CPU busy) |
  | Starvation | One thread works, others do not and stay in a waiting state |
  | Slowness | All threads progress, but slowly: rate per thread < 50 % of the healthy 50 jobs/second |
  | *nothing abnormal* | Otherwise |

## 🚀 Getting Started

### Prerequisites

* Java Development Kit (JDK) 21 or later
* A terminal or IDE (IntelliJ, Eclipse, VS Code, etc.)

### Running

```sh
java DebugLab <part> <command> [arguments]
```

For `race`:

| Command | Description |
| :------ | :---------- |
| `race repeat <variant> <runs>` | Runs the scenario `<runs>` times and prints the failure rate. |
| `race once <variant>` | Tries up to 2000 seeds until one fails, then prints an evidence report with the event timeline |
| `race record` | Tries up to 5000 recorded runs until one fails and saves its hand-off order to `schedule.txt` |
| `race replay <file>` | Replays a saved schedule ten times and checks every run is identical |

`<variant>` is one of `plain`, `perturb`, `pause`, `synclog`, or `fixed`.

For `hang`: `<hang> <scenario>`, where `<scenario>` is one of `deadlock`, `livelock`, `starvation`, or `slow`.

**Examples of Arguments**

1. Measure the failure rate with no help:

   ```sh
   java DebugLab race repeat plain 5000
   ```

   ⚠️ Note: failure rates depend on CPU count and load; `plain` may show no failures at all.

2. Raise the failure rate by perturbing the schedule:

   ```sh
   java DebugLab race repeat perturb 1000
   ```

3. See how a breakpoint or synchronous logging changes timing:

   ```sh
   java DebugLab race repeat pause 200
   java DebugLab race repeat synclog 200
   ```

   This makes one thread sleep, as a breakpoint would.

4. Get an evidence report for one failure:

   ```sh
   java DebugLab race once perturb
   ```

5. Record a failing schedule, then replay it deterministically:

   ```sh
   java DebugLab race record
   java DebugLab race replay schedule.txt
   ```

   The first command runs until a run fails, saves the schedule to `schedule.txt`, and then replays it ten times.

   ⚠️ Note: Record and replay do not work with the fixed mode.

7. Confirm the fix:

   ```sh
   java DebugLab race repeat fixed 1000
   ```

8. Diagnose a hang:

   ```sh
   java DebugLab hang deadlock
   ```

### Output Example

1. **Perturbation (`race repeat perturb 300`).** Randomized scheduling exposes the bug:

   ```plain
   meta: java=21.0.2 cpus=11 mode=perturb syncMode=PERTURB stock=10 attempts/thread=6
   perturb: 58 of 300 runs failed (19.33%), 1 ms per run
   ```

2. **Evidence report (`race once perturb`).** The timeline shows the faulty combination across threads; the write that acted on an outdated check is flagged with `<-- STALE`:

   ```
   failed on attempt 11

   === FAILURE: fulfillment failed: 11 reservations for 10 units (stock=-1)
   meta: java=21.0.2 cpus=11 mode=perturb syncMode=PERTURB stock=10 attempts/thread=6 seed=11
   state at failure: stock=-1 reservations=[reserve-1-order-0, reserve-1-order-1, reserve-2-order-0, reserve-2-order-1, reserve-1-order-2, reserve-2-order-2, reserve-1-order-3, reserve-2-order-3, reserve-2-order-4, reserve-2-order-5, reserve-1-order-4]
   event timeline (the faulty combination is across threads, not on one line):
   +     0 us  reserve-1  check reserve-1-order-0 sees stock=10
   +   119 us  reserve-2  check reserve-2-order-0 sees stock=10
   +   267 us  reserve-1  act   reserve-1-order-0 reserved, stock now 9
   +   274 us  reserve-1  check reserve-1-order-1 sees stock=9
   +   280 us  reserve-1  act   reserve-1-order-1 reserved, stock now 8
   +   284 us  reserve-1  check reserve-1-order-2 sees stock=8
   +   413 us  reserve-2  act   reserve-2-order-0 reserved, stock now 7   <-- STALE: stock was 8 at the act, but 10 at the check
   +   420 us  reserve-2  check reserve-2-order-1 sees stock=7
   ...
   ```

   The `meta:` line shows the state at failure followed by the event timeline from both `reserve-1` and `reserve-2` threads. This demonstrates that no single line is the failing line. Rather, the faulty combination spans two threads, and the symptom was raised elsewhere.

3. **Record and replay (`race record`, then `race replay schedule.txt`).** The saved schedule reproduces the same failure and the same event sequence every time:

   ```
   replay  1: fulfillment failed: 11 reservations for 10 units (stock=-1); same event sequence as replay 1: true
   replay  2: fulfillment failed: 11 reservations for 10 units (stock=-1); same event sequence as replay 1: true
   replay  3: fulfillment failed: 11 reservations for 10 units (stock=-1); same event sequence as replay 1: true
   ...
   ```

4. **Fixed variant (`race repeat fixed 1000`).** The atomic check-and-act never oversells:

   ```
   meta: java=21.0.2 cpus=11 mode=fixed syncMode=OFF stock=10 attempts/thread=6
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

   stack of worker-1 in dump 1: hang.HangScenarios.lockInOrder:63 hang.HangScenarios.lambda$deadlockWorkers$4:55 hang.HangScenarios$$Lambda/0x0000007001003408.run:-1
   java.lang.Thread.runWith:1596 java.lang.Thread.run:1583 
   ```
