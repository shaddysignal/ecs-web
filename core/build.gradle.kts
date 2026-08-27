plugins {
    // Apply the shared build logic from a convention plugin.
    // The shared code is located in `buildSrc/src/main/kotlin/kotlin-jvm.gradle.kts`.
    id("buildsrc.convention.kotlin-jvm")
    // ADR 0019's rule — the plugin goes where @Serializable classes live —
    // now includes core's own test DTOs.
    alias(libs.plugins.kotlinPluginSerialization)
    // JMH benchmarks under src/jmh (ADR 0017): ./gradlew :core:jmh
    alias(libs.plugins.jmh)
}

dependencies {
    implementation(libs.kotlinxCoroutines)
    implementation(libs.kotlinxCoroutinesSlf4j)

    // `api`, not `implementation`: jsonResponse() is public inline — its body
    // compiles into callers, so they need the serialization runtime (ADR 0019).
    api(libs.kotlinxSerialization)

    // Facade only — the application chooses the logging implementation (ADR 0015).
    implementation(libs.slf4j.api)

    // Netty, fine-grained (ADR 0006): handler brings transport/buffer/codec transitively.
    // All of it is `implementation`: since ADR 0021 the public API speaks only
    // framework-own types, so no Netty type escapes this module.
    implementation(libs.netty.handler)
    implementation(libs.netty.codec.http)
    implementation(libs.netty.codec.http2)
    implementation(libs.netty.transport.classes.epoll)
    implementation(libs.netty.transport.classes.kqueue)

    // Native transport binaries are only needed at runtime, per target OS/arch.
    // TOML version catalogs cannot express classifiers, hence variantOf here.
    runtimeOnly(variantOf(libs.netty.transport.native.epoll) { classifier("linux-x86_64") })
    runtimeOnly(variantOf(libs.netty.transport.native.epoll) { classifier("linux-aarch_64") })
    runtimeOnly(variantOf(libs.netty.transport.native.kqueue) { classifier("osx-x86_64") })
    runtimeOnly(variantOf(libs.netty.transport.native.kqueue) { classifier("osx-aarch_64") })

    testImplementation(kotlin("test"))
    // Tests are an "application" context (ADR 0015): without a backend slf4j's
    // MDC is a silent no-op, which would make the MDC test meaningless.
    testRuntimeOnly(libs.logback.classic)
    // Throwaway certs for the TLS end-to-end test (ADR 0026).
    testRuntimeOnly(libs.bcpkix)
}

tasks.test {
    // The h2 E2E test uses java.net.http against a throwaway self-signed cert;
    // the client has no per-connection hostname-verifier hook, so it's disabled
    // JVM-wide for tests only. Never ship this flag.
    systemProperty("jdk.internal.httpclient.disableHostnameVerification", "true")
}

jmh {
    // Small-but-honest defaults; raise for serious measurement runs.
    fork = 1
    warmupIterations = 2
    iterations = 3
    timeOnIteration = "1s"
    warmup = "1s"
}
