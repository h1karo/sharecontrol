---
{
  "routing": "A tool or instruction obstacle with a verified remedy could affect later work, or a workflow retrospective is requested",
  "scope": {
    "paths": [".local/agent-friction/**", ".ai/skills/sharecontrol-workflow-retrospective/**"]
  }
}
---
# Recording a workflow obstacle

Capture an unexpected obstacle when investigation has established a cause or a working remedy and the same situation could reasonably affect another task. One occurrence can be enough, for example when a command needs an undocumented runtime or an instruction fails to load. Continue the task once the remedy is known.

Save a short English record under `.local/agent-friction/YYYYMMDD-HHMMSS-topic.md` in the originating checkout. Use local time and a fresh filename. Include the attempted action, observed failure, verified cause or workaround, evidence and any remaining uncertainty. A successful workaround can leave the underlying cause open. Exclude credentials and raw transcripts. [Local artifacts](65-local-artifact-storage.md)

Update a known record for the same episode when new evidence arrives. Otherwise write a new record. Loading earlier episodes belongs to a [requested retrospective](../skills/sharecontrol-workflow-retrospective/SKILL.md). For a read-only or chat-only assignment, pass the observation to the lead or user in chat. Mention a retained record at handoff. Changes to shared guidance or personal settings need scope covering the change.
