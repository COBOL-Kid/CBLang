package dev.cblang.ast;

public sealed interface Literal extends Operand
        permits NumericLiteral, StringLiteral, FigurativeLiteral {
}
