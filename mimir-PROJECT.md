# Mímir

A command-line JVM debugger written from scratch, speaking the Java Debug Wire Protocol (JDWP) directly: attach to or launch a target JVM, set breakpoints, step, inspect threads, frames, locals and objects, and evaluate expressions — without using JDI or any debugging library.

## Goal

Learn the JVM's debugging internals from the client side, a side very few Java developers ever look at. You have used breakpoints in IntelliJ thousands of times; Mímir is about understanding what actually happens on the wire when you click one: how a source line becomes a bytecode index, why a breakpoint in a not-yet-loaded class needs a deferred request, why a stack frame ID becomes invalid the moment the thread resumes, and why evaluating `list.size()` in a debugger can change your program's behaviour.

The design lessons are just as important as the JVM ones: an asynchronous binary protocol where replies and events share one socket, request/reply correlation, a remote object model whose handles can go stale at any moment, and a cache that must be invalidated at exactly the right time.

## Non-goals

- Not an IntelliJ/VS Code replacement. No GUI, no IDE integration, no Debug Adapter Protocol server in v1.
- Not built on JDI (`com.sun.jdi` / the `jdk.jdi` module). JDI wraps JDWP in an object model, which is exactly the part this project exists to build. JDI is used only as a **test oracle** (see Testing), the same way Skald uses `javap -v` to check its parser.
- Not a debugger for non-JVM targets, and not a JVMTI agent. Mímir lives entirely on the client side; the target runs the stock JDWP agent shipped with the JDK.
- Not built on any third-party library. Everything is written by hand on top of the JDK (see Zero dependencies).

## Zero dependencies

Mímir has **no third-party runtime dependencies**. Every part that a library would normally provide is written by hand on the JDK, because building those parts is part of the learning:

| Usually a library | In Mímir |
|---|---|
| Debugging API (JDI) | Hand-written JDWP client and mirror model |
| Networking (Netty) | `java.net.Socket` plus a hand-written packet framer |
| Logging (SLF4J, Logback) | The JDK's `System.Logger`, with a small hand-written formatter |
| CLI argument parsing (picocli) | Hand-written argument parser |
| Line editing and tab completion (JLine) | Hand-written line editor: terminal raw mode via FFM calls to `tcgetattr`/`tcsetattr`, ANSI escape codes for the cursor |
| Expression parsing (ANTLR) | Hand-written lexer and recursive-descent parser |
| Configuration (YAML/JSON libraries) | A plain `.properties` file read with `java.util.Properties` |

The only things outside the JDK are **build and test tools**, which never ship with Mímir: Maven plugins (compiler, surefire, formatter, Checkstyle) and JUnit 5 in `test` scope. JDI also stays in test scope as the oracle; it is a JDK module, not a library, but production code never uses it.

This rule is enforced: `maven-enforcer-plugin` with a `bannedDependencies` rule fails the build if any non-test dependency appears.

## Host language

**Java 25** (LTS).

- **Virtual threads**: one reader thread demultiplexing the socket, plus cheap waiting threads for blocking request/reply calls.
- **Sealed interfaces and records**: JDWP commands, replies, events, tagged values and locations are each a sealed hierarchy of records. Decoding becomes exhaustive pattern matching, and the compiler flags any event kind you forgot to handle.
- **Pattern matching for switch**: event dispatch and value rendering.
- **Fan-out on virtual threads**: reads such as fetching every frame's variables or every thread's status run in parallel with a shared deadline and cancellation, through a small hand-written `FanOut` helper. `StructuredTaskScope` is still a preview API in Java 25, so it is not used.
- **Scoped values**: carry the current session, thread and frame context through the command and evaluation path without `ThreadLocal`.

Target JVMs: JDK 21 and later. The protocol is backwards compatible, and Mímir must check which capabilities are available instead of assuming them.

## How JDWP works (the parts that shape the design)

- **Transport and handshake**: a TCP connection where both sides exchange the 14 ASCII bytes `JDWP-Handshake`. The target is started with `-agentlib:jdwp=transport=dt_socket,server=y,suspend=y,address=*:5005` (attach mode), or `server=n` with the debugger listening (listen mode).
- **Packets**: an 11-byte header (length, id, flags), followed by command set and command for requests, or an error code for replies. The `0x80` flag marks a reply. Replies and VM-initiated events arrive interleaved on the same socket, which is the central concurrency problem of the client.
- **Variable-size IDs**: object, method, field, frame and reference-type IDs have sizes that the VM announces through `VirtualMachine.IDSizes`. This must be the first command sent after the handshake, and every codec depends on it.
- **Command sets**: VirtualMachine, ReferenceType, ClassType, Method, ObjectReference, StringReference, ThreadReference, ArrayReference, EventRequest, StackFrame, plus the Event set for composite events sent by the VM.
- **Locations**: a breakpoint is not a line. It is a type tag, class ID, method ID and **code index** (bytecode offset). Getting from `Foo.java:42` to a location takes `Method.LineTable`, and a line can map to several code indexes or none at all.
- **Suspend policies**: each event request decides whether to suspend nothing, the event thread, or the whole VM. This choice drives the user experience and the risk of deadlocking the target.
- **Handle lifetime**: frame IDs are only valid while their thread stays suspended. Object IDs are valid until the object is garbage collected, unless collection is disabled with `ObjectReference.DisableCollection`. Every remote handle can go stale, and the client must expect it.
- **Virtual threads**: since JDK 21 the agent can report virtual threads (`includevirtualthreads=y`), and `ThreadReference.IsVirtual` tells them apart. With millions of virtual threads, "list all threads" must be designed differently.

## Architecture

Strict layering. Each layer depends only on the one below it, so each can be tested on its own.

1. **Transport**: socket connect/listen, handshake, raw framed packet read/write. Knows nothing about command meanings.
2. **Protocol**: packet codec, ID-size-aware encoders and decoders, sealed records for every supported command, reply and event, and JDWP error code mapping. Pure functions from bytes to records and back, with no I/O.
3. **Session**: a single reader virtual thread that demultiplexes incoming packets. Replies complete a pending `CompletableFuture` looked up by packet ID; events go to an event queue. Includes request timeouts, VM-death handling, and clean shutdown when the target exits mid-command.
4. **Mirror model**: a typed client-side view of remote state (`VmMirror`, `ThreadMirror`, `FrameMirror`, `ObjectMirror`, `ClassMirror`). It caches values, and every resume event invalidates the cache in one place. Using a stale handle raises a clear exception instead of returning wrong data.
5. **Debug services**: breakpoint manager (including deferred breakpoints), stepping, thread and frame inspection, exception breakpoints, and watchpoints.
6. **Evaluation**: a small hand-written expression language (locals, fields, `this`, array indexing, literals, arithmetic, comparisons, method calls) evaluated remotely through JDWP commands.
7. **CLI**: a `jdb`-style REPL with better ergonomics: source listing around the current line, readable value rendering, and tab completion of commands. Argument parsing and the line editor are hand-written. The line editor starts as plain line input, and raw-mode editing with history and tab completion comes in Phase 6.

## Key design problems (the actual learning)

- **Line to location resolution**: map a source position to one or more code indexes, handle lines without code, inner and anonymous classes, lambdas compiled into synthetic methods, and classes compiled without `-g` (no line table or no local variable table). Report clearly when a breakpoint cannot be placed.
- **Deferred breakpoints**: when the class is not loaded yet, register a `CLASS_PREPARE` request with a class-match pattern, then resolve and set the real breakpoint when the class loads. This is how every IDE breakpoint works before you start the program.
- **Stepping semantics**: step into, over and out are `SINGLE_STEP` requests with size and depth modifiers, plus class filters so that "step into" does not land in `java.lang` internals. You must clean up the step request after it fires, or the next resume will stop again in an unexpected place.
- **Remote method invocation**: `ObjectReference.InvokeMethod` only works on a thread suspended by an event, and it briefly resumes that thread. Other threads can then run, hit breakpoints or deadlock. Evaluation must use the single-threaded invoke option by default and document the side-effect risk to the user.
- **Object lifetime**: objects the user is inspecting can be collected between two commands. Pin them with `DisableCollection` while they are shown, and always release them, or the debugger itself leaks memory in the target.
- **Cache invalidation**: everything learned about frames is wrong after a resume. Invalidation is centralized and event-driven, never scattered through the code.

## Phases

### Phase 1: Transport and protocol (weeks 1–2)
- Handshake, packet framing, `IDSizes`, `Version`, `Capabilities`.
- Codec for the tagged value format and the first command sets (VirtualMachine, ReferenceType, Method).
- `mimir info`: connect to a running JVM and print its version, loaded class count and threads.

### Phase 2: Session and events (weeks 3–4)
- Reader thread, request/reply correlation, event queue, composite event decoding.
- Suspend, resume, VM death and disconnect handling.
- Launch mode: start a target JVM with the right `-agentlib:jdwp` flags through the `Process` API, then attach.

### Phase 3: Breakpoints and stepping (weeks 5–6)
- Line table resolution, breakpoint set/clear/list, deferred breakpoints through `CLASS_PREPARE`.
- Step into, over and out with class filters and request cleanup.
- Exception breakpoints (caught and uncaught).

### Phase 4: Inspection (weeks 7–8)
- Thread list (including virtual threads), stack traces, frames.
- Local variables through `Method.VariableTable` and `StackFrame.GetValues`, fields, arrays, strings.
- Mirror model with centralized cache invalidation and collection pinning.
- Readable value rendering with depth limits and cycle detection.

### Phase 5: Evaluation (weeks 9–10)
- Expression lexer, parser and evaluator for the supported subset.
- Remote method invocation with single-threaded invoke and timeouts.
- Setting local variables and fields (`StackFrame.SetValues`, `ObjectReference.SetValues`).

### Phase 6: Stretch goals
- Field watchpoints (access and modification events).
- Hot swap through `VirtualMachine.RedefineClasses`.
- Conditional breakpoints and logpoints (print an expression instead of stopping).
- A Debug Adapter Protocol server, so VS Code or other DAP clients can use Mímir as a backend.
- Raw-mode line editor with history and tab completion: terminal mode switched through FFM calls to `tcgetattr`/`tcsetattr` on Unix, with a fallback to plain line input on unsupported terminals.

## Testing

- **Protocol unit tests** against recorded packet fixtures: no live JVM needed, fast, and deterministic.
- **A scripted fake VM** that replays packet sequences, used to test the session layer: interleaved replies and events, out-of-order replies, truncated packets, and a disconnect mid-reply.
- **Integration tests** that launch real target JVMs running small fixture programs compiled with `-g`, set breakpoints, step, inspect, and check results.
- **Differential tests against JDI**: for the same target and the same stop point, Mímir's thread list, frames, locals and values must match what JDI reports. JDI is used only in tests, never in production code.

## Tooling & conventions

- **Build tool**: Maven.
- **Code formatting**: Google Java Format, enforced (e.g. `fmt-maven-plugin`), run in CI and as a pre-commit hook.
- **Git hooks**:
  - `commit-msg` hook rejecting any commit message that mentions an AI assistant (Claude, Copilot, ChatGPT, etc.).
  - Commit messages follow Conventional Commits style: prefix (`feat`, `fix`, `chore`, `refactor`, `docs`, `test`, ...), short subject, max 3 lines total.
  - `pre-commit` hook running the unit tests (surefire) and blocking the commit on failure. Integration tests (failsafe) run under the full `mvn verify`.
- **Code style**: clean, self-documenting code (clear names, small methods) preferred over Javadoc/comments. Add a comment only where logic is genuinely complex or non-obvious (e.g. ID-size-dependent decoding, line table edge cases, invoke-method threading rules). Applies to test code as well as production code.
- **Naming convention**: standard Java `camelCase` for all regular methods. Only test methods annotated `@Test` use `snake_case`, for readable test names. This is a convention and is not enforced by Checkstyle.
- **Test coverage**: tests must cover both normal/happy paths and exception/error paths (e.g. handshake mismatch, unknown command set, target killed mid-command, stale frame ID after resume, collected object, class compiled without debug info, breakpoint on a line with no code, invoke timeout), not just the success case.
- **Error types**: Mímir-specific failures use dedicated unchecked exception types in `mimir-core` (e.g. `MimirConnectionException`, `MimirProtocolException`, `MimirCommandException` carrying the JDWP error code, `MimirStaleHandleException`, `MimirEvaluationException`), all extending `RuntimeException`. No checked exceptions anywhere in the project. The CLI turns them into one-line messages, not stack traces.
- **Immutability**: immutable data structures (records, `List.of`/unmodifiable collections) preferred over mutable ones wherever feasible. Every protocol message is an immutable record. Deliberate exceptions: the pending-request map and the mirror cache are mutable by necessity, each owned by a single component.
- **References**: use `final` for variables, fields, and parameters wherever possible.
- **Dependencies**: zero third-party runtime dependencies (see Zero dependencies), enforced by `maven-enforcer-plugin`. No Lombok: use plain Java (records, standard getters/constructors). Test scope only: JUnit 5 and JDI as the oracle.
- **Logging**: the JDK's `System.Logger`, with a small hand-written formatter configured once in `mimir-core` and used by all modules. No SLF4J or Logback. A `--trace-wire` flag logs every packet in readable form, the most useful debugging tool for a debugger.
- **Project structure**: multi-module Maven project, one module per concern:
  - `mimir-core`: shared model/domain types, exceptions, `System.Logger` formatter, configuration loading.
  - `mimir-transport`: socket, handshake, packet framing.
  - `mimir-protocol`: command/reply/event records and codecs.
  - `mimir-session`: reader thread, request correlation, event queue, launch/attach.
  - `mimir-model`: mirror objects, cache invalidation, collection pinning.
  - `mimir-debug`: breakpoints, stepping, inspection services.
  - `mimir-eval`: expression parser and remote evaluator.
  - `mimir-dap`: Debug Adapter Protocol server with hand-written JSON and framing.
  - `mimir-cli`: REPL, commands, hand-written argument parser and line editor.
  - `mimir-fixtures`: target programs used by integration tests.
- **Repo hygiene**: commit only essential source code and config files. No generated reports or ad-hoc markdown files, except `CLAUDE.md` and `README.md`. A `claudedocs/` folder is gitignored.

## Naming

Norse/Viking naming line, consistent with Drakkar, Þjappa, Skald, Bifrost, Galdr, Muninn, Gimlé and Rún. *Mímir* is the wise being whose preserved head Odin consults to learn what is hidden. A debugger does the same thing: it questions a frozen program and makes it reveal its state.
