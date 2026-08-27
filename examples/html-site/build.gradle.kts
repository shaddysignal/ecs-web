plugins {
    id("buildsrc.convention.kotlin-jvm")
    application
}

dependencies {
    implementation(project(":core"))
    implementation(libs.kotlinxCoroutines)
    runtimeOnly(libs.logback.classic)
}

application {
    mainClass = "io.ecsweb.examples.site.SiteAppKt"
}
