# Kotlin conventions

Use these conventions for Kotlin/JVM code in the modules included by the Gradle build. The [architecture](../architecture/README.md) describes their intended responsibilities and the [code map](../../.ai/metadata/20-code-map.md) identifies the entry points.

## Types, dependencies, and ownership

- Use Kotlin types to express meaningful states and outcomes. Represent a valid missing value separately from a failed read when callers must make different decisions. Prefer exhaustive `when` expressions for fixed outcome sets and handle each outcome at its consumers.
- Pass required dependencies through constructors. Assemble the Paper implementations at the plugin entry point. Add a separate class when a lifecycle or boundary needs its own owner.
- Keep each sender, event, input and temporary result local to the call that owns it. A handler can serve several players. Preserve the order of permission checks, cancellation, reads and writes when extracting a helper.
- Exercise a reused handler more than once when a change could retain per-call state. For example, make one lookup fail, then call the same handler with a different sender and input. Check that only the second sender receives the second result.
- Keep server objects, event conversion, item encoding, persistent-data-container access and server-thread decisions at the platform boundary. Pass plain values to shared rules and format their completed results for the recipient.

## Failures and Java boundaries

Trace a failure from where it originates to each caller that handles it. Preserve the original cause when adding context. Catch a failure where the caller can decide, recover, or report it. Represent failed reads separately from valid empty results, and preserve interruption, cancellation, and cleanup behavior.

Kotlin callers do not declare checked exceptions. Add `@Throws` when a Java-facing API's documented contract requires a declared exception. Compilation and static checks do not establish that callers observe the intended failure behavior.

For the update milestone, a manual check can request a release and report a source failure to its sender. A join notification reads a completed result from the cache. Test these entry points separately, including a cache miss on join.

## KDoc and TODOs

Put a shared KDoc contract on its interface or port so callers and implementations read the same promise. Use implementation KDoc for behavior specific to that implementation. Explain details the signature does not show, such as thread ownership, the meaning of a failure result, or when a block mark becomes durable. Avoid comments that repeat the next line of code.

Use `TODO` for a concrete deferred change or temporary constraint. State what should change and why it is deferred or when to revisit it. Give the most specific return condition available, including a release version when known. Link an issue when both local context and tracking are useful. Update or remove the TODO when its condition is resolved.
