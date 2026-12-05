       IDENTIFICATION DIVISION.
       PROGRAM-ID. TAX-TIER-ENGINE.
       DATA DIVISION.
       WORKING-STORAGE SECTION.
       01 WS-INCOME PIC 9(6) VALUE 85000.
       01 WS-TIER   PIC X(8) VALUE "GOLD".
       01 WS-NOTES  PIC X(6) VALUE SPACES.
       01 WS-CODE   PIC X(5) VALUE "AB".
       01 WS-RATE   PIC 9(2) VALUE 0.
       01 WS-PASS   PIC 9(2) VALUE 0.
       01 WS-A      PIC 9(2) VALUE 10.
       01 WS-B      PIC 9(2) VALUE 20.
       01 WS-C      PIC 9(2) VALUE 30.
       PROCEDURE DIVISION.
           IF WS-A = 10 AND WS-B > WS-A AND WS-A < WS-B
               AND WS-B >= 20 AND WS-A <= 10
               ADD 1 TO WS-PASS
           END-IF.
           IF WS-A IS EQUAL TO 10 AND WS-A NOT EQUAL WS-B
               ADD 1 TO WS-PASS
           END-IF.
           IF WS-C IS GREATER THAN WS-B AND WS-A LESS WS-C
               ADD 1 TO WS-PASS
           END-IF.
           IF WS-B GREATER THAN OR EQUAL TO 20
               AND WS-A IS LESS OR EQUAL 10
               ADD 1 TO WS-PASS
           END-IF.
           IF NOT (WS-A = 99) AND WS-A IS NOT GREATER THAN WS-B
               AND WS-C IS NOT LESS THAN WS-B
               ADD 1 TO WS-PASS
           END-IF.
           IF WS-A GREATER THAN WS-B OR WS-C = 30
               IF WS-C LESS THAN WS-A OR WS-B = 20
                   ADD 1 TO WS-PASS
               END-IF
           END-IF.
           IF WS-A = 10 OR WS-B = 99 AND WS-C = 99
               IF NOT WS-A = 99 AND (WS-B = 20 OR WS-C = 1)
                   ADD 1 TO WS-PASS
               END-IF
           END-IF.
           IF WS-TIER = "GOLD" AND WS-NOTES = SPACES
               AND WS-CODE < "AB!"
               ADD 1 TO WS-PASS
           END-IF.
           IF WS-INCOME >= 50000
               IF WS-TIER IS EQUAL TO "GOLD"
                   MOVE 18 TO WS-RATE
               ELSE
                   MOVE 24 TO WS-RATE
               END-IF
               ADD 1 TO WS-PASS.
           DISPLAY "TIER=[" WS-TIER "] RATE=" WS-RATE
               " PASS=" WS-PASS.
           STOP RUN.
