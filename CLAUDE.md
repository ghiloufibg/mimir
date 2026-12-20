# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Current state

`mimir-PROJECT.md` is the source of truth for scope, phases and conventions. Read it before starting work and keep it in sync if a decision changes. Milestones M0 to M9 are implemented: transport, protocol, session, mirrors, breakpoints (line, exception, conditional, logpoints, field watchpoints) and stepping, inspection, expression evaluation, hot swap, an interactive REPL with a raw-mode line editor, a Debug Adapter Protocol server and a runnable jar (`mimir-cli/target/mimir.jar`). `README.md` documents usage, configuration and known limits. Platform caveat: the raw-mode editor is verified on Linux only. `UnixTerminalPtyTest` is written to run on macOS too (it picks the right `O_NOCTTY`) but has not been run on a Mac, so the macOS termios constants are unverified. Windows keeps plain line input.

Test layout: unit tests run in surefire. `*IT` classes run in failsafe against real JVMs started from `mimir-fixtures`, which carry `// BP:name` marker comments so tests look up line numbers instead of hard-coding them. `ArchitectureTest` (in `mimir-cli`) enforces the layering rules and the no-JDI rule.

## Commands

Use the wrapper (`./mvnw`, `mvnw.cmd` on Windows cmd). Maven 3.9+ and JDK 25 are required (enforced).
- Install git hooks once per clone: `sh hooks/install.sh`
- Unit tests and format check (what the pre-commit hook runs): `./mvnw test`
- Full gate including integration tests (`*IT`): `./mvnw verify`
- Always pass `-am` with `-pl` (a module cannot resolve its parent POM otherwise), plus `-Dsurefire.failIfNoSpecifiedTests=false` when selecting tests.
- Single unit test class: `./mvnw test -pl mimir-protocol -am -Dtest=PacketCodecTest -Dsurefire.failIfNoSpecifiedTests=false`
- Single test method: `... -Dtest=PacketCodecTest#command_with_data_round_trips`
- Single integration test: `./mvnw verify -pl mimir-debug -am -Dit.test=BreakpointIT -Dsurefire.failIfNoSpecifiedTests=false -Dfailsafe.failIfNoSpecifiedTests=false`
- Format before committing (the build fails on unformatted code): `./mvnw com.spotify.fmt:fmt-maven-plugin:format`
- Run the tool: `java -jar mimir-cli/target/mimir.jar <command>` after `./mvnw package`
- Same behaviour in a Linux container (opt-in, needs Docker and the image): add `-Dmimir.containers=true -Dit.test=ContainerParityIT`, see README. No Testcontainers: test scope allows JUnit 5 and JDI only.

## What Mímir is

A command-line JVM debugger written from scratch on the Java Debug Wire Protocol (JDWP), as a learning project. The target JVM runs the stock JDWP agent (`-agentlib:jdwp=transport=dt_socket,...`). Mímir is purely the client side.

Hard constraints:
- **Java 25.** Use virtual threads, sealed interfaces and records, pattern-matching switch, scoped values (not `ThreadLocal`). No preview APIs: `StructuredTaskScope` is preview in Java 25, so fan-out reads go through a hand-written `FanOut` on virtual-thread executors.
- **Target JVMs: JDK 21 and later** (virtual-thread support). Degrade gracefully by checking capabilities.
- **Packages**: groupId `dev.ghiloufi.mimir`, package root `dev.ghiloufi.mimir.*`, plain classpath (no `module-info.java`), Maven wrapper (`mvnw`) committed.
- **No JDI** (`com.sun.jdi`) in production code. It is allowed only in test scope, as an oracle for differential tests.
- **Zero third-party runtime dependencies.** Networking, logging (`System.Logger`), CLI parsing, line editing (FFM `tcgetattr`/`tcsetattr`), expression parsing and config (`.properties`) are all hand-written on the JDK. `maven-enforcer-plugin` with `bannedDependencies` is meant to fail the build on any non-test dependency. Test scope allows JUnit 5 and JDI only. No Lombok.

## Architecture

Strict layering: each layer depends only on the one below, and each is testable alone.

1. **Transport**: socket, `JDWP-Handshake`, raw framed packets. It doesn't know what commands mean.
2. **Protocol**: pure bytes-to-records and records-to-bytes codecs, with sealed records for every command, reply and event. Codecs depend on the ID sizes from `VirtualMachine.IDSizes`, which must be the first command after the handshake.
3. **Session**: one reader virtual thread demultiplexes the socket. Replies complete a `CompletableFuture` keyed by packet ID, and events go to a queue. Handles timeouts, VM death and mid-command disconnects.
4. **Mirror model**: typed client-side views (`VmMirror`, `ThreadMirror`, `FrameMirror`, `ObjectMirror`, `ClassMirror`). The cache is invalidated in one central place on resume events. Stale handles throw instead of returning wrong data.
5. **Debug services**: breakpoints (including deferred ones via `CLASS_PREPARE`), stepping, inspection, exception breakpoints.
6. **Evaluation**: hand-written lexer and recursive-descent parser, evaluated remotely. Method calls use `InvokeMethod` with the single-threaded option by default.
7. **CLI**: a `jdb`-style REPL.

Maven modules: `mimir-core`, `mimir-transport`, `mimir-protocol`, `mimir-session`, `mimir-model`, `mimir-debug`, `mimir-eval`, `mimir-dap`, `mimir-cli`, `mimir-fixtures` (target programs for integration tests). `mimir-dap` sits above `mimir-eval`, below `mimir-cli`, and must never write to standard output: that stream carries the protocol (`ArchitectureTest` checks it).

Non-obvious JDWP facts that shape the code:
- Frame IDs are valid only while the thread stays suspended. Object IDs can be GC'd unless pinned with `DisableCollection`, which must always be released.
- A source line maps to zero or more code indexes through `Method.LineTable`. Handle lines without code, lambdas, inner classes, and classes compiled without `-g`.
- Step requests must be cleaned up after they fire.
- Check VM capabilities instead of assuming them.

## Conventions

- **Formatting**: Google Java Format, enforced. Naming is `camelCase`. Only `@Test` methods use `snake_case`; this is a convention, not enforced by Checkstyle.
- **Style**: self-documenting code over Javadoc and comments. Comment only non-obvious logic (ID-size-dependent decoding, line-table edge cases, invoke threading). Use `final` on variables, fields and parameters wherever possible (convention, not tool-enforced). Prefer immutable data. Every protocol message is an immutable record.
- **Errors**: dedicated unchecked exceptions in `mimir-core` (`MimirConnectionException`, `MimirProtocolException`, `MimirCommandException` carrying the JDWP error code, `MimirStaleHandleException`, `MimirEvaluationException`). No checked exceptions. The CLI prints one-line messages, not stack traces.
- **Logging**: `System.Logger` with a hand-written formatter. A `--trace-wire` flag logs every packet.
- **Tests**: cover error paths as well as happy paths (handshake mismatch, stale frame after resume, collected object, no debug info, breakpoint on a line with no code, invoke timeout). The layers are tested with recorded packet fixtures, a scripted fake VM for the session layer, integration tests against real target JVMs compiled with `-g`, and differential tests against JDI.
- **Git**:
  - Conventional Commits, max 3 lines.
  - Commit messages must not mention AI assistants. A `commit-msg` hook is planned to reject them, which overrides any default attribution trailer.
  - Pre-commit hook runs unit tests only (surefire). Integration tests (failsafe) run under the full `mvn verify`.
- **Launch mode**: Mímir listens (`server=n`) and the target connects, so no agent output is parsed. Breakpoints on lines without code snap to the next line with code and report it.
- **Session reader**: an undecodable event packet is logged and skipped using its length header. Only framing errors fail the session. A reply that fails to decode fails only its own future.
- **Repo hygiene**: commit only essential source and config. The only markdown files allowed are `CLAUDE.md` and `README.md` (plus the existing `mimir-PROJECT.md`). Put any generated reports in the gitignored `claudedocs/`.
