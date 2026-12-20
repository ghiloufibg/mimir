package dev.ghiloufi.mimir.eval;

import java.util.List;

/** The syntax tree. Every node keeps the column it started at, so errors can point at it. */
sealed interface Expr
    permits Expr.IntLiteral,
        Expr.LongLiteral,
        Expr.FloatLiteral,
        Expr.DoubleLiteral,
        Expr.CharLiteral,
        Expr.StringLiteral,
        Expr.BooleanLiteral,
        Expr.NullLiteral,
        Expr.Name,
        Expr.This,
        Expr.Field,
        Expr.Index,
        Expr.Unary,
        Expr.Binary,
        Expr.Ternary,
        Expr.Call,
        Expr.Assign {

  int column();

  record IntLiteral(int value, int column) implements Expr {}

  record LongLiteral(long value, int column) implements Expr {}

  record FloatLiteral(float value, int column) implements Expr {}

  record DoubleLiteral(double value, int column) implements Expr {}

  record CharLiteral(char value, int column) implements Expr {}

  record StringLiteral(String value, int column) implements Expr {}

  record BooleanLiteral(boolean value, int column) implements Expr {}

  record NullLiteral(int column) implements Expr {}

  record Name(String identifier, int column) implements Expr {}

  record This(int column) implements Expr {}

  record Field(Expr target, String name, int column) implements Expr {}

  record Index(Expr array, Expr index, int column) implements Expr {}

  record Unary(String operator, Expr operand, int column) implements Expr {}

  record Binary(String operator, Expr left, Expr right, int column) implements Expr {}

  record Ternary(Expr condition, Expr whenTrue, Expr whenFalse, int column) implements Expr {}

  /**
   * A null target means an unqualified call: a method of this, or a static of the current class.
   */
  record Call(Expr target, String name, List<Expr> arguments, int column) implements Expr {
    public Call {
      arguments = List.copyOf(arguments);
    }
  }

  record Assign(Expr target, Expr value, int column) implements Expr {}
}
