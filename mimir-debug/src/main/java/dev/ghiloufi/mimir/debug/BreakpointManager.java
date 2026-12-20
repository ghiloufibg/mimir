package dev.ghiloufi.mimir.debug;

import dev.ghiloufi.mimir.core.MimirException;
import dev.ghiloufi.mimir.core.MimirUsageException;
import dev.ghiloufi.mimir.core.id.FieldId;
import dev.ghiloufi.mimir.core.id.ReferenceTypeId;
import dev.ghiloufi.mimir.debug.Breakpoints.Info;
import dev.ghiloufi.mimir.debug.Breakpoints.Spec;
import dev.ghiloufi.mimir.debug.Breakpoints.State;
import dev.ghiloufi.mimir.protocol.Location;
import dev.ghiloufi.mimir.protocol.command.EventRequestCommands.Clear;
import dev.ghiloufi.mimir.protocol.command.EventRequestCommands.Modifier;
import dev.ghiloufi.mimir.protocol.command.EventRequestCommands.Set;
import dev.ghiloufi.mimir.protocol.command.VmCommands;
import dev.ghiloufi.mimir.protocol.event.EventKind;
import dev.ghiloufi.mimir.protocol.event.SuspendPolicy;
import dev.ghiloufi.mimir.session.Session;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Line breakpoints are resolved immediately when their class is loaded, otherwise they wait behind
 * a CLASS_PREPARE request, which is how every IDE breakpoint works before the program starts.
 */
public final class BreakpointManager {

  private static final class Entry {
    final int id;
    final Spec spec;
    State state = new State.Pending();
    final List<Integer> breakpointRequests = new ArrayList<>();
    final Map<Integer, EventKind> watchRequests = new LinkedHashMap<>();
    int prepareRequest = -1;

    Entry(final int id, final Spec spec) {
      this.id = id;
      this.spec = spec;
    }

    Info info() {
      return new Info(id, spec, state);
    }
  }

  private final Session session;
  private final ClassCatalog catalog;
  private final LocationResolver resolver;
  private final Map<Integer, Entry> entries = new LinkedHashMap<>();
  private int nextId = 1;

  public BreakpointManager(final Session session, final ClassCatalog catalog) {
    this.session = session;
    this.catalog = catalog;
    this.resolver = new LocationResolver(catalog);
  }

  public Info setLine(final String className, final int line) {
    return setLine(className, line, Optional.empty(), Optional.empty());
  }

  public synchronized Info setLine(
      final String className,
      final int line,
      final Optional<String> condition,
      final Optional<String> logExpression) {
    if (line < 1) {
      throw new MimirUsageException("line must be 1 or greater, got " + line);
    }
    final Entry entry =
        new Entry(nextId++, new Spec.Line(className, line, condition, logExpression));
    entries.put(entry.id, entry);
    // Registered before the first lookup: a class loading in between would otherwise be missed.
    entry.prepareRequest =
        session.send(
            new Set(
                EventKind.CLASS_PREPARE,
                SuspendPolicy.ALL,
                List.of(new Modifier.ClassMatch(className + "*"))));
    tryResolve(entry);
    return entry.info();
  }

  public synchronized Info setException(
      final Optional<String> className, final boolean caught, final boolean uncaught) {
    if (!caught && !uncaught) {
      throw new MimirUsageException("an exception breakpoint needs caught, uncaught or both");
    }
    final ReferenceTypeId type = className.map(catalog::findLoaded).orElse(new ReferenceTypeId(0));
    final int request =
        session.send(
            new Set(
                EventKind.EXCEPTION,
                SuspendPolicy.EVENT_THREAD,
                List.of(new Modifier.ExceptionOnly(type, caught, uncaught))));
    final Entry entry = new Entry(nextId++, new Spec.Exception(className, caught, uncaught));
    entry.breakpointRequests.add(request);
    entry.state = new State.Active();
    entries.put(entry.id, entry);
    return entry.info();
  }

  /** The field is looked up in the class and its superclasses. The class must already be loaded. */
  public synchronized Info setWatch(
      final String className, final String fieldName, final boolean access, final boolean modify) {
    if (!access && !modify) {
      throw new MimirUsageException("a watchpoint needs access, modify or both");
    }
    requireCapability(access, VmCommands.Capability.CAN_WATCH_FIELD_ACCESS, "field access");
    requireCapability(
        modify, VmCommands.Capability.CAN_WATCH_FIELD_MODIFICATION, "field modification");
    final ReferenceTypeId type = catalog.findLoaded(className);
    final ReferenceTypeId declaring = declaringClassOf(type, fieldName, className);
    final FieldId field =
        catalog.fields(declaring).stream()
            .filter(candidate -> candidate.name().equals(fieldName))
            .findFirst()
            .orElseThrow()
            .id();
    final Entry entry = new Entry(nextId++, new Spec.Watch(className, fieldName, access, modify));
    final List<Modifier> modifiers = List.of(new Modifier.FieldOnly(declaring, field));
    if (access) {
      entry.watchRequests.put(
          session.send(new Set(EventKind.FIELD_ACCESS, SuspendPolicy.EVENT_THREAD, modifiers)),
          EventKind.FIELD_ACCESS);
    }
    if (modify) {
      entry.watchRequests.put(
          session.send(
              new Set(EventKind.FIELD_MODIFICATION, SuspendPolicy.EVENT_THREAD, modifiers)),
          EventKind.FIELD_MODIFICATION);
    }
    entry.state = new State.Active();
    entries.put(entry.id, entry);
    return entry.info();
  }

  /** Which kind of watch event a request produces, so the event loop can tell reads from writes. */
  public synchronized Optional<EventKind> watchKind(final int requestId) {
    return entries.values().stream()
        .map(entry -> entry.watchRequests.get(requestId))
        .filter(java.util.Objects::nonNull)
        .findFirst();
  }

  private void requireCapability(
      final boolean needed, final VmCommands.Capability capability, final String what) {
    if (needed && !session.info().capabilities().has(capability)) {
      throw new MimirUsageException("this VM cannot watch " + what);
    }
  }

  private ReferenceTypeId declaringClassOf(
      final ReferenceTypeId type, final String fieldName, final String className) {
    ReferenceTypeId current = type;
    while (!current.isNull()) {
      if (catalog.fields(current).stream().anyMatch(field -> field.name().equals(fieldName))) {
        return current;
      }
      current = catalog.superclass(current);
    }
    throw new MimirUsageException("no field '" + fieldName + "' in " + className);
  }

  /**
   * The VM forgets breakpoints inside a class it has just redefined. This sets them again against
   * the new code: the line may now map to different code indexes, or to a later line.
   */
  public synchronized List<Info> reapplyFor(final String className) {
    final List<Info> updated = new ArrayList<>();
    for (final Entry entry : entries.values()) {
      if (entry.spec instanceof Spec.Line line
          && entry.state instanceof State.Resolved
          && (className.equals(line.className()) || className.startsWith(line.className() + "$"))) {
        entry.breakpointRequests.forEach(request -> clearQuietly(EventKind.BREAKPOINT, request));
        entry.breakpointRequests.clear();
        entry.state = new State.Pending();
        tryResolve(entry);
        updated.add(entry.info());
      }
    }
    return updated;
  }

  private void clearQuietly(final EventKind kind, final int request) {
    try {
      session.send(new Clear(kind, request));
    } catch (final MimirException e) {
      // the VM may already have dropped the request together with the old code
    }
  }

  public synchronized boolean delete(final int id) {
    final Entry entry = entries.remove(id);
    if (entry == null) {
      return false;
    }
    final EventKind kind =
        entry.spec instanceof Spec.Exception ? EventKind.EXCEPTION : EventKind.BREAKPOINT;
    entry.breakpointRequests.forEach(request -> session.send(new Clear(kind, request)));
    entry.watchRequests.forEach(
        (request, watchKind) -> session.send(new Clear(watchKind, request)));
    clearPrepareRequest(entry);
    return true;
  }

  public synchronized List<Info> list() {
    return entries.values().stream().map(Entry::info).toList();
  }

  /** Called for every CLASS_PREPARE event. Returns the breakpoints that became resolved. */
  public synchronized List<Info> onClassPrepare(final int requestId) {
    final List<Info> resolved = new ArrayList<>();
    for (final Entry entry : entries.values()) {
      if (entry.prepareRequest == requestId && entry.state instanceof State.Pending) {
        tryResolve(entry);
        if (!(entry.state instanceof State.Pending)) {
          resolved.add(entry.info());
        }
      }
    }
    return resolved;
  }

  public synchronized boolean ownsPrepareRequest(final int requestId) {
    return entries.values().stream().anyMatch(entry -> entry.prepareRequest == requestId);
  }

  public synchronized Optional<Info> byBreakpointRequest(final int requestId) {
    return entries.values().stream()
        .filter(
            entry ->
                entry.breakpointRequests.contains(requestId)
                    || entry.watchRequests.containsKey(requestId))
        .map(Entry::info)
        .findFirst();
  }

  private void tryResolve(final Entry entry) {
    final Spec.Line spec = (Spec.Line) entry.spec;
    switch (resolver.resolve(spec.className(), spec.line())) {
      case LocationResolver.Resolution.Found found -> {
        for (final Location location : found.locations()) {
          entry.breakpointRequests.add(
              session.send(
                  new Set(
                      EventKind.BREAKPOINT,
                      SuspendPolicy.EVENT_THREAD,
                      List.of(new Modifier.LocationOnly(location)))));
        }
        entry.state = new State.Resolved(found.locations(), found.line(), found.snapped());
        clearPrepareRequest(entry);
      }
      case LocationResolver.Resolution.ClassNotLoaded notLoaded -> {}
      case LocationResolver.Resolution.NoDebugInfo none -> {
        entry.state =
            new State.Failed(
                "class " + spec.className() + " was compiled without debug info (no -g)");
        clearPrepareRequest(entry);
      }
      case LocationResolver.Resolution.NoCode none -> {
        entry.state =
            new State.Failed("no code at or after line " + spec.line() + " in " + spec.className());
        clearPrepareRequest(entry);
      }
    }
  }

  private void clearPrepareRequest(final Entry entry) {
    if (entry.prepareRequest >= 0) {
      session.send(new Clear(EventKind.CLASS_PREPARE, entry.prepareRequest));
      entry.prepareRequest = -1;
    }
  }
}
