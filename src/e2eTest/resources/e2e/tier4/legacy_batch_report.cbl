000100* LEGACY FIXED-FORMAT PERIOD-TERMINATED BATCH REPORT - S3         LEGBAT01
000200/ PAGE EJECT COMMENT LINE IGNORED BY PREPROCESSOR                 LEGBAT02
000300 identification division.                                         LEGBAT03
000400 Program-Id. Legacy-Batch-Report.                                 LEGBAT04
000500     data division.                                               LEGBAT05
000600 Working-Storage Section.                                         LEGBAT06
000700 01 ws-base pic 9(4) value 100.                                   LEGBAT07
000800     01 ws-bonus pic 9(4) value 25.                               LEGBAT08
000900 01 ws-factor pic 9(2) value 3.                                   LEGBAT09
001000 01 ws-deduct pic 9(4) value 75.                                  LEGBAT10
001100 01 ws-total pic S9(4) value 0.                                   LEGBAT11
001200 01 ws-flag pic 9 value 1.                                        LEGBAT12
001300 01 ws-tier pic 9 value 2.                                        LEGBAT13
001400D    DISPLAY "DEBUG-UPPER-IGNORED".                               LEGBAT14
001500d    display "debug-lower-ignored".                               LEGBAT15
001600 Procedure Division.                                              LEGBAT16
001700 add ws-base, ws-bonus giving ws-total.                           LEGBAT17
001800     multiply ws-factor by ws-total.                              LEGBAT18
001900     subtract ws-deduct from ws-total.                            LEGBAT19
002000     divide 4 into ws-total.                                      LEGBAT20
002100     if ws-flag = 1                                               LEGBAT21
002200         if ws-tier = 2                                           LEGBAT22
002300             display "BATCH-MATCH:" ws-total.                     LEGBAT23
002400     display "AFTER-MATCH".                                       LEGBAT24
002500     if ws-flag = 9                                               LEGBAT25
002600         if ws-tier = 2                                           LEGBAT26
002700             display "NEVER-PRINTED".                             LEGBAT27
002800     display "AFTER-SKIP".                                        LEGBAT28
002900/ FINAL SUMMARY CALCULATION                                       LEGBAT29
003000     subtract 100 from ws-total.                                  LEGBAT30
003100   display "FINAL=" ws-total.                                     LEGBAT31
003200     stop run.                                                    LEGBAT32
