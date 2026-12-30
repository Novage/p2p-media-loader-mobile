# Proposal: Swift export for the API on Apple platforms

Not a spec. This proposal describes a design the library does not have, and
the condition that would justify building it. See "`specs/proposals/` is
the one exception" in [`AGENTS.md`](../../AGENTS.md).

## The gap

Swift gets the library's API through an Objective-C header ([api.md](../api.md),
"In Swift"). Some of the API is lost on the way:

- **Default arguments:** Swift gives each argument.
- **Optional numbers:** a setting from a variable needs a type of Kotlin, such as
  `KotlinBoolean(bool: isOff)`.
- **Cancel:** a cancel of a Swift `Task` does not reach a suspending function.
- **Listeners:** without `@Sendable`, a listener of a Swift 6 app can belong to the main
  actor. The app then crashes at the first event, and the compiler does not warn.

## The design

Kotlin's Swift export makes the Swift API of `:core` and `:proxy`, in place of the
Objective-C framework. By its [documentation][docs], it gives plain optional numbers,
overloads, `suspend` functions for Swift's concurrency, and flows as `AsyncSequence`. The
library's events are listeners, so the Kotlin API needs a `Flow` of them too.

JetBrains calls Swift export a Beta that is [ready for production][beta].

## Why not now

Its minimum versions are above the library's (December 2026):

|              | Swift export | The library |
| ------------ | ------------ | ----------- |
| iOS and tvOS | 18.0         | 15.0        |
| macOS        | 15.0         | 12.0        |
| Kotlin       | 2.5.0        | 2.4.21      |

About 88 % of iPhone users have iOS 18 or later, and about 98 % have iOS 15 or later (the
maintainer's figures, December 2026). An app that supports the older versions could not use
the library.

**Until then,** the project writes and maintains its own layer in Swift over the
Objective-C framework. Swift export would replace the framework and most of that layer.

## What it costs

- The Swift code of the apps changes, so it needs a new major version.
- An app must not link both kinds of framework: it would get two Kotlin runtimes.
- Kotlin 2.5 can raise the lowest Kotlin version that an Android app needs.

## To find out first

- Can it make a finished binary package for a public library: an XCFramework, with a
  `Package.swift`?
- Does it keep default arguments, and does a cancel of a `Task` reach Kotlin?
- Is a listener or a player adapter in Swift safe when the main actor is the default?
- Does it work with the binding of the C engine, and how does the size of the library change?

## When to look again

When the library can require iOS 18, tvOS 18 and macOS 15. Read the minimum versions of Swift
export and the share of each iOS version again then, because both change.

[docs]: https://kotlinlang.org/docs/native-swift-export.html
[beta]: https://blog.jetbrains.com/kotlin/2026/12/swift-export-goes-beta/
