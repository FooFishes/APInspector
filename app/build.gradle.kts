plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
    alias(libs.plugins.room3)
}

/**
 * Release 签名信息：取 Gradle 属性 `apinspector.signing.*`（放在用户级 `~/.gradle/gradle.properties`），
 * 或同名的环境变量 `APINSPECTOR_SIGNING_*`（供 CI 使用）。四项都齐全才签名，否则 release 包不签名。
 */
fun signingValue(name: String): String? =
    providers
        .gradleProperty("apinspector.signing.$name")
        .orElse(providers.environmentVariable("APINSPECTOR_SIGNING_" + name.replace(Regex("([A-Z])"), "_$1").uppercase()))
        .orNull
        ?.takeIf { it.isNotBlank() }

val releaseSigning: Map<String, String>? =
    listOf("storeFile", "storePassword", "keyAlias", "keyPassword")
        .associateWith(::signingValue)
        .takeIf { values -> values.values.all { it != null } }
        ?.mapValues { (_, value) -> checkNotNull(value) }

android {
    namespace = "work.foofish.apinspector"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "work.foofish.apinspector"
        minSdk { version = release(34) }
        targetSdk { version = release(37) }
        versionCode = 1
        versionName = "0.1.0"
    }

    signingConfigs {
        releaseSigning?.let { values ->
            create("release") {
                storeFile = file(values.getValue("storeFile"))
                storePassword = values.getValue("storePassword")
                keyAlias = values.getValue("keyAlias")
                keyPassword = values.getValue("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.findByName("release")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }

    buildFeatures {
        compose = true
    }

    androidResources {
        // 仅中文界面（PRD 1）：丢弃依赖库中其他语言的资源。
        localeFilters += "zh"
    }

    lint {
        warningsAsErrors = true
        // "有新版本可用"取决于上游何时发版，与被检查的改动无关；只提示，不让构建失败。
        informational += setOf("AndroidGradlePluginVersion", "GradleDependency", "NewerVersionAvailable")
    }

    testOptions {
        unitTests.all { it.useJUnitPlatform() }
    }
}

kotlin {
    jvmToolchain(libs.versions.jvm.toolchain.get().toInt())
    compilerOptions {
        allWarningsAsErrors = true
        // 全面使用 Material 3 Expressive 与 Material3 Adaptive（PRD 1.1 / 1.2），
        // 其中大量 API 仍标记为实验性，因此在模块级统一 opt-in。
        optIn.addAll(
            "androidx.compose.material3.ExperimentalMaterial3Api",
            "androidx.compose.material3.ExperimentalMaterial3ExpressiveApi",
            "androidx.compose.material3.adaptive.ExperimentalMaterial3AdaptiveApi",
        )
    }
}

room3 {
    schemaDirectory("$projectDir/schemas")
}

composeCompiler {
    stabilityConfigurationFiles.add(layout.projectDirectory.file("compose-stability.conf"))
}

dependencies {
    implementation(projects.openapi)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material3.adaptive)
    implementation(libs.androidx.compose.material3.adaptive.navigation3)
    implementation(libs.androidx.compose.ui.tooling.preview)
    debugImplementation(libs.androidx.compose.ui.tooling)

    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.navigation3.runtime)
    implementation(libs.androidx.navigation3.ui)
    implementation(libs.androidx.lifecycle.viewmodel.navigation3)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.kotlinx.serialization.core)
    implementation(libs.kotlinx.collections.immutable)

    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.androidx.hilt.lifecycle.viewmodel.compose)

    implementation(libs.androidx.room3.runtime)
    ksp(libs.androidx.room3.compiler)
    implementation(libs.androidx.sqlite.framework)
    implementation(libs.androidx.datastore)
    implementation(libs.kotlinx.serialization.json)

    implementation(libs.okhttp)
    implementation(libs.okhttp.coroutines)

    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.turbine)
}
