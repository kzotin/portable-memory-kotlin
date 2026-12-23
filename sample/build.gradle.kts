import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    application
}

kotlin {
    compilerOptions {
        // As in the library. The Android smoke test also needs it.
        jvmTarget = JvmTarget.JVM_17
        freeCompilerArgs.add("-Xjdk-release=17")
    }
}

java {
    targetCompatibility = JavaVersion.VERSION_17
}

application {
    mainClass = "MainKt"
}

dependencies {
    implementation(project(":library"))
    implementation(libs.coroutines.core)
}
