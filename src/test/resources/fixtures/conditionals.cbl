000100* STRUCTURED & PERIOD-TERMINATED IF/ELSE & RELATIONAL OPERATORS   COND0001
000200 IDENTIFICATION DIVISION.                                         COND0002
000300 PROGRAM-ID. CONDITIONALS-DEMO.                                   COND0003
000400 DATA DIVISION.                                                   COND0004
000500 WORKING-STORAGE SECTION.                                         COND0005
000600 01  WS-X             PIC S9(3)    VALUE 10.                      COND0006
000700 01  WS-Y             PIC S9(3)    VALUE 20.                      COND0007
000800 01  WS-D1            PIC 9(2)V99  VALUE 1.50.                    COND0008
000900 01  WS-D2            PIC 9(2)V9   VALUE 1.5.                     COND0009
001000 01  WS-STR           PIC X(6)     VALUE "CAT".                   COND0010
001100 01  WS-EMPTY         PIC X(4)     VALUE SPACES.                  COND0011
001200 PROCEDURE DIVISION.                                              COND0012
001300     IF WS-X < WS-Y AND WS-X <= 10 AND WS-Y >= 20                 COND0013
001400         THEN                                                     COND0014
001500         DISPLAY "SYM-TRUE"                                       COND0015
001600     ELSE                                                         COND0016
001700         DISPLAY "SYM-FALSE"                                      COND0017
001800     END-IF.                                                      COND0018
001900     IF (WS-X EQUAL 10 AND WS-Y GREATER THAN OR EQUAL TO 20)      COND0019
002000         AND NOT (WS-Y LESS THAN WS-X)                            COND0020
002100         DISPLAY "ENG-TRUE"                                       COND0021
002200     ELSE                                                         COND0022
002300         DISPLAY "ENG-FALSE"                                      COND0023
002400     END-IF.                                                      COND0024
002500     IF WS-X > 100 OR WS-Y LESS THAN 5                            COND0025
002600         DISPLAY "OR-TRUE"                                        COND0026
002700     ELSE                                                         COND0027
002800         DISPLAY "OR-ELSE"                                        COND0028
002900     END-IF.                                                      COND0029
003000     IF WS-D1 EQUAL TO WS-D2 AND WS-D1 >= 1.50                    COND0030
003100         DISPLAY "DEC-EQ"                                         COND0031
003200     ELSE                                                         COND0032
003300         DISPLAY "DEC-NE"                                         COND0033
003400     END-IF.                                                      COND0034
003500     IF WS-STR = "CAT" AND WS-STR < "DOG"                         COND0035
003600         AND WS-EMPTY EQUAL TO SPACES                             COND0036
003700         DISPLAY "ALPHA-EQ"                                       COND0037
003800     ELSE                                                         COND0038
003900         DISPLAY "ALPHA-NE"                                       COND0039
004000     END-IF.                                                      COND0040
004100     IF WS-X > 0                                                  COND0041
004200         IF WS-Y = 20                                             COND0042
004300             DISPLAY "PERIOD-INNER-THEN"                          COND0043
004400         ELSE                                                     COND0044
004500             DISPLAY "PERIOD-INNER-ELSE".                         COND0045
004600     DISPLAY "AFTER-PERIOD-1".                                    COND0046
004700     IF WS-X = 10                                                 COND0047
004800         IF WS-Y = 99                                             COND0048
004900             DISPLAY "PERIOD-BAD"                                 COND0049
005000         ELSE                                                     COND0050
005100             DISPLAY "PERIOD-ELSE-HIT".                           COND0051
005200     DISPLAY "AFTER-PERIOD-2".                                    COND0052
005300     IF WS-X = 99                                                 COND0053
005400         IF WS-Y = 20                                             COND0054
005500             DISPLAY "SKIP-THEN"                                  COND0055
005600         ELSE                                                     COND0056
005700             DISPLAY "SKIP-ELSE".                                 COND0057
005800     DISPLAY "AFTER-PERIOD-3".                                    COND0058
005900     STOP RUN.                                                    COND0059
