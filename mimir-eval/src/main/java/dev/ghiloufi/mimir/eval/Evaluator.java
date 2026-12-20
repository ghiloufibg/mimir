package dev.ghiloufi.mimir.eval;

import dev.ghiloufi.mimir.core.MimirCommandException;
import dev.ghiloufi.mimir.core.MimirEvaluationException;
import dev.ghiloufi.mimir.core.MimirTimeoutException;
import dev.ghiloufi.mimir.core.id.ObjectId;
import dev.ghiloufi.mimir.core.id.ReferenceTypeId;
import dev.ghiloufi.mimir.core.id.ThreadId;
import dev.ghiloufi.mimir.debug.ClassCatalog;
import dev.ghiloufi.mimir.debug.Debugger;
import dev.ghiloufi.mimir.debug.Inspector;
import dev.ghiloufi.mimir.debug.Inspector.Variable;
import dev.ghiloufi.mimir.model.FrameMirror;
import dev.ghiloufi.mimir.protocol.JdwpError;
import dev.ghiloufi.mimir.protocol.command.ClassCommands.MethodInfo;
import dev.ghiloufi.mimir.protocol.command.Command;
import dev.ghiloufi.mimir.protocol.command.InspectCommands.FieldInfo;
import dev.ghiloufi.mimir.protocol.command.InspectCommands.ObjectValues;
import dev.ghiloufi.mimir.protocol.command.InspectCommands.StaticValues;
import dev.ghiloufi.mimir.protocol.command.InvokeCommands;
import dev.ghiloufi.mimir.protocol.command.InvokeCommands.FieldAssignment;
import dev.ghiloufi.mimir.protocol.command.InvokeCommands.InvokeResult;
import dev.ghiloufi.mimir.protocol.command.InvokeCommands.SlotAssignment;
import dev.ghiloufi.mimir.protocol.command.ObjectCommands;
import dev.ghiloufi.mimir.protocol.command.VmCommands.ClassInfo;
import dev.ghiloufi.mimir.protocol.command.VmCommands.TypeTag;
import dev.ghiloufi.mimir.protocol.value.Tag;
import dev.ghiloufi.mimir.protocol.value.TaggedValue;
import dev.ghiloufi.mimir.protocol.value.TaggedValue.BooleanValue;
import dev.ghiloufi.mimir.protocol.value.TaggedValue.CharValue;
import dev.ghiloufi.mimir.protocol.value.TaggedValue.DoubleValue;
import dev.ghiloufi.mimir.protocol.value.TaggedValue.FloatValue;
import dev.ghiloufi.mimir.protocol.value.TaggedValue.IntValue;
import dev.ghiloufi.mimir.protocol.value.TaggedValue.LongValue;
import dev.ghiloufi.mimir.protocol.value.TaggedValue.ObjectValue;
import dev.ghiloufi.mimir.session.Session;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Evaluates an expression against a frame of a stopped thread. Reads and operators run on the
 * client. Method calls and string literals do not: they run in the target, which has side effects
 * the user must be aware of.
 */
public final class Evaluator {

  public record Options(Duration invokeTimeout, boolean allowSideEffects) {
    public static Options defaults() {
      return new Options(Duration.ofSeconds(5), true);
    }
  }

  /** The thread to evaluate on and which of its frames is the scope. */
  public record Context(ThreadId thread, int frameIndex) {}

  private final Debugger debugger;
  private final Options options;

  public Evaluator(final Debugger debugger, final Options options) {
    this.debugger = debugger;
    this.options = options;
  }

  public TaggedValue evaluate(final String source, final Context context) {
    final Expr expression = Parser.parse(source);
    try {
      return new Run(context).value(expression);
    } catch (final MimirCommandException e) {
      if (JdwpError.fromCode(e.errorCode()) == JdwpError.THREAD_NOT_SUSPENDED) {
        throw new MimirEvaluationException(
            "the thread is running, so there is nothing to evaluate", e);
      }
      throw e;
    }
  }

  private sealed interface Ref permits Ref.Val, Ref.Cls, Ref.Pkg {
    record Val(TaggedValue value) implements Ref {}

    record Cls(ReferenceTypeId id, String name) implements Ref {}

    record Pkg(String prefix) implements Ref {}
  }

  private record FieldHit(ReferenceTypeId declaringType, FieldInfo field) {}

  private record MethodHit(ReferenceTypeId declaringType, MethodInfo method) {}

  private final class Run {
    private static final int STATIC = 0x0008;

    private final Context context;
    private final Session session = debugger.session();
    private final ClassCatalog catalog = debugger.catalog();
    private final Inspector inspector = debugger.inspector();
    private final Map<String, ObjectValue> stringLiterals = new HashMap<>();
    private List<ClassInfo> loadedClasses;

    Run(final Context context) {
      this.context = context;
    }

    // ---- expressions -------------------------------------------------------------------------

    TaggedValue value(final Expr expression) {
      return switch (expression) {
        case Expr.IntLiteral e -> new IntValue(e.value());
        case Expr.LongLiteral e -> new LongValue(e.value());
        case Expr.FloatLiteral e -> new FloatValue(e.value());
        case Expr.DoubleLiteral e -> new DoubleValue(e.value());
        case Expr.CharLiteral e -> new CharValue(e.value());
        case Expr.BooleanLiteral e -> new BooleanValue(e.value());
        case Expr.NullLiteral e -> nullReference();
        case Expr.StringLiteral e -> stringLiteral(e.value());
        case Expr.This e -> thisObject();
        case Expr.Name e -> asValue(resolve(e), e.identifier());
        case Expr.Field e -> asValue(resolve(e), e.name());
        case Expr.Index e -> arrayElement(e);
        case Expr.Unary e -> Arithmetic.unary(e.operator(), value(e.operand()));
        case Expr.Binary e -> binary(e);
        case Expr.Ternary e ->
            truth(value(e.condition()), "?") ? value(e.whenTrue()) : value(e.whenFalse());
        case Expr.Call e -> call(e);
        case Expr.Assign e -> assign(e);
      };
    }

    private TaggedValue binary(final Expr.Binary expression) {
      final String operator = expression.operator();
      if (operator.equals("&&") || operator.equals("||")) {
        final boolean left = truth(value(expression.left()), operator);
        if (operator.equals("&&") ? !left : left) {
          return new BooleanValue(left);
        }
        return new BooleanValue(truth(value(expression.right()), operator));
      }
      final TaggedValue left = value(expression.left());
      final TaggedValue right = value(expression.right());
      if (operator.equals("+") && (isString(left) || isString(right))) {
        return newString(text(left) + text(right));
      }
      if ((operator.equals("==") || operator.equals("!="))
          && left instanceof ObjectValue a
          && right instanceof ObjectValue b) {
        return new BooleanValue((a.id().equals(b.id())) == operator.equals("=="));
      }
      return Arithmetic.binary(operator, left, right);
    }

    private boolean truth(final TaggedValue value, final String operator) {
      if (value instanceof BooleanValue b) {
        return b.value();
      }
      throw new MimirEvaluationException(
          "operator " + operator + " needs a boolean, got " + Arithmetic.describe(value));
    }

    // ---- names and members -------------------------------------------------------------------

    private Ref resolve(final Expr expression) {
      return switch (expression) {
        case Expr.Name name -> resolveName(name.identifier());
        case Expr.Field field -> resolveField(field);
        default -> new Ref.Val(value(expression));
      };
    }

    private TaggedValue asValue(final Ref ref, final String name) {
      return switch (ref) {
        case Ref.Val v -> v.value();
        case Ref.Cls c -> throw new MimirEvaluationException(c.name() + " is a class, not a value");
        case Ref.Pkg p -> throw new MimirEvaluationException("cannot find symbol '" + name + "'");
      };
    }

    private Ref resolveName(final String name) {
      for (final Variable local : locals()) {
        if (local.name().equals(name)) {
          return new Ref.Val(local.value());
        }
      }
      final Optional<ObjectValue> self = inspector.thisObject(frame());
      if (self.isPresent()) {
        final Optional<FieldHit> hit = findField(runtimeType(self.get()), name);
        if (hit.isPresent()) {
          return new Ref.Val(readField(hit.get(), self.get()));
        }
      }
      final Optional<FieldHit> staticHit = findField(currentClass(), name);
      if (staticHit.isPresent() && staticHit.get().field().isStatic()) {
        return new Ref.Val(readField(staticHit.get(), null));
      }
      return classNamed(name)
          .<Ref>map(c -> new Ref.Cls(c.typeId(), name))
          .orElse(new Ref.Pkg(name));
    }

    private Ref resolveField(final Expr.Field field) {
      final Ref target = resolve(field.target());
      return switch (target) {
        case Ref.Pkg p -> {
          final String qualified = p.prefix() + "." + field.name();
          yield classNamed(qualified)
              .<Ref>map(c -> new Ref.Cls(c.typeId(), qualified))
              .orElse(new Ref.Pkg(qualified));
        }
        case Ref.Cls c -> {
          final FieldHit hit =
              findField(c.id(), field.name())
                  .filter(found -> found.field().isStatic())
                  .orElseThrow(
                      () ->
                          new MimirEvaluationException(
                              "no static field '" + field.name() + "' in " + c.name()));
          yield new Ref.Val(readField(hit, null));
        }
        case Ref.Val v -> new Ref.Val(memberOf(v.value(), field.name()));
      };
    }

    private TaggedValue memberOf(final TaggedValue owner, final String name) {
      final ObjectValue object = requireObject(owner, "access field '" + name + "' of");
      if (object.tag() == Tag.ARRAY && name.equals("length")) {
        return new IntValue(inspector.arrayLength(object.id()));
      }
      final FieldHit hit =
          findField(runtimeType(object), name)
              .orElseThrow(
                  () ->
                      new MimirEvaluationException(
                          "no field '" + name + "' in " + inspector.className(object.id())));
      return readField(hit, object);
    }

    private TaggedValue arrayElement(final Expr.Index expression) {
      final ObjectValue array = requireArray(value(expression.array()));
      final int index = indexOf(value(expression.index()), array);
      return inspector.arrayElements(array.id(), index, 1).values().get(0);
    }

    private int indexOf(final TaggedValue indexValue, final ObjectValue array) {
      if (!Arithmetic.isIntegral(indexValue) || indexValue instanceof LongValue) {
        throw new MimirEvaluationException(
            "array index must be an int, got " + Arithmetic.describe(indexValue));
      }
      final int index = (int) Arithmetic.asLong(indexValue);
      final int length = inspector.arrayLength(array.id());
      if (index < 0 || index >= length) {
        throw new MimirEvaluationException(
            "index " + index + " is out of bounds for length " + length);
      }
      return index;
    }

    private ObjectValue requireArray(final TaggedValue value) {
      final ObjectValue object = requireObject(value, "index");
      if (object.tag() != Tag.ARRAY) {
        throw new MimirEvaluationException("not an array: " + inspector.className(object.id()));
      }
      return object;
    }

    private ObjectValue requireObject(final TaggedValue value, final String doing) {
      if (!(value instanceof ObjectValue object)) {
        throw new MimirEvaluationException("cannot " + doing + " a " + Arithmetic.describe(value));
      }
      if (object.isNull()) {
        throw new MimirEvaluationException("cannot " + doing + " null");
      }
      return object;
    }

    // ---- fields and classes ------------------------------------------------------------------

    private Optional<FieldHit> findField(final ReferenceTypeId type, final String name) {
      final Set<ReferenceTypeId> seen = new HashSet<>();
      final List<ReferenceTypeId> pending = new ArrayList<>(List.of(type));
      while (!pending.isEmpty()) {
        final ReferenceTypeId current = pending.remove(0);
        if (current.isNull() || !seen.add(current)) {
          continue;
        }
        for (final FieldInfo field : catalog.fields(current)) {
          if (field.name().equals(name)) {
            return Optional.of(new FieldHit(current, field));
          }
        }
        pending.add(catalog.superclass(current));
        pending.addAll(catalog.interfaces(current));
      }
      return Optional.empty();
    }

    private TaggedValue readField(final FieldHit hit, final ObjectValue owner) {
      final Command<List<TaggedValue>> read =
          hit.field().isStatic()
              ? new StaticValues(hit.declaringType(), List.of(hit.field().id()))
              : new ObjectValues(owner.id(), List.of(hit.field().id()));
      return session.send(read).get(0);
    }

    private Optional<ClassInfo> classNamed(final String name) {
      final boolean qualified = name.contains(".") || name.contains("$");
      final String exact = TypeSignatures.ofClassName(name);
      final String simpleSuffix = "/" + name + ";";
      final List<ClassInfo> matches =
          classes().stream()
              .filter(c -> c.typeTag() != TypeTag.ARRAY)
              .filter(
                  c ->
                      c.signature().equals(exact)
                          || (!qualified && c.signature().endsWith(simpleSuffix)))
              .toList();
      if (matches.size() <= 1) {
        return matches.stream().findFirst();
      }
      final String here = packageOf(catalog.signature(currentClass()));
      return matches.stream()
          .filter(
              c ->
                  packageOf(c.signature()).equals(here)
                      || packageOf(c.signature()).equals("Ljava/lang"))
          .findFirst()
          .or(
              () -> {
                throw new MimirEvaluationException(
                    "ambiguous class name '"
                        + name
                        + "', use the qualified name: "
                        + matches.stream()
                            .map(c -> TypeSignatures.display(c.signature()))
                            .toList());
              });
    }

    private Optional<ClassInfo> classWithSignature(final String signature) {
      return classes().stream().filter(c -> c.signature().equals(signature)).findFirst();
    }

    private static String packageOf(final String signature) {
      final int slash = signature.lastIndexOf('/');
      return slash < 0 ? "" : signature.substring(0, slash);
    }

    private List<ClassInfo> classes() {
      if (loadedClasses == null) {
        loadedClasses = catalog.loadedClasses();
      }
      return loadedClasses;
    }

    private ReferenceTypeId runtimeType(final ObjectValue object) {
      return session.send(new ObjectCommands.ReferenceType(object.id())).typeId();
    }

    private boolean isSubtype(final ReferenceTypeId sub, final ReferenceTypeId sup) {
      final Set<ReferenceTypeId> seen = new HashSet<>();
      final List<ReferenceTypeId> pending = new ArrayList<>(List.of(sub));
      while (!pending.isEmpty()) {
        final ReferenceTypeId current = pending.remove(0);
        if (current.isNull() || !seen.add(current)) {
          continue;
        }
        if (current.equals(sup)) {
          return true;
        }
        pending.add(catalog.superclass(current));
        pending.addAll(catalog.interfaces(current));
      }
      return false;
    }

    // ---- frame -------------------------------------------------------------------------------

    // Fetched fresh every time: a method call resumes the thread and makes older frame IDs stale.
    private FrameMirror frame() {
      final List<FrameMirror> window;
      try {
        window = debugger.vm().thread(context.thread()).frames(context.frameIndex(), 1);
      } catch (final MimirCommandException e) {
        final JdwpError error = JdwpError.fromCode(e.errorCode());
        if (error == JdwpError.INVALID_INDEX || error == JdwpError.NO_MORE_FRAMES) {
          throw new MimirEvaluationException("no frame #" + context.frameIndex(), e);
        }
        throw e;
      }
      if (window.isEmpty()) {
        throw new MimirEvaluationException("no frame #" + context.frameIndex());
      }
      return window.get(0);
    }

    private List<Variable> locals() {
      return inspector.locals(frame());
    }

    private ReferenceTypeId currentClass() {
      return frame().location().classId();
    }

    private ObjectValue thisObject() {
      return inspector
          .thisObject(frame())
          .orElseThrow(() -> new MimirEvaluationException("there is no 'this' in a static method"));
    }

    // ---- strings -----------------------------------------------------------------------------

    private boolean isString(final TaggedValue value) {
      return value instanceof ObjectValue object && !object.isNull() && object.tag() == Tag.STRING;
    }

    private String text(final TaggedValue value) {
      if (value instanceof ObjectValue object) {
        if (object.isNull()) {
          return "null";
        }
        if (object.tag() == Tag.STRING) {
          return inspector.stringValue(object.id());
        }
        final TaggedValue converted = invokeByName(object, "toString", List.of());
        return converted instanceof ObjectValue string && !string.isNull()
            ? inspector.stringValue(string.id())
            : "null";
      }
      return Arithmetic.text(value);
    }

    private ObjectValue stringLiteral(final String text) {
      return stringLiterals.computeIfAbsent(text, this::newString);
    }

    private ObjectValue newString(final String text) {
      requireSideEffects("creating a string in the target");
      return new ObjectValue(Tag.STRING, session.send(new InvokeCommands.CreateString(text)));
    }

    private ObjectValue nullReference() {
      return new ObjectValue(Tag.OBJECT, new ObjectId(0));
    }

    // ---- method calls ------------------------------------------------------------------------

    private TaggedValue call(final Expr.Call call) {
      requireSideEffects("calling " + call.name() + "()");
      final List<TaggedValue> arguments = new ArrayList<>();
      call.arguments().forEach(argument -> arguments.add(value(argument)));
      if (call.target() == null) {
        final Optional<ObjectValue> self = inspector.thisObject(frame());
        return self.isPresent()
            ? invokeByName(self.get(), call.name(), arguments)
            : invokeStatic(currentClass(), call.name(), call.name(), arguments);
      }
      return switch (resolve(call.target())) {
        case Ref.Cls c -> invokeStatic(c.id(), c.name(), call.name(), arguments);
        case Ref.Val v ->
            invokeByName(
                requireObject(v.value(), "call " + call.name() + "() on"), call.name(), arguments);
        case Ref.Pkg p ->
            throw new MimirEvaluationException("cannot find symbol '" + p.prefix() + "'");
      };
    }

    private TaggedValue invokeByName(
        final ObjectValue receiver, final String name, final List<TaggedValue> arguments) {
      final MethodHit hit = chooseMethod(runtimeType(receiver), name, arguments);
      final boolean isStatic = (hit.method().modifiers() & STATIC) != 0;
      return invoke(hit, isStatic ? null : receiver, arguments);
    }

    private TaggedValue invokeStatic(
        final ReferenceTypeId type,
        final String className,
        final String name,
        final List<TaggedValue> arguments) {
      final MethodHit hit = chooseMethod(type, name, arguments);
      if ((hit.method().modifiers() & STATIC) == 0) {
        throw new MimirEvaluationException(
            "non-static method "
                + name
                + "() cannot be called without an object (in "
                + className
                + ")");
      }
      return invoke(hit, null, arguments);
    }

    private MethodHit chooseMethod(
        final ReferenceTypeId type, final String name, final List<TaggedValue> arguments) {
      MethodHit best = null;
      int bestCost = Integer.MAX_VALUE;
      boolean tie = false;
      int candidates = 0;
      for (final MethodHit hit : methodsNamed(type, name)) {
        final List<String> parameters = Inspector.parameterSignatures(hit.method().signature());
        if (parameters.size() != arguments.size()) {
          continue;
        }
        candidates++;
        final int cost = totalCost(parameters, arguments);
        if (cost < 0) {
          continue;
        }
        if (cost < bestCost) {
          best = hit;
          bestCost = cost;
          tie = false;
        } else if (cost == bestCost) {
          tie = true;
        }
      }
      if (best == null) {
        throw new MimirEvaluationException(
            candidates == 0
                ? "no method "
                    + name
                    + " taking "
                    + arguments.size()
                    + " argument(s) in "
                    + TypeSignatures.display(catalog.signature(type))
                : "no overload of " + name + "() accepts the given argument types");
      }
      if (tie) {
        throw new MimirEvaluationException("call to " + name + "() is ambiguous between overloads");
      }
      return best;
    }

    private List<MethodHit> methodsNamed(final ReferenceTypeId type, final String name) {
      final List<MethodHit> hits = new ArrayList<>();
      final Set<String> overridden = new HashSet<>();
      final Set<ReferenceTypeId> seen = new HashSet<>();
      final List<ReferenceTypeId> pending = new ArrayList<>(List.of(type));
      while (!pending.isEmpty()) {
        final ReferenceTypeId current = pending.remove(0);
        if (current.isNull() || !seen.add(current)) {
          continue;
        }
        for (final MethodInfo method : catalog.methods(current)) {
          if (method.name().equals(name) && overridden.add(method.signature())) {
            hits.add(new MethodHit(current, method));
          }
        }
        pending.add(catalog.superclass(current));
        pending.addAll(catalog.interfaces(current));
      }
      return hits;
    }

    /**
     * Sum of per-argument costs, or -1 if some argument cannot be passed. Lower is more specific.
     */
    private int totalCost(final List<String> parameters, final List<TaggedValue> arguments) {
      int total = 0;
      for (int i = 0; i < parameters.size(); i++) {
        final int cost = argumentCost(parameters.get(i), arguments.get(i));
        if (cost < 0) {
          return -1;
        }
        total += cost;
      }
      return total;
    }

    private int argumentCost(final String parameter, final TaggedValue argument) {
      if (TypeSignatures.isPrimitive(parameter)) {
        return argument instanceof ObjectValue
            ? -1
            : Arithmetic.conversionCost(parameter, argument);
      }
      if (!(argument instanceof ObjectValue object)) {
        return -1;
      }
      // Object is the least specific target, so a more specific overload wins even for null.
      if (parameter.equals("Ljava/lang/Object;")) {
        return 5;
      }
      if (object.isNull()) {
        return 1;
      }
      final ReferenceTypeId actual = runtimeType(object);
      if (TypeSignatures.isArray(parameter)) {
        return catalog.signature(actual).equals(parameter) ? 0 : -1;
      }
      final Optional<ClassInfo> wanted = classWithSignature(parameter);
      if (wanted.isEmpty()) {
        return -1;
      }
      if (wanted.get().typeId().equals(actual)) {
        return 0;
      }
      return isSubtype(actual, wanted.get().typeId()) ? 1 : -1;
    }

    private TaggedValue invoke(
        final MethodHit hit, final ObjectValue receiver, final List<TaggedValue> arguments) {
      final List<String> parameters = Inspector.parameterSignatures(hit.method().signature());
      final List<TaggedValue> converted = new ArrayList<>();
      for (int i = 0; i < arguments.size(); i++) {
        converted.add(
            TypeSignatures.isPrimitive(parameters.get(i))
                ? Arithmetic.assignTo(parameters.get(i), arguments.get(i))
                : arguments.get(i));
      }
      final Command<InvokeResult> command =
          receiver == null
              ? new InvokeCommands.InvokeStatic(
                  hit.declaringType(),
                  context.thread(),
                  hit.method().id(),
                  converted,
                  InvokeCommands.INVOKE_SINGLE_THREADED)
              : new InvokeCommands.InvokeInstance(
                  receiver.id(),
                  context.thread(),
                  hit.declaringType(),
                  hit.method().id(),
                  converted,
                  InvokeCommands.INVOKE_SINGLE_THREADED);
      final InvokeResult result = send(command, hit.method().name());
      if (result.threw()) {
        throw new MimirEvaluationException(
            hit.method().name() + "() threw " + describeThrown(result.exception()));
      }
      return result.returnValue();
    }

    private InvokeResult send(final Command<InvokeResult> command, final String methodName) {
      try {
        return session.send(command, options.invokeTimeout());
      } catch (final MimirTimeoutException e) {
        throw new MimirEvaluationException(
            ("%s() did not finish within %d ms. It cannot be cancelled and may still be running in the"
                    + " target, which keeps that thread busy.")
                .formatted(methodName, options.invokeTimeout().toMillis()),
            e);
      } catch (final MimirCommandException e) {
        switch (JdwpError.fromCode(e.errorCode())) {
          case THREAD_NOT_SUSPENDED, INVALID_THREAD ->
              throw new MimirEvaluationException(
                  "method calls need a thread stopped at a breakpoint or a step, but this thread is"
                      + " not",
                  e);
          case ALREADY_INVOKING ->
              throw new MimirEvaluationException("the thread is already running another call", e);
          default -> throw e;
        }
      }
    }

    private String describeThrown(final ObjectValue exception) {
      final String type = inspector.className(exception.id());
      try {
        final TaggedValue message = invokeByName(exception, "getMessage", List.of());
        if (message instanceof ObjectValue string && !string.isNull()) {
          return type + ": " + inspector.stringValue(string.id());
        }
      } catch (final RuntimeException e) {
        // the message is a courtesy, the class name is enough
      }
      return type;
    }

    private void requireSideEffects(final String what) {
      if (!options.allowSideEffects()) {
        throw new MimirEvaluationException(what + " is not allowed: side effects are turned off");
      }
    }

    // ---- assignment --------------------------------------------------------------------------

    private TaggedValue assign(final Expr.Assign assignment) {
      requireSideEffects("assignment");
      final TaggedValue newValue = value(assignment.value());
      return switch (assignment.target()) {
        case Expr.Name name -> assignName(name.identifier(), newValue);
        case Expr.Field field -> assignField(field, newValue);
        case Expr.Index index -> assignElement(index, newValue);
        default -> throw new MimirEvaluationException("cannot assign to this expression");
      };
    }

    private TaggedValue assignName(final String name, final TaggedValue newValue) {
      for (final Variable local : locals()) {
        if (local.name().equals(name)) {
          if (local.slot() < 0) {
            throw new MimirEvaluationException("cannot assign to " + name);
          }
          final TaggedValue converted = convert(local.typeSignature(), newValue);
          final FrameMirror frame = frame();
          session.send(
              new InvokeCommands.SetLocals(
                  context.thread(),
                  frame.frameId(),
                  List.of(new SlotAssignment(local.slot(), converted))));
          return converted;
        }
      }
      final Optional<ObjectValue> self = inspector.thisObject(frame());
      if (self.isPresent()) {
        final Optional<FieldHit> hit = findField(runtimeType(self.get()), name);
        if (hit.isPresent()) {
          return writeField(hit.get(), self.get(), newValue);
        }
      }
      final Optional<FieldHit> staticHit =
          findField(currentClass(), name).filter(found -> found.field().isStatic());
      if (staticHit.isPresent()) {
        return writeField(staticHit.get(), null, newValue);
      }
      throw new MimirEvaluationException("cannot find variable '" + name + "'");
    }

    private TaggedValue assignField(final Expr.Field field, final TaggedValue newValue) {
      final Ref target = resolve(field.target());
      if (target instanceof Ref.Cls cls) {
        final FieldHit hit =
            findField(cls.id(), field.name())
                .filter(found -> found.field().isStatic())
                .orElseThrow(
                    () ->
                        new MimirEvaluationException(
                            "no static field '" + field.name() + "' in " + cls.name()));
        return writeField(hit, null, newValue);
      }
      final ObjectValue object =
          requireObject(asValue(target, field.name()), "assign field '" + field.name() + "' of");
      final FieldHit hit =
          findField(runtimeType(object), field.name())
              .orElseThrow(
                  () ->
                      new MimirEvaluationException(
                          "no field '"
                              + field.name()
                              + "' in "
                              + inspector.className(object.id())));
      return writeField(hit, object, newValue);
    }

    private TaggedValue writeField(
        final FieldHit hit, final ObjectValue owner, final TaggedValue newValue) {
      final TaggedValue converted = convert(hit.field().signature(), newValue);
      final List<FieldAssignment> assignment =
          List.of(new FieldAssignment(hit.field().id(), converted));
      session.send(
          hit.field().isStatic()
              ? new InvokeCommands.SetStaticFields(hit.declaringType(), assignment)
              : new InvokeCommands.SetInstanceFields(owner.id(), assignment));
      return converted;
    }

    private TaggedValue assignElement(final Expr.Index index, final TaggedValue newValue) {
      final ObjectValue array = requireArray(value(index.array()));
      final int position = indexOf(value(index.index()), array);
      final String arraySignature = catalog.signature(runtimeType(array));
      final TaggedValue converted = convert(TypeSignatures.elementOf(arraySignature), newValue);
      session.send(new InvokeCommands.SetArrayElements(array.id(), position, List.of(converted)));
      return converted;
    }

    /** The value as the declared type: primitive conversions, or a subtype check for references. */
    private TaggedValue convert(final String signature, final TaggedValue newValue) {
      if (TypeSignatures.isPrimitive(signature)) {
        if (newValue instanceof ObjectValue) {
          throw new MimirEvaluationException(
              "cannot convert an object to " + TypeSignatures.display(signature));
        }
        return Arithmetic.assignTo(signature, newValue);
      }
      if (!(newValue instanceof ObjectValue object)) {
        throw new MimirEvaluationException(
            "cannot convert "
                + Arithmetic.describe(newValue)
                + " to "
                + TypeSignatures.display(signature)
                + " (boxing is not supported)");
      }
      if (argumentCost(signature, object) < 0) {
        throw new MimirEvaluationException(
            "cannot convert "
                + inspector.className(object.id())
                + " to "
                + TypeSignatures.display(signature));
      }
      return object;
    }
  }
}
