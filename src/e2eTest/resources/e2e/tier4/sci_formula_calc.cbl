       IDENTIFICATION DIVISION.
       PROGRAM-ID. SCI-FORMULA-CALC.
       DATA DIVISION.
       WORKING-STORAGE SECTION.
       01 WS-MASS     USAGE COMP-1 VALUE 2.5.
       01 WS-VEL      USAGE COMP-2 VALUE 4.0.
       01 WS-ENERGY   USAGE COMP-2 VALUE 0.
       01 WS-DIV-CHK  PIC 9(2) VALUE 0.
       01 WS-POW-NEG  PIC S9(3) VALUE 0.
       01 WS-POW-ASS  PIC 9(3) VALUE 0.
       01 WS-POW-FRAC PIC 9V999 VALUE 0.
       01 WS-X-1      PIC S9(3) VALUE 75.
       01 WS-X-2      PIC S9(3) VALUE 25.
       01 CLASS       PIC S9(3) VALUE 10.
       01 DOUBLE      PIC S9(3) VALUE 6.
       01 1ST-TERM    PIC S9(4) VALUE 0.
       PROCEDURE DIVISION.
           COMPUTE WS-ENERGY = 0.5 * WS-MASS * (WS-VEL ** 2).
           COMPUTE WS-DIV-CHK = 10 / 4 * 2.
           COMPUTE WS-POW-NEG = -2 ** 2.
           COMPUTE WS-POW-ASS = 2 ** 3 ** 2.
           COMPUTE WS-POW-FRAC = 2 ** -3.
           COMPUTE 1ST-TERM =
               ((WS-X-1 - WS-X-2) + (+CLASS - (-DOUBLE))) * 2.
           DISPLAY "KE=" WS-ENERGY "|DIV=" WS-DIV-CHK
               WITH NO ADVANCING.
           DISPLAY "|POW=" WS-POW-NEG "," WS-POW-ASS ","
               WS-POW-FRAC WITH NO ADVANCING.
           DISPLAY "|TERM=" 1ST-TERM.
           STOP RUN.
