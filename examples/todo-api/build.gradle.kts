plugins {
    id("buildsrc.convention.kotlin-jvm")
    alias(libs.plugins.kotlinPluginSerialization)
    application
}

dependencies {
    implementation(project(":core"))
    implementation(libs.kotlinxCoroutines)
    implementation(libs.sqlite.jdbc)
    runtimeOnly(libs.logback.classic)
}

application {
    mainClass = "io.ecsweb.examples.todo.TodoAppKt"
}
