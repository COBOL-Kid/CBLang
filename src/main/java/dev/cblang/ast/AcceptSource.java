package dev.cblang.ast;

public enum AcceptSource {
  STDIN,
  DATE,
  DATE_YYYYMMDD,
  DAY,
  DAY_YYYYDDD,
  DAY_OF_WEEK,
  TIME,
  COMMAND_LINE,
  ENVIRONMENT_VALUE,
  ENVIRONMENT
}
