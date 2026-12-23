import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.abi.ExperimentalAbiValidation

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.serialization)
}

kotlin {
    explicitApi()
    compilerOptions {
        allWarningsAsErrors = true
    }

    // `checkKotlinAbi` compares the public API with the file in library/api.
    // Run `updateKotlinAbi` after a planned API change.
    @OptIn(ExperimentalAbiValidation::class)
    abiValidation()

    jvm {
        compilerOptions {
            jvmTarget = JvmTarget.JVM_17
            // Refuse Java APIs that are newer than Java 17.
            freeCompilerArgs.add("-Xjdk-release=17")
        }
    }

    sourceSets {
        commonMain.dependencies {
            // Okio types are part of the public API.
            api(libs.okio)
            // The records are @Serializable, so their serializers are part of the public API.
            api(libs.serialization.core)
            implementation(libs.serialization.json)
        }
        jvmMain.dependencies {
            implementation(libs.bouncycastle)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.coroutines.test)
            implementation(libs.okio.fakefilesystem)
        }
        jvmTest.dependencies {
            implementation(libs.json.schema.validator)
        }
    }
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
    // The tests read the shared fixtures from the repository root.
    val root = rootProject.layout.projectDirectory
    inputs.dir(root.dir("Conformance")).withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.dir(root.dir("Schemas")).withPathSensitivity(PathSensitivity.RELATIVE)
    systemProperty("portablememory.root", root.asFile.absolutePath)
    // The tests write sample bundles here. CI checks them with the Python SDK.
    val samples = layout.buildDirectory.dir("sample-bundles")
    outputs.dir(samples).withPropertyName("sampleBundles")
    systemProperty("portablememory.samples", samples.get().asFile.absolutePath)
}
