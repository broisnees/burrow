plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val uploadStore = System.getenv("BURROW_STORE_FILE")
val uploadPassword = System.getenv("BURROW_STORE_PASSWORD")

android {
    namespace = "app.burrow.android"
    compileSdk = 36
    buildToolsVersion = "35.0.0"

    defaultConfig {
        applicationId = "app.burrow.android"
        minSdk = 26
        targetSdk = 36
        versionCode = System.getenv("BURROW_VERSION_CODE")?.toInt() ?: 11
        versionName = System.getenv("BURROW_VERSION_NAME") ?: "0.0.1"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    // Perf tests run against an optimized, non-debuggable build so numbers match what users get.
    testBuildType = "benchmark"

    signingConfigs {
        if (uploadStore != null) create("upload") {
            storeFile = file(uploadStore)
            storePassword = requireNotNull(uploadPassword)
            keyAlias = "upload"
            keyPassword = uploadPassword
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("upload")
        }
        create("benchmark") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            isMinifyEnabled = false
            isShrinkResources = false
            isDebuggable = false
            matchingFallbacks += "release"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
        // The root log helper is an executable shipped as lib*.so: it must be extracted to disk to run.
        jniLibs.useLegacyPackaging = true
    }
    sourceSets["main"].jniLibs.srcDir(layout.buildDirectory.dir("generated/b00mlog/jniLibs"))
}

/** Compiles the root activity-log helper (src/main/c/b00mlog.c) with the NDK's clang for each ABI. */
val buildB00mLog by tasks.registering {
    val src = file("src/main/c/b00mlog.c")
    val out = layout.buildDirectory.dir("generated/b00mlog/jniLibs")
    inputs.file(src)
    outputs.dir(out)
    doLast {
        val sdk = android.sdkDirectory
        val ndk = sdk.resolve("ndk").listFiles()?.filter { it.isDirectory }?.maxByOrNull { it.name }
            ?: error("Android NDK not found in ${sdk}/ndk")
        val host = ndk.resolve("toolchains/llvm/prebuilt").listFiles()!!.first()
        val targets = mapOf(
            "arm64-v8a" to "aarch64-linux-android26",
            "armeabi-v7a" to "armv7a-linux-androideabi26",
            "x86_64" to "x86_64-linux-android26",
        )
        for ((abi, triple) in targets) {
            val dest = out.get().dir(abi).file("libb00mlog.so").asFile
            dest.parentFile.mkdirs()
            val proc = ProcessBuilder(
                host.resolve("bin/clang").absolutePath, "--target=$triple", "-O2", "-fPIE", "-pie", "-s",
                "-Wall", "-o", dest.absolutePath, src.absolutePath,
            ).redirectErrorStream(true).start()
            val log = proc.inputStream.bufferedReader().readText()
            check(proc.waitFor() == 0) { "b00mlog build failed for $abi:\n$log" }
        }
    }
}
tasks.named("preBuild") { dependsOn(buildB00mLog) }

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.compose.ui:ui")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
    implementation("androidx.profileinstaller:profileinstaller:1.4.1")
    implementation("com.google.android.play:app-update-ktx:2.1.0")
    // Play Core brings Fragment 1.1.0, which breaks registerForActivityResult.
    implementation("androidx.fragment:fragment-ktx:1.8.5")

    testImplementation("junit:junit:4.13.2")
    androidTestImplementation(composeBom)
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test.uiautomator:uiautomator:2.3.0")
    "benchmarkImplementation"("androidx.compose.ui:ui-test-manifest")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
