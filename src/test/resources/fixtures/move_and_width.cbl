000100* MOVE, FIXED-WIDTH PADDING/TRUNCATION, FIGURATIVES, CONTINUATION MOVE0001
000200 IDENTIFICATION DIVISION.                                         MOVE0002
000300 PROGRAM-ID. MOVE-AND-WIDTH.                                      MOVE0003
000400 DATA DIVISION.                                                   MOVE0004
000500 WORKING-STORAGE SECTION.                                         MOVE0005
000600 01  WS-TEXT-8        PIC X(8)    VALUE "HI".                     MOVE0006
000700 01  WS-TEXT-3        PIC XXX.                                    MOVE0007
000800 01  WS-ALPHA-4       PIC A(4)    VALUE "ABCDEF".                 MOVE0008
000900 01  WS-NUM-4         PIC 9999    VALUE 42.                       MOVE0009
001000 01  WS-NUM-3         PIC 9(3).                                   MOVE0010
001100 01  WS-SNUM-4        PIC S9999   VALUE -42.                      MOVE0011
001200 01  WS-DEC           PIC 9(2)V99 VALUE 12.34.                    MOVE0012
001300 77  WS-LONG-NAME     PICTURE IS X(4) VALUE "WORD".               MOVE0013
001400 77  WS-FIG-X         PIC X(4)    VALUE SPACES.                   MOVE0014
001500 77  WS-FIG-9         PIC 9(3)    VALUE ZEROS.                    MOVE0015
001600 PROCEDURE DIVISION.                                              MOVE0016
001700     DISPLAY "[" WS-TEXT-8 "][" WS-ALPHA-4 "][" WS-FIG-X          MOVE0017
001800         "]|" WS-FIG-9.                                           MOVE0018
001900     MOVE "ABCDEFGH" TO WS-TEXT-3.                                MOVE0019
002000     MOVE "OK" TO WS-TEXT-8.                                      MOVE0020
002100     DISPLAY "[" WS-TEXT-3 "][" WS-TEXT-8 "]".                    MOVE0021
002200     MOVE 12345 TO WS-NUM-4 WS-NUM-3.                             MOVE0022
002300     DISPLAY WS-NUM-4 "|" WS-NUM-3.                               MOVE0023
002400     MOVE WS-SNUM-4 TO WS-NUM-4 WS-NUM-3.                         MOVE0024
002500     DISPLAY WS-SNUM-4 "|" WS-NUM-4 "|" WS-NUM-3.                 MOVE0025
002600     MOVE 123.456 TO WS-DEC.                                      MOVE0026
002700     DISPLAY WS-DEC.                                              MOVE0027
002800     MOVE ZEROS TO WS-TEXT-3 WS-NUM-4.                            MOVE0028
002900     MOVE SPACES TO WS-TEXT-8.                                    MOVE0029
003000     DISPLAY "[" WS-TEXT-3 "]|" WS-NUM-4 "|[" WS-TEXT-8 "]".      MOVE0030
003100     DISPLAY "FIXED-FORMAT-COBOL-CONTINUATION-UP-TO-COLUMN-72-END:MOVE0031
003200-    "JOINED!".                                                   MOVE0032
003300     DISPLAY WS-LONG-                                             MOVE0033
003400* INTERVENING COMMENT INSIDE WORD CONTINUATION                    MOVE0034
003500-    NAME.                                                        MOVE0035
003600     STOP RUN.                                                    MOVE0036
