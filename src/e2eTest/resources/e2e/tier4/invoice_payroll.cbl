000100* INVOICE & PAYROLL CALCULATOR - PHASE 1 E2E SCENARIO S2          INVPAY01
000200 IDENTIFICATION DIVISION.                                         INVPAY02
000300 PROGRAM-ID. INVOICE-PAYROLL.                                     INVPAY03
000400 ENVIRONMENT DIVISION.                                            INVPAY04
000500 DATA DIVISION.                                                   INVPAY05
000600 WORKING-STORAGE SECTION.                                         INVPAY06
000700 01 WS-CUSTOMER  PIC X(20) VALUE "ACME CORP".                     INVPAY07
000800 01 WS-TIER      PIC X(8) VALUE "GOLD".                           INVPAY08
000900 01 WS-QTY       PIC 9(4) USAGE BINARY VALUE 12.                  INVPAY09
001000 01 WS-UNIT-PRC  PIC S9(7)V99 USAGE COMP-3 VALUE 125.00.          INVPAY10
001100 01 WS-TAX-RATE  USAGE COMP-2 VALUE 0.125.                        INVPAY11
001200 01 WS-SUBTOTAL  PIC S9(7)V99 COMP-3 VALUE 0.                     INVPAY12
001300 01 WS-DISCOUNT  PIC S9(7)V99 COMP-3 VALUE 0.                     INVPAY13
001400 01 WS-NET-AMT   PIC S9(7)V99 COMP-3 VALUE 0.                     INVPAY14
001500 01 WS-TAX-AMT   PIC S9(7)V99 COMP-3 VALUE 0.                     INVPAY15
001600 01 WS-TOTAL     PIC S9(7)V99 COMP-3 VALUE 0.                     INVPAY16
001700 01 WS-INST-AMT  PIC S9(7)V99 COMP-3 VALUE 0.                     INVPAY17
001800 01 WS-INST-REM  PIC S9(7)V99 COMP-3 VALUE 0.                     INVPAY18
001900 PROCEDURE DIVISION.                                              INVPAY19
002000     DISPLAY "=== ACME INVOICE & PAYROLL SUMMARY REPORT ----------INVPAY20
002100-    "=== END ===".                                               INVPAY21
002200     IF WS-TIER NOT EQUAL TO "GOLD"                               INVPAY22
002300         AND WS-TIER NOT EQUAL TO "SILVER"                        INVPAY23
002400         DISPLAY "INVALID TIER"                                   INVPAY24
002500         STOP RUN                                                 INVPAY25
002600     END-IF.                                                      INVPAY26
002700     COMPUTE WS-SUBTOTAL = WS-QTY * WS-UNIT-PRC.                  INVPAY27
002800     IF WS-TIER IS EQUAL TO "GOLD"                                INVPAY28
002900         AND (WS-QTY >= 10 OR WS-SUBTOTAL > 1000)                 INVPAY29
003000         IF NOT (WS-SUBTOTAL < 1500)                              INVPAY30
003100             COMPUTE WS-DISCOUNT = WS-SUBTOTAL * 0.10             INVPAY31
003200         ELSE                                                     INVPAY32
003300             COMPUTE WS-DISCOUNT = WS-SUBTOTAL * 0.05             INVPAY33
003400         END-IF                                                   INVPAY34
003500     ELSE                                                         INVPAY35
003600         MOVE 0 TO WS-DISCOUNT                                    INVPAY36
003700     END-IF.                                                      INVPAY37
003800     SUBTRACT WS-DISCOUNT FROM WS-SUBTOTAL GIVING WS-NET-AMT.     INVPAY38
003900     COMPUTE WS-TAX-AMT = WS-NET-AMT * WS-TAX-RATE.               INVPAY39
004000     ADD WS-NET-AMT WS-TAX-AMT GIVING WS-TOTAL.                   INVPAY40
004100     DIVIDE WS-TOTAL BY 4                                         INVPAY41
004200         GIVING WS-INST-AMT REMAINDER WS-INST-REM.                INVPAY42
004300     DISPLAY "CUSTOMER=[" WS-CUSTOMER "] " WITH NO ADVANCING.     INVPAY43
004400     DISPLAY "TIER=[" WS-TIER "]".                                INVPAY44
004500     DISPLAY "SUB=" WS-SUBTOTAL " DISC=" WS-DISCOUNT.             INVPAY45
004600     DISPLAY "NET=" WS-NET-AMT " TAX=" WS-TAX-AMT                 INVPAY46
004700         " TOT=" WS-TOTAL.                                        INVPAY47
004800     DISPLAY "4X=" WS-INST-AMT " REM=" WS-INST-REM.               INVPAY48
004900     STOP RUN.                                                    INVPAY49
