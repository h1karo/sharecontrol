# Kotlin conventions

Use these conventions for Kotlin/JVM code in the modules included by the Gradle build. The [architecture](../architecture/README.md) describes their intended responsibilities and the [code map](../../.ai/metadata/20-code-map.md) identifies the entry points.

## Readability

Apply these conventions to new or changed Kotlin source, tests and Gradle Kotlin DSL scripts.

### Control flow and spacing

- Use braces for standalone `if`, `for`, `while` and `do` bodies. Put the opening brace at the end of the header and the body on the following line, even for a single statement. Keep `else`, `catch`, `finally` and the closing `while` of a `do` loop attached to their construct.
- After a standalone control-flow construct, leave one blank line if another statement follows in the same block. Before the construct, separate it from the previous statement unless one or two adjacent statements directly prepare it. Always keep the blank line between completed constructs, including consecutive guards or loops. Put the blank line before any comment belonging to the next step.
- Use one blank line when the operation changes purpose, for example between validating input, reading a block mark and applying the decision. Keep statements that perform one step together. An `if`, `when` or `try` used as a value, a trailing lambda and an Elvis exit such as `val target = findTarget() ?: return` follow the layout of the surrounding expression.

### Conditions and evaluation order

- Keep Boolean checks in conditions, return values, assignments and lambdas simple enough for one line of at most 120 characters, including indentation and surrounding syntax. Use at most three short predicates, counting checks joined by `&&` or `||` across parentheses. Refactor at either limit if the expression would grow further, or earlier if mixed operators hide which rule takes precedence.
- Give a group of checks a name that says what it decides. Use successive guards for alternatives that lead to the same early exit. If a body can continue, splitting the alternatives into independent branches could run it twice. Put an overriding case ahead of the general case when that is the required decision order.
- Preserve which calls and property getters run, how often and in what order. Keep a lookup after its permission, null or type check so short-circuiting and smart casts still apply. Kotlin's Boolean `and` and `or` evaluate both operands. Keep operations inside the same exception, cancellation, resource and lock boundaries, including the order of lock acquisition.

For example, a command that needs a target can express the permission check before the lookup. A denied call then performs no target lookup.

```kotlin
if (!canInspect(sender)) {
    return
}

val target = findTarget(sender) ?: return
inspect(target)
```

### Declarations and calls

- Group related properties, operations and their helpers by purpose. Keep accessors with their property and annotations and KDoc with their declaration. Kotlin evaluates property initializers and `init` blocks in source order. Preserve that order when arranging a class. Keep parameter names and positions stable for callers of an existing primary constructor.
- Keep short signatures, calls and chains on one line when ktlint permits it. When a parameter or argument list spans lines, put one entry per line with the closing parenthesis on the next line. For calls to Kotlin functions or constructors, name arguments when adjacent values of the same type would otherwise be hard to distinguish.
- When wrapping a call chain, start continuation lines with `.` or `?.` where ktlint allows a line break. After a multiline trailing lambda, keep the next call on the same line as the closing brace, as in `}.distinct()`. When a chain changes purpose, or a call contains several nested constructors or transformations, extract a `val` close to its use and name the intermediate result.
- Expand a lambda into separate steps if it both decides and applies an effect. Give nested lambda parameters explicit names when `it` becomes ambiguous. Split nested scope functions if the reader would need to work out which `this` a call uses.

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
