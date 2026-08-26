# 0001 — Pin the build JVM with Gradle Daemon JVM criteria

**Date:** 2026-08-26 · **Status:** accepted

## Context

`./gradlew build` failed on a machine whose default `java` is 11, even though the
project already used two mechanisms that *look* like they should handle this:

- `jvmToolchain(21)` in the convention plugin and in `buildSrc`
- the Foojay resolver plugin in `settings.gradle.kts`

The failure happened in `buildSrc` dependency resolution before any compilation.

## The key insight: three different JVMs are involved in a Gradle build

1. **The launcher JVM** — runs the `gradlew` script itself.
2. **The daemon JVM** — the long-lived process that executes the build logic
   (including compiling `buildSrc` and running plugins).
3. **Toolchain JVMs** — what `jvmToolchain(21)` controls: the JDK used to
   *compile and test your production code*, provisioned per-task.

`jvmToolchain` + Foojay only fix #3. `buildSrc` and the Kotlin Gradle plugin run
inside the **daemon** (#2), and the Kotlin Gradle plugin 2.x ships metadata
requiring Java 21 — so a daemon on Java 11 dies before toolchains ever matter.

## Options

1. Document "set `JAVA_HOME` to a JDK 21" in the README — works, but every
   contributor and CI job must remember it; the build is not self-describing.
2. `org.gradle.java.home` in `gradle.properties` — machine-specific absolute
   path; breaks the moment the file is committed.
3. **Daemon JVM criteria** (Gradle 8.8+): `./gradlew updateDaemonJvm
   --jvm-version=21` generates `gradle/gradle-daemon-jvm.properties`, which is
   committed. Gradle then finds — or auto-downloads via the embedded Foojay
   URLs — a Java 21 JDK for the daemon, regardless of what launched it.

## Decision

Option 3. `gradle/gradle-daemon-jvm.properties` is committed; it pins
`toolchainVersion=21` plus per-OS download URLs.

## Why

It makes the repository self-contained: `git clone && ./gradlew build` works on
any machine with *any* Java new enough to start the launcher. The requirement
lives in versioned configuration instead of tribal knowledge.

Trade-off: first build on a machine without a local JDK 21 downloads one
(~200 MB). Acceptable for a dev-machine project.

## Revisit when

Bumping the Kotlin or Java version — regenerate the file with `updateDaemonJvm`.
