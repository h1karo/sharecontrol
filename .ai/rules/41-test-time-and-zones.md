---
{
  "routing": "Time-dependent JVM tests, default zones, daylight-saving changes, expiry or timeouts",
  "scope": {
    "contentPaths": ["**/src/{test,integrationTest,serverTest}/**/*.{kt,java}"],
    "content": [
      "\\b(?:Clock|ZoneId|ZoneOffset|TimeZone|ZonedDateTime|LocalDateTime|ClockProvider|currentTimeMillis|nanoTime)\\b",
      "\\b(?:Instant|LocalDate)\\s*\\.\\s*now\\s*\\("
    ]
  },
  "includes": ["docs/development/testing.md#time-and-time-zones"]
}
---
# Testing time and time zones on the JVM

When time can change a JVM test's outcome, apply [Time and time zones](../../docs/development/testing.md#time-and-time-zones). Identify the clock, zone or elapsed-time boundary the claim depends on and check how the test isolates it.
