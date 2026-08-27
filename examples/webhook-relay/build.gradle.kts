plugins {
    id("buildsrc.convention.kotlin-jvm")
    alias(libs.plugins.kotlinPluginSerialization)
    application
}

dependencies {
    implementation(project(":core"))
    implementation(libs.kotlinxCoroutines)
    // Audit note (F-W3): core hides slf4j (correctly, ADR 0015) — apps that
    // log must declare the facade themselves; nothing tells them that.
    implementation(libs.slf4j.api)
    runtimeOnly(libs.logback.classic)
}

application {
    mainClass = "io.ecsweb.examples.webhooks.WebhookAppKt"
}
