---
name: kplayer-kotlin-style
description: Use when writing, reviewing, or refactoring Kotlin code in KPlayer. Apply idiomatic Kotlin features, multiline parameter declarations, trailing commas, and named arguments in shared and platform-specific code.
---

# KPlayer Kotlin style

## Declarations and calls

- Put each parameter of a function, primary constructor, or secondary constructor on its own line, even if there is only one parameter. Indent parameters four spaces, add a trailing comma after the last one, and put the closing parenthesis on its own line. Keep empty parameter lists as `()`.
- Name every explicit argument inside parentheses wherever Kotlin allows it, including single-argument calls. Use the parameter name from the resolved declaration. Preserve argument evaluation order.
- Keep idiomatic trailing lambdas. Use positional syntax where required, including Java method calls and calls through function-type values. Preserve operator and indexing syntax.

## Choosing Kotlin features

- Prefer `val` for values assigned once. Use constructor properties for stored values and plain constructor parameters for inputs used only during initialization.
- Use a `data class` for value objects where structural equality and copying make sense, such as playback options. Keep identity-based objects such as player instances as regular classes.
- Use `when` expressions for branching on playback states or events. When the type is sealed and every case is known, handle each case explicitly so the compiler flags new cases.
- Use nullable types for genuinely optional values. Prefer smart casts, safe calls, or an early return over `!!`. Preserve the distinction between a missing value and a playback error.
- Use default arguments when a default has a clear domain meaning. Preserve existing public overloads, parameter names, and defaults when refactoring the SDK.
- Choose features that simplify the specific code. Keep straightforward control flow when nested scope functions or collection chains would obscure state changes.

## Example

```kotlin
data class PlaybackOptions(
    val autoplay: Boolean = false,
    val startPositionMs: Long = 0L,
)

fun resumeOptions(
    positionMs: Long,
): PlaybackOptions = PlaybackOptions(
    autoplay = true,
    startPositionMs = positionMs,
)

val options = resumeOptions(positionMs = 5_000L)
```

## Verification

Inspect the diff for missed single-argument calls and declarations. Compile the affected source sets and run relevant existing tests. For style-only changes, preserve playback behavior, event order, coroutine lifetimes, and platform interop.
