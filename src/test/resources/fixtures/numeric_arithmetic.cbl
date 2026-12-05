000100* COMP, COMP-3, COMP-1, COMP-2, DECIMAL ARITHMETIC & COMPUTE      ARIT0001
000200 IDENTIFICATION DIVISION.                                         ARIT0002
000300 PROGRAM-ID. NUMERIC-ARITHMETIC.                                  ARIT0003
000400 DATA DIVISION.                                                   ARIT0004
000500 WORKING-STORAGE SECTION.                                         ARIT0005
000600 01  WS-BIN           PIC S9(5)    USAGE COMP VALUE 100.          ARIT0006
000700 01  WS-BIN-B         PIC 9(4)     BINARY VALUE 25.               ARIT0007
000800 01  WS-PKD           PIC S9(5)V99 COMP-3 VALUE 12.35.            ARIT0008
000900 01  WS-PKD-OUT       PIC S9(5)V99 USAGE IS PACKED-DECIMAL.       ARIT0009
001000 01  WS-FLT1          USAGE COMP-1 VALUE 1.5.                     ARIT0010
001100 01  WS-FLT2          COMP-2 VALUE 2.25.                          ARIT0011
001200 01  WS-FLT-RES       COMP-2.                                     ARIT0012
001300 01  WS-DEC-A         PIC S9(4)V9(2) VALUE 10.50.                 ARIT0013
001400 01  WS-DEC-B         PIC S9(4)V9(2) VALUE 3.25.                  ARIT0014
001500 01  WS-Q             PIC S9(4).                                  ARIT0015
001600 01  WS-R             PIC S9(4).                                  ARIT0016
001700 01  WS-QD            PIC 9(2)V9.                                 ARIT0017
001800 01  WS-RD            PIC 9(2)V99.                                ARIT0018
001900 01  WS-COMP-R        PIC S9(5)V9(4).                             ARIT0019
002000 PROCEDURE DIVISION.                                              ARIT0020
002100     ADD 15 WS-BIN-B TO WS-BIN.                                   ARIT0021
002200     ADD WS-PKD 0.65 GIVING WS-PKD-OUT.                           ARIT0022
002300     DISPLAY WS-BIN "|" WS-PKD-OUT.                               ARIT0023
002400     SUBTRACT 200 FROM WS-BIN.                                    ARIT0024
002500     SUBTRACT WS-DEC-B FROM WS-DEC-A GIVING WS-PKD-OUT.           ARIT0025
002600     DISPLAY WS-BIN "|" WS-PKD-OUT.                               ARIT0026
002700     MULTIPLY 3 BY WS-BIN-B.                                      ARIT0027
002800     MULTIPLY WS-PKD BY 2 GIVING WS-PKD-OUT.                      ARIT0028
002900     DISPLAY WS-BIN-B "|" WS-PKD-OUT.                             ARIT0029
003000     DIVIDE 5 INTO WS-BIN-B.                                      ARIT0030
003100     DIVIDE 17 BY 5 GIVING WS-Q REMAINDER WS-R.                   ARIT0031
003200     DIVIDE 10 BY 3 GIVING WS-QD REMAINDER WS-RD.                 ARIT0032
003300     DISPLAY WS-BIN-B "|" WS-Q "|" WS-R "|" WS-QD "|" WS-RD.      ARIT0033
003400     COMPUTE WS-FLT-RES = WS-FLT1 + WS-FLT2 * 2.                  ARIT0034
003500     DISPLAY WS-FLT1 "|" WS-FLT2 "|" WS-FLT-RES.                  ARIT0035
003600     COMPUTE WS-COMP-R = (10 + 2) * 3 - 4 / 2.                    ARIT0036
003700     DISPLAY WS-COMP-R.                                           ARIT0037
003800     COMPUTE WS-COMP-R = 2 ** 3 ** 2.                             ARIT0038
003900     DISPLAY WS-COMP-R.                                           ARIT0039
004000     COMPUTE WS-COMP-R = -2 ** 2.                                 ARIT0040
004100     DISPLAY WS-COMP-R.                                           ARIT0041
004200     COMPUTE WS-COMP-R = 2 ** -3.                                 ARIT0042
004300     DISPLAY WS-COMP-R.                                           ARIT0043
004400     COMPUTE WS-COMP-R = -(WS-DEC-A - WS-DEC-B).                  ARIT0044
004500     DISPLAY WS-COMP-R.                                           ARIT0045
004600     STOP RUN.                                                    ARIT0046
