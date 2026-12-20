package dev.ghiloufi.mimir.eval;

import dev.ghiloufi.mimir.core.MimirEvaluationException;
import dev.ghiloufi.mimir.protocol.value.Tag;
import dev.ghiloufi.mimir.protocol.value.TaggedValue;
import dev.ghiloufi.mimir.protocol.value.TaggedValue.BooleanValue;
import dev.ghiloufi.mimir.protocol.value.TaggedValue.ByteValue;
import dev.ghiloufi.mimir.protocol.value.TaggedValue.CharValue;
import dev.ghiloufi.mimir.protocol.value.TaggedValue.DoubleValue;
import dev.ghiloufi.mimir.protocol.value.TaggedValue.FloatValue;
import dev.ghiloufi.mimir.protocol.value.TaggedValue.IntValue;
import dev.ghiloufi.mimir.protocol.value.TaggedValue.LongValue;
import dev.ghiloufi.mimir.protocol.value.TaggedValue.ShortValue;

/** Java's operator semantics on primitive values, computed on the client. */
final class Arithmetic {

  private Arithmetic() {}

  static boolean isNumeric(final TaggedValue value) {
    return switch (value) {
      case ByteValue v -> true;
      case ShortValue v -> true;
      case CharValue v -> true;
      case IntValue v -> true;
      case LongValue v -> true;
      case FloatValue v -> true;
      case DoubleValue v -> true;
      default -> false;
    };
  }

  static boolean isIntegral(final TaggedValue value) {
    return isNumeric(value) && !(value instanceof FloatValue) && !(value instanceof DoubleValue);
  }

  static long asLong(final TaggedValue value) {
    return switch (value) {
      case ByteValue v -> v.value();
      case ShortValue v -> v.value();
      case CharValue v -> v.value();
      case IntValue v -> v.value();
      case LongValue v -> v.value();
      case FloatValue v -> (long) v.value();
      case DoubleValue v -> (long) v.value();
      default -> throw notNumeric(value);
    };
  }

  static double asDouble(final TaggedValue value) {
    return switch (value) {
      case FloatValue v -> v.value();
      case DoubleValue v -> v.value();
      default -> asLong(value);
    };
  }

  static TaggedValue binary(
      final String operator, final TaggedValue left, final TaggedValue right) {
    if (left instanceof BooleanValue a && right instanceof BooleanValue b) {
      return switch (operator) {
        case "==" -> new BooleanValue(a.value() == b.value());
        case "!=" -> new BooleanValue(a.value() != b.value());
        default -> throw badOperands(operator, left, right);
      };
    }
    if (!isNumeric(left) || !isNumeric(right)) {
      throw badOperands(operator, left, right);
    }
    if (left instanceof DoubleValue || right instanceof DoubleValue) {
      return doubleOp(operator, asDouble(left), asDouble(right), left, right);
    }
    if (left instanceof FloatValue || right instanceof FloatValue) {
      return floatOp(operator, (float) asDouble(left), (float) asDouble(right), left, right);
    }
    if (left instanceof LongValue || right instanceof LongValue) {
      return longOp(operator, asLong(left), asLong(right));
    }
    return intOp(operator, (int) asLong(left), (int) asLong(right));
  }

  static TaggedValue unary(final String operator, final TaggedValue operand) {
    if (operator.equals("!")) {
      if (operand instanceof BooleanValue b) {
        return new BooleanValue(!b.value());
      }
      throw new MimirEvaluationException("operator ! needs a boolean, got " + describe(operand));
    }
    if (!isNumeric(operand)) {
      throw new MimirEvaluationException(
          "operator " + operator + " needs a number, got " + describe(operand));
    }
    final boolean negate = operator.equals("-");
    return switch (operand) {
      case DoubleValue v -> new DoubleValue(negate ? -v.value() : v.value());
      case FloatValue v -> new FloatValue(negate ? -v.value() : v.value());
      case LongValue v -> new LongValue(negate ? -v.value() : v.value());
      default -> new IntValue(negate ? -(int) asLong(operand) : (int) asLong(operand));
    };
  }

  /**
   * The value as the given declared type: widening is always allowed, and an int that fits is
   * accepted for byte, short and char the way a constant would be.
   */
  static TaggedValue assignTo(final String signature, final TaggedValue value) {
    if (!isNumeric(value) && !(value instanceof BooleanValue)) {
      throw new MimirEvaluationException("cannot convert " + describe(value) + " to " + signature);
    }
    if (signature.equals("Z")) {
      if (value instanceof BooleanValue) {
        return value;
      }
      throw cannotConvert(value, "boolean");
    }
    if (value instanceof BooleanValue) {
      throw cannotConvert(value, TypeSignatures.display(signature));
    }
    return switch (signature) {
      case "D" -> new DoubleValue(asDouble(value));
      case "F" ->
          value instanceof DoubleValue
              ? narrowingError(value, "float")
              : new FloatValue((float) asDouble(value));
      case "J" -> isIntegral(value) ? new LongValue(asLong(value)) : narrowingError(value, "long");
      case "I" ->
          value instanceof LongValue || !isIntegral(value)
              ? narrowingError(value, "int")
              : new IntValue((int) asLong(value));
      case "S" ->
          fits(value, Short.MIN_VALUE, Short.MAX_VALUE)
              ? new ShortValue((short) asLong(value))
              : narrowingError(value, "short");
      case "B" ->
          fits(value, Byte.MIN_VALUE, Byte.MAX_VALUE)
              ? new ByteValue((byte) asLong(value))
              : narrowingError(value, "byte");
      case "C" ->
          fits(value, Character.MIN_VALUE, Character.MAX_VALUE)
              ? new CharValue((char) asLong(value))
              : narrowingError(value, "char");
      default -> throw cannotConvert(value, TypeSignatures.display(signature));
    };
  }

  /** How many widening steps assignTo needs, or -1 when the conversion is not allowed. */
  static int conversionCost(final String signature, final TaggedValue value) {
    if (!isNumeric(value) && !(value instanceof BooleanValue)) {
      return -1;
    }
    final String own = primitiveSignature(value);
    if (own.equals(signature)) {
      return 0;
    }
    final String order = "BSIJFD";
    final String charOrder = "CIJFD";
    final int from = own.equals("C") ? charOrder.indexOf('C') : order.indexOf(own);
    final int to = own.equals("C") ? charOrder.indexOf(signature) : order.indexOf(signature);
    return from >= 0 && to > from ? to - from : -1;
  }

  static String primitiveSignature(final TaggedValue value) {
    return switch (value) {
      case BooleanValue v -> "Z";
      case ByteValue v -> "B";
      case CharValue v -> "C";
      case ShortValue v -> "S";
      case IntValue v -> "I";
      case LongValue v -> "J";
      case FloatValue v -> "F";
      case DoubleValue v -> "D";
      default -> throw new IllegalArgumentException("not a primitive: " + value);
    };
  }

  /** Text for string concatenation, the way Java prints primitives. */
  static String text(final TaggedValue value) {
    return switch (value) {
      case BooleanValue v -> String.valueOf(v.value());
      case ByteValue v -> String.valueOf(v.value());
      case CharValue v -> String.valueOf(v.value());
      case ShortValue v -> String.valueOf(v.value());
      case IntValue v -> String.valueOf(v.value());
      case LongValue v -> String.valueOf(v.value());
      case FloatValue v -> String.valueOf(v.value());
      case DoubleValue v -> String.valueOf(v.value());
      default -> throw new IllegalArgumentException("not a primitive: " + value);
    };
  }

  static String describe(final TaggedValue value) {
    return value.tag() == Tag.VOID ? "void" : value.tag().name().toLowerCase();
  }

  private static TaggedValue intOp(final String op, final int a, final int b) {
    return switch (op) {
      case "+" -> new IntValue(a + b);
      case "-" -> new IntValue(a - b);
      case "*" -> new IntValue(a * b);
      case "/" -> new IntValue(a / nonZero(b));
      case "%" -> new IntValue(a % nonZero(b));
      case "<" -> new BooleanValue(a < b);
      case ">" -> new BooleanValue(a > b);
      case "<=" -> new BooleanValue(a <= b);
      case ">=" -> new BooleanValue(a >= b);
      case "==" -> new BooleanValue(a == b);
      case "!=" -> new BooleanValue(a != b);
      default -> throw new MimirEvaluationException("unsupported operator " + op);
    };
  }

  private static TaggedValue longOp(final String op, final long a, final long b) {
    return switch (op) {
      case "+" -> new LongValue(a + b);
      case "-" -> new LongValue(a - b);
      case "*" -> new LongValue(a * b);
      case "/" -> new LongValue(a / nonZero(b));
      case "%" -> new LongValue(a % nonZero(b));
      case "<" -> new BooleanValue(a < b);
      case ">" -> new BooleanValue(a > b);
      case "<=" -> new BooleanValue(a <= b);
      case ">=" -> new BooleanValue(a >= b);
      case "==" -> new BooleanValue(a == b);
      case "!=" -> new BooleanValue(a != b);
      default -> throw new MimirEvaluationException("unsupported operator " + op);
    };
  }

  private static TaggedValue floatOp(
      final String op, final float a, final float b, final TaggedValue l, final TaggedValue r) {
    return switch (op) {
      case "+" -> new FloatValue(a + b);
      case "-" -> new FloatValue(a - b);
      case "*" -> new FloatValue(a * b);
      case "/" -> new FloatValue(a / b);
      case "%" -> new FloatValue(a % b);
      case "<" -> new BooleanValue(a < b);
      case ">" -> new BooleanValue(a > b);
      case "<=" -> new BooleanValue(a <= b);
      case ">=" -> new BooleanValue(a >= b);
      case "==" -> new BooleanValue(a == b);
      case "!=" -> new BooleanValue(a != b);
      default -> throw badOperands(op, l, r);
    };
  }

  private static TaggedValue doubleOp(
      final String op, final double a, final double b, final TaggedValue l, final TaggedValue r) {
    return switch (op) {
      case "+" -> new DoubleValue(a + b);
      case "-" -> new DoubleValue(a - b);
      case "*" -> new DoubleValue(a * b);
      case "/" -> new DoubleValue(a / b);
      case "%" -> new DoubleValue(a % b);
      case "<" -> new BooleanValue(a < b);
      case ">" -> new BooleanValue(a > b);
      case "<=" -> new BooleanValue(a <= b);
      case ">=" -> new BooleanValue(a >= b);
      case "==" -> new BooleanValue(a == b);
      case "!=" -> new BooleanValue(a != b);
      default -> throw badOperands(op, l, r);
    };
  }

  private static boolean fits(final TaggedValue value, final long min, final long max) {
    return isIntegral(value) && asLong(value) >= min && asLong(value) <= max;
  }

  private static int nonZero(final int divisor) {
    if (divisor == 0) {
      throw new MimirEvaluationException("division by zero");
    }
    return divisor;
  }

  private static long nonZero(final long divisor) {
    if (divisor == 0) {
      throw new MimirEvaluationException("division by zero");
    }
    return divisor;
  }

  private static TaggedValue narrowingError(final TaggedValue value, final String target) {
    throw new MimirEvaluationException(
        "cannot convert " + describe(value) + " to " + target + " without a loss of precision");
  }

  private static MimirEvaluationException cannotConvert(
      final TaggedValue value, final String target) {
    return new MimirEvaluationException("cannot convert " + describe(value) + " to " + target);
  }

  private static MimirEvaluationException notNumeric(final TaggedValue value) {
    return new MimirEvaluationException("not a number: " + describe(value));
  }

  private static MimirEvaluationException badOperands(
      final String operator, final TaggedValue left, final TaggedValue right) {
    return new MimirEvaluationException(
        "operator %s cannot be applied to %s and %s"
            .formatted(operator, describe(left), describe(right)));
  }
}
