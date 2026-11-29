---
name: sharecontrol-diagnose
description: Diagnose a reported ShareControl runtime or gameplay defect when the cause is unclear, including intermittent failures across events, storage or restarts.
---

# Diagnose a runtime defect

Establish the affected implementation and expected behaviour first. Record the plugin revision or JAR, server build, relevant world policy and permissions, and the state before and after the action. A failure confined to a build job has its own [CI triage workflow](../sharecontrol-ci-triage/SKILL.md).

- Recreate the symptom on a test world or at the narrowest boundary that can demonstrate it. An event-order issue requires a server scenario. A decision with fixed inputs can be isolated on the JVM. Reset the initial state between attempts. For intermittent failures, record the triggering sequence and the number of failures in a stated number of attempts.
- Trace the execution path and identify observations that distinguish competing causes. For example, when a mark appears to vanish after restart, use a known marked block and an ordinary control. Inspect the mark after the accepted placement, after a chunk reload and after restart. A mark already missing before unload directs the next check toward registration or event handling. A mark first lost on reload points toward persistence or decoding.
- Change one relevant condition at a time. Keep enough evidence to distinguish a confirmed cause from a plausible explanation. Use a test copy for state-changing probes and redact private server data from excerpts. [Collaboration](../../rules/70-collaboration.md)
- For diagnosis, return the cause or remaining hypotheses, the decisive observation and a way to repeat the check. When a fix is requested, run the same scenario against the fix and include the neighbouring ordinary path. If the failure could not be observed, describe the limit and the evidence needed. [Verification](../sharecontrol-verify/SKILL.md)
