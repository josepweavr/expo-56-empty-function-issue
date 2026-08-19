# Android crash: `Function(name) { param -> ... }` throws `UnsupportedOperationException: reified type parameter` under Expo SDK 56

## Summary

On Android, a native Expo module that declares a plain synchronous `Function(name) { param -> ... }`
(the `FunctionBuilder` DSL, **not** `AsyncFunction`) with **one or more parameters**, and whose
lambda body ends without an explicit `return@Function <value>`, can crash the app at startup —
during native module registration, before any JS runs — with:

```
FATAL EXCEPTION: main
java.lang.UnsupportedOperationException: This function has a reified type parameter and thus can
only be inlined at compilation time, not called directly.
	at kotlin.jvm.internal.Intrinsics.throwUndefinedForReified(Intrinsics.java:209)
	at kotlin.jvm.internal.Intrinsics.throwUndefinedForReified(Intrinsics.java:203)
	at kotlin.jvm.internal.Intrinsics.reifiedOperationMarker(Intrinsics.java:213)
	at <your module>.definition(<YourModule>.kt:NNNN)
	at expo.modules.kotlin.ModuleHolder.<init>(ModuleHolder.kt:22)
	at expo.modules.kotlin.ModuleRegistry.register(ModuleRegistry.kt:29)
	...
```

This folder contains a **minimal, fully deterministic, from-scratch reproduction** — a blank Expo
app plus one trivial local native module, no proprietary code or dependencies of any kind.

## Environment

- Expo SDK: `^56.0.9` (resolved `expo@56.0.20`, `expo-modules-core@56.0.24` — the latest published
  version at time of writing)
- React Native: `0.85.3`
- Kotlin (resolved compiler plugin): `2.1.20` (`kotlin.Metadata(mv=[2,1,0])` on compiled classes)
- Build type: **release** (minify/R8 **disabled**)
- Confirmed NOT to reproduce under **Expo SDK 54** (`expo-modules-core@3.0.30`) with equivalent
  module code.

## The exact trigger — and the workaround

Any module function declared like this (plain `Function`, not `AsyncFunction`, with at least one
parameter, and the lambda body falling off the end with an implicit `Unit` return) crashes:

```kotlin
Function("doSomething") { input: String ->
  Log.d(LOG_TAG, "doSomething: $input")
}
```

Adding an **explicit labeled return with an explicit value** — nothing else changed — makes the
crash disappear:

```kotlin
Function("doSomething") { input: String ->
  Log.d(LOG_TAG, "doSomething: $input")
  return@Function Unit
}
```

We verified this pairing directly: same class, same field, same log call, same parameter, same
`build.gradle`, full clean between builds, fresh uninstall/reinstall before each launch — the first
crashes reliably, the second doesn't, on repeated runs.

Other things that also avoid it (documented for completeness, not because they're preferable
fixes):

- Removing the parameter entirely (`Function("doSomething") { "no args" }`) — does not crash.
- Switching to `AsyncFunction` with a trailing `Promise` parameter — does not crash:

```kotlin
AsyncFunction("doSomething") { input: String, promise: Promise ->
  promise.resolve("received: $input")
}
```

## How we isolated it

We originally hit this in a large production module (~800 lines, ~20 registered
functions/methods, several `AsyncFunction`s using `Coroutine {}`, plus normal `Function`s). Over an
extensive bisection process (with the full clean sequence above run before every rebuild) we:

1. Ruled out the `Coroutine {}` / suspend-function pattern specifically — converting every
   `Coroutine`-based `AsyncFunction` in the file to a `Promise`-based `AsyncFunction` did **not**
   stop the crash on its own.
2. Ruled out scale/complexity, sibling files, View/Prop registrations, and third-party
   dependencies — trivializing every other function body, removing unrelated files, and removing
   all other native dependencies did not stop the crash as long as at least one plain parameterized
   `Function` (with an implicit-`Unit`-return body) remained.
3. Ruled out `jvmTarget`/core library desugaring build settings and dependency graph
   size/composition — we found a second real native module in the same production app that used
   the same `Function(param) { ... }` shape but never crashed, and initially suspected its
   `jvmTarget = '17'` + core library desugaring settings, or its larger dependency list, were
   protective. Cloning those settings and dependencies onto the isolated repro did not stop the
   crash, disproving both.
4. Bisected down to a **single function** — a plain `Function(name) { param -> ... }` with at
   least one parameter and an implicit `Unit` return, in an otherwise-empty module, in an
   otherwise-blank Expo app — reproduces it deterministically.
5. Found the actual workaround: adding an explicit `return@Function <value>` (e.g.
   `return@Function Unit`) as the last statement in the lambda body makes the crash disappear, with
   everything else — including the `build.gradle` and all other module code — held constant.

## Working theory on the mechanism

`FunctionBuilder.kt`'s parameterized `Body` overloads look like this:

```kotlin
// expo-modules-core, FunctionBuilder.kt
inline fun <reified R, reified P0> Body(
  name: String,
  crossinline body: (p0: P0) -> R
): SyncFunctionComponent {
  return SyncFunctionComponent(name, toArgsArray<P0>(), toReturnType<R>()) { (p0) ->
    enforceType<P0>(p0)
    body(p0)
  }.also {
    functionComponent = it
  }
}
```

`body` is `crossinline`, so the lambda you write gets woven into a newly generated nested lambda at
the same time the compiler is substituting `P0`/`R` for the `toArgsArray<P0>()` and
`toReturnType<R>()` calls (both themselves `inline fun <reified ...>`). Our working theory is that
when the body lambda's `R` type is only *inferred* (falls off the end, implicit `Unit`), the
compiler's inliner doesn't always have an unambiguous binding to anchor `reified R` specialization
on for this particular nested inline/crossinline shape — while an explicit `return@Function <value>`
gives it one, and the reified substitution then completes correctly. We have not found the specific
upstream compiler issue this maps to; this is inference from black-box behavior, not from reading
the Kotlin compiler's own source.

`toArgsArray<P0>()` (in `expo-modules-core`'s `ToArgsArray.kt`) additionally uses a default
parameter value that itself evaluates a reified type expression:

```kotlin
// expo-modules-core, ToArgsArray.kt
inline fun <reified P0> toArgsArray(
  p0: Class<P0> = P0::class.java,   // <-- default value uses the reified type
  converterProvider: TypeConverterProvider? = null
): Array<AnyType> { ... }
```

The 0-arg overload of `Function`'s `Body` (`inline fun Body(crossinline body: () -> Any?)`) never
calls `toArgsArray` at all, consistent with 0-arg `Function` declarations never crashing regardless
of return style.

## Why the reported crash line number is misleading

The stack trace names a line number inside your own module file (e.g. `YourModule.kt:1251`), but
that file may only be a few hundred lines long. This is not evidence the crash comes from your own
code at that literal line. `definition()`'s body is a single Kotlin method into which every
`AsyncFunction`/`Function`/`Coroutine`/`View` DSL call gets bodily inlined, along with several
layers of `expo-modules-core`'s own inline helper chain. The compiler's line-number table for the
fully-inlined method assigns synthetic, sequential line numbers across all of that inlined code,
routinely exceeding your file's real line count. Decoding the class's `SourceDebugExtension` (SMAP)
attribute maps the reported line back to `expo-modules-core`'s own `ReturnType.kt`
(`inline fun <reified T> ReturnTypeProvider.get(): ReturnType { val klass = T::class.java ... }`),
not to anything in the affected module's own file.

## Practical workaround

Add an explicit `return@Function <value>` (e.g. `return@Function Unit` for a function with no
meaningful return value) as the last statement of any affected `Function(name) { param -> ... }`
body. Converting to `AsyncFunction` with a trailing `Promise` parameter also avoids it, but changes
the function's calling convention on the JS side (synchronous value → `Promise`), which may be an
unwanted behavior change; the explicit-return workaround does not change the function's public
signature at all.

## Repro app in this folder

`modules/reified-bug-generic/` contains the isolated trigger (currently in its crashing form, no
explicit `return@Function`). To build:

```bash
yarn install
npx expo prebuild --platform android
cd android
# run the full clean sequence from above, then:
./gradlew :app:assembleRelease
# install android/app/build/outputs/apk/release/app-release.apk
```

To see the workaround in effect, add `return@Function Unit` as the last line of the `doSomething`
function body in
`modules/reified-bug-generic/android/src/main/java/com/genericbug/GenericBugModule.kt`, repeat the
full clean sequence, and rebuild — the crash should no longer occur.
