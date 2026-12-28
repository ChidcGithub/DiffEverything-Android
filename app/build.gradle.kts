plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

fun engineProperty(path: String, pattern: String): String {
    val text = providers.fileContents(rootProject.layout.projectDirectory.file("engine/$path")).asText.get()
    return requireNotNull(Regex(pattern,RegexOption.MULTILINE).find(text)) { "Missing engine metadata in $path" }
        .groupValues[1]
}
val engineVersion = engineProperty("upstream.json",""""version":\s*"([^"]+)"""")
val engineCodename = engineProperty("upstream.json",""""codename":\s*"([^"]+)"""")
val engineRevision = engineProperty("upstream.json",""""revision":\s*"([0-9a-f]{40})"""").take(12)
val appVersion = providers.fileContents(rootProject.layout.projectDirectory.file("version.txt")).asText.get().trim()
val numbers = appVersion.split('.').map(String::toInt)
require(numbers.size == 3 && numbers[0] in 1..2100 && numbers[1] in 0..999 && numbers[2] in 0..999)
// Preserve 1.0.0 = 1 and advance monotonically for minor and major releases.
val appCode = (numbers[0] - 1) * 1_000_000 + numbers[1] * 1_000 + numbers[2] + 1

android {
    namespace = "io.github.chidc.diffeverything"
    ndkVersion = "25.1.8937393"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }
    defaultConfig {
        applicationId = namespace
        minSdk = 26
        targetSdk = 37
        versionCode = appCode
        versionName = appVersion
        buildConfigField("String","ENGINE_VERSION","\"$engineVersion\"")
        buildConfigField("String","ENGINE_CODENAME","\"$engineCodename\"")
        buildConfigField("String","ENGINE_REVISION","\"$engineRevision\"")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    buildFeatures { compose = true; buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    packaging {
        jniLibs {
            useLegacyPackaging = true
            excludes += setOf("**/armeabi-v7a/*.so","**/x86/*.so")
            keepDebugSymbols += "**/libdiff.so"
            keepDebugSymbols += "**/libocr.so"
            keepDebugSymbols += "**/libhdiffz.so"
            keepDebugSymbols += "**/libhpatchz.so"
        }
        resources { excludes += listOf("META-INF/DEPENDENCIES", "META-INF/INDEX.LIST") }
    }
    splits {
        abi {
            isEnable = providers.gradleProperty("splitApks").isPresent
            reset()
            include("arm64-v8a", "x86_64")
            isUniversalApk = true
        }
    }
}

val verifyNativeEngine by tasks.registering(Exec::class) {
    workingDir(rootProject.projectDir)
    commandLine(if (System.getProperty("os.name").startsWith("Windows")) "python" else "python3", "tools/check_engine.py")
}
tasks.matching { it.name == "mergeReleaseJniLibFolders" || it.name == "mergeDebugJniLibFolders" }
    .configureEach { dependsOn(verifyNativeEngine) }

// ReportCompatibilityTest reads these generated desktop reports. Keep an empty
// checkout (quick checks) and a populated release corpus in separate cache entries.
val desktopReports = rootProject.fileTree("work/fixture-reports") {
    include("index.txt", "*.json")
}
tasks.withType<Test>().configureEach {
    inputs.files(desktopReports).withPropertyName("desktopReports").withPathSensitivity(PathSensitivity.RELATIVE)
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        optIn.addAll("androidx.compose.material3.ExperimentalMaterial3Api",
            "androidx.compose.material3.ExperimentalMaterial3ExpressiveApi",
            "androidx.compose.animation.ExperimentalSharedTransitionApi")
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.19.1")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.0")
    implementation("androidx.compose.ui:ui:1.14.0-alpha03")
    implementation("androidx.compose.foundation:foundation:1.14.0-alpha03")
    implementation("androidx.compose.animation:animation:1.14.0-alpha03")
    implementation("androidx.compose.material3:material3:1.6.0-alpha03")
    implementation("androidx.graphics:graphics-shapes:1.1.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20250517")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
}
