package dev.cblang.frontend;

public enum TokenType {
    // Structure keywords (10)
    IDENTIFICATION,
    ENVIRONMENT,
    DATA,
    PROCEDURE,
    DIVISION,
    SECTION,
    PROGRAM_ID,
    WORKING_STORAGE,
    CONFIGURATION,
    INPUT_OUTPUT,

    // Data, usage, and value keywords (13)
    PIC,
    PICTURE,
    IS,
    USAGE,
    DISPLAY,
    COMP,
    COMP_1,
    COMP_2,
    COMP_3,
    COMP_4,
    BINARY,
    PACKED_DECIMAL,
    VALUE,

    // Figurative constants (5)
    SPACE,
    SPACES,
    ZERO,
    ZEROS,
    ZEROES,

    // Statements and clauses (21)
    WITH,
    NO,
    ADVANCING,
    MOVE,
    TO,
    ADD,
    GIVING,
    SUBTRACT,
    FROM,
    MULTIPLY,
    BY,
    DIVIDE,
    INTO,
    REMAINDER,
    COMPUTE,
    IF,
    THEN,
    ELSE,
    END_IF,
    STOP,
    RUN,

    // Relational and logical keywords (7)
    EQUAL,
    GREATER,
    THAN,
    LESS,
    OR,
    AND,
    NOT,

    // Value tokens (4)
    IDENT,
    NUMBER,
    STRING,
    PIC_STRING,

    // Operators and punctuation (13)
    PLUS,
    MINUS,
    STAR,
    SLASH,
    STAR_STAR,
    EQ,
    GT,
    LT,
    GE,
    LE,
    LPAREN,
    RPAREN,
    PERIOD,

    // End of input (1)
    EOF
}
