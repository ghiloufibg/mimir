# Mímir

A command-line JVM debugger written from scratch on the Java Debug Wire Protocol (JDWP). It attaches to a running JVM or launches one, sets breakpoints, steps, inspects threads, frames, locals and objects, and evaluates expressions. It is a learning project: no JDI, and no third-party runtime dependencies. Everything is written on the JDK.

`mimir-PROJECT.md` holds the goals and the phase plan.

## Requirements

- JDK 25 and Maven 3.9 to build (the wrapper `mvnw` is included).
- Target JVMs: JDK 21 or later.

## Build and test

```
./mvnw verify          # unit tests, format check and integration tests against real JVMs
./mvnw test            # unit tests and format check only (what the pre-commit hook runs)
sh hooks/install.sh    # install the git hooks once per clone
```

The build produces one runnable jar: `mimir-cli/target/mimir.jar`.

## Use

```
java -jar mimir-cli/target/mimir.jar info 5005                 # facts about a JVM listening on 5005
java -jar mimir-cli/target/mimir.jar threads host:5005
java -jar mimir-cli/target/mimir.jar classes 5005 java.util    # loaded classes matching a name
java -jar mimir-cli/target/mimir.jar attach 5005               # interactive session on a running JVM
java -jar mimir-cli/target/mimir.jar launch --cp app.jar com.example.Main arg1
java -jar mimir-cli/target/mimir.jar dap                       # Debug Adapter Protocol server on stdio
java -jar mimir-cli/target/mimir.jar dap --port 4711           # or on a loopback port
```

A target JVM waits for the debugger when started with
`-agentlib:jdwp=transport=dt_socket,server=y,suspend=y,address=*:5005`.
`launch` does this for you, with Mímir listening and the target connecting.

Global options: `--trace-wire` (log every packet), `--debug`, `--config <file>`, `--sourcepath <dirs>`.

Exit codes: 0 success, 1 user error, 2 connection failure. Errors are one line on stderr.

### Inside `attach` and `launch`

| Command | What it does |
|---|---|
| `break <class>:<line> [if <condition>]` | Line breakpoint, optionally only when the condition is true. Works before the class is loaded. A line without code moves to the next line with code and says so. A condition that cannot be evaluated stops the program and says why. |
| `log <class>:<line> <expression>` | Logpoint: print the expression each time the line is reached, without stopping. |
| `catch <class|any> [caught|uncaught|all]` | Stop on exceptions. |
| `watch <class>.<field> [access|modify|all]` | Stop when a field is written (the default), read, or both. The class must be loaded. A write stops before it happens and shows the value about to be stored. |
| `redefine <class> <file.class>` | Hot swap: replace the code of a loaded class. Method bodies only; the VM refuses added or removed members. Calls made afterwards use the new code, frames already running keep the old. |\|any> [caught\|uncaught\|all]` | Stop on exceptions. |
| `delete <id>`, `breakpoints` | Remove or list breakpoints. |
| `run` / `continue` | Resume the program. |
| `step`, `next`, `finish` | Step into, over, or out. JDK internals are skipped. |
| `where [n]`, `frame <n>`, `locals`, `list` | Stack, frame selection, variables, source around the line. |
| `threads [--virtual] [--limit n]` | Platform threads, and a count of virtual threads unless asked. |
| `print <expr>`, `set <var> = <expr>` | Evaluate in the selected frame. |
| `help`, `quit` | |

On a terminal (Linux), the prompt is a line editor: arrow keys, Home/End, Ctrl-A/E/K/U/W, history with Up/Down, and Tab completion of commands and, for `break`, `log`, `watch`, `catch` and `redefine`, of loaded class names. History is kept in `~/.mimir/history`.

### Expressions

Literals (int, long, float, double, char, string, boolean, null), locals, `this`, fields, static members by simple or
qualified class name, array indexing and `.length`, arithmetic with Java promotion rules, comparisons, `&&`, `||`,
`!`, `?:`, method calls with overload resolution, and assignment to locals, fields, statics and array elements.

**Method calls and string literals run in the target.** A call resumes the stopped thread for its duration, so
other threads can run, and the call can change program state. Calls need a thread stopped at a breakpoint or step.
A call that does not return within `eval.timeout.seconds` is reported as timed out, but it cannot be cancelled and
the thread stays busy in it. Boxing and varargs are not supported.

## Configuration

A `.properties` file, read from `--config`, then `./mimir.properties`, then `~/.mimir/mimir.properties`.

| Key | Default |
|---|---|
| `connect.timeout.seconds` | 10 |
| `request.timeout.seconds` | 30 |
| `max.frame.bytes` | 67108864 |
| `eval.timeout.seconds` | 5 |
| `eval.sideeffects` | `true` (`false` rejects calls and assignments) |
| `sourcepath` | `.`, `src/main/java`, `src/test/java` |
| `history.file` | `~/.mimir/history` (`none` turns history off) |
| `history.size` | 500 |

## Limits worth knowing

- A JDWP agent started with `server=y` accepts one debugger per run, and detaching ends that chance.
- Virtual threads are listed only if the target runs the agent with `includevirtualthreads=y`. `launch` sets it.
- A line in a nested class resolves exactly only once that class is loaded. Before that it can move to a later line of the outer class.
- Events that arrive while you are at the prompt are shown before the next prompt, not in the middle of typing.
- Conditions and logpoint expressions are evaluated like `print`, so a method call in one runs in the target on every hit.
- The line editor needs a real terminal on Linux or macOS. On Linux it is tested through a real pseudo-terminal. On
  macOS it uses the same code with different termios constants (`TermiosLayout.macos()`), and the same pseudo-terminal
  test is written to run there, but it has not been run on a Mac yet. To check: `./mvnw test -pl mimir-cli -am
  -Dtest=UnixTerminalPtyTest -Dsurefire.failIfNoSpecifiedTests=false`, which should report 11 passed and none skipped.
  Windows keeps plain line input with no history or completion. Lines longer than the terminal width redraw poorly.
- After a hot swap, line breakpoints inside the swapped class are set again against the new code, because the VM drops them.
- A method call from `print` that runs into a breakpoint cannot finish until you `continue`. It is reported as timed out, and the stop is reported as usual.
- A field watchpoint stops before a write: the stop shows the value about to be stored, and the field still holds the old one.
- Watchpoints and conditions make the target slower, since the VM reports every matching event.

## Layout

```
mimir-core        exceptions, ids, logging, configuration
mimir-transport   socket, handshake, framing
mimir-protocol    commands, replies, events and their codecs (no I/O)
mimir-session     reader thread, request correlation, event queue, launch
mimir-model       thread and frame mirrors, stale-handle detection, pinning
mimir-debug       breakpoints, stepping, inspection, value rendering
mimir-eval        expression parser and remote evaluator
mimir-dap         Debug Adapter Protocol server (hand-written JSON and framing)
mimir-cli         REPL and commands
mimir-fixtures    target programs for the integration tests
```

Each layer depends only on the ones below it. `ArchitectureTest` enforces this and the no-JDI rule. JDI is used only
in tests, as an oracle: `DifferentialIT` compares Mímir's frames and locals with what the JDK's own debugger API reports.

## Debug Adapter Protocol

`mimir dap` speaks the Debug Adapter Protocol, so an editor can use Mímir as its debugger backend. It supports
`launch` (with `mainClass`, `classpath`, `args`, `vmArgs`, `sourcePath`) and `attach` (`host`, `port`), source
breakpoints with conditions and log messages, exception filters (`caught`, `uncaught`), threads, stack traces, scopes,
expandable variables (objects and arrays), `evaluate`, `setVariable` for locals, `continue`, `next`, `stepIn`,
`stepOut` and `disconnect`. `pause` is not supported, because the target only stops at breakpoints and steps.

It is tested with a scripted client over a real socket and over the packaged jar's standard input and output, not yet
with a real editor. Wiring it into an editor needs that editor's own debugger-registration mechanism, which this
repository does not provide.

## Checking the same behaviour on Linux

On a Windows or macOS machine, `ContainerParityIT` runs the packaged jar inside a small Linux container and compares it
with the host: the same scripted debugging session must print the same transcript, and errors must give the same exit
code. It is off by default, so an ordinary build never needs Docker:

```
./mvnw verify -pl mimir-cli -am -Dmimir.containers=true -Dit.test=ContainerParityIT -Dsurefire.failIfNoSpecifiedTests=false -Dfailsafe.failIfNoSpecifiedTests=false
```

It uses the `eclipse-temurin:25-jre` image (override with `-Dmimir.container.image`), which must already be pulled. Each
run is capped at 512 MB and 2 CPUs, removes its container, and mounts the build output read-only. It drives the `docker`
command line directly, because the project allows no third-party test libraries. A container shares the host's Linux
kernel, so this checks Linux, not macOS. The macOS terminal constants need `UnixTerminalPtyTest` run on a real Mac.
