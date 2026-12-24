import java.io.File

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// POCO default. Pass -PuniversalApk=true to package all supplied ABIs.
val universalApk = providers.gradleProperty("universalApk").map { it.toBooleanStrict() }.orElse(false).get()
val abiSuffix = if (universalApk) "-universal" else "-arm64"

android {
    namespace = "com.mobilemcp.pro"
    compileSdk = 34
    compileSdkExtension = 12

    defaultConfig {
        applicationId = "com.mobilemcp.pro.homepreview"
        minSdk = 30
        targetSdk = 34
        versionCode = 131
        if (!universalApk) ndk { abiFilters.add("arm64-v8a") }
        versionName = "5.3.0-poco"
    }

    providers.gradleProperty("pocoEmbeddedDir").orNull?.let { payload ->
        val root = File(payload)
        require(File(root, "assets/poco-runtime.zip").isFile) { "Run embedded/prepare.py first" }
        sourceSets["main"].jniLibs.srcDir(File(root, "libs"))
        sourceSets["main"].assets.srcDir(File(root, "assets"))
        packaging.jniLibs.useLegacyPackaging = true
        packaging.jniLibs.keepDebugSymbols += "**/libpoco_*.so"
        androidResources.noCompress += "zip"
    }

    packaging { resources { excludes += setOf("META-INF/DEPENDENCIES", "META-INF/LICENSE", "META-INF/LICENSE.txt", "META-INF/NOTICE", "META-INF/NOTICE.txt", "META-INF/versions/9/OSGI-INF/MANIFEST.MF") } }
    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        viewBinding = true
        buildConfig = true
    }
}

dependencies {
    testImplementation(fileTree(File(gradle.gradleHomeDir,"lib")) { include("junit-4*.jar","hamcrest-core-*.jar") })
    implementation(fileTree("libs/adb") { include("*.jar", "*.aar") })
    implementation("com.google.mlkit:text-recognition:16.0.1")
    implementation("androidx.core:core-ktx:1.12.0")
    implementation("androidx.appcompat:appcompat:1.6.1")
    implementation("com.google.android.material:material:1.11.0")
    implementation("androidx.constraintlayout:constraintlayout:2.1.4")
    implementation("org.java-websocket:Java-WebSocket:1.5.6")
    implementation("com.google.code.gson:gson:2.10.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.7.3")
}

// Export each successful debug build to shared Downloads.
val downloadVersion = android.defaultConfig.versionName!!.removeSuffix("-poco")
val debugApk = layout.buildDirectory.file("outputs/apk/debug/app-debug.apk")
tasks.matching { it.name == "assembleDebug" }.configureEach {
    doLast {
        val folder = providers.gradleProperty("apkExportDirectory").orNull?.let { File(it).apply { mkdirs() } }
            ?: File("/sdcard/Download").takeIf { it.isDirectory && it.canWrite() } ?: return@doLast
        val destination = File(folder, "POCO-$downloadVersion$abiSuffix.apk")
        debugApk.get().asFile.copyTo(destination, overwrite = true)
        logger.lifecycle("APK exported: "+destination.absolutePath+" ("+destination.length()+" bytes)")
    }
}

// POCO deployment uses the package replacement receiver, without opening the UI.
tasks.register<Exec>("deployBackground") {
    dependsOn("assembleDebug")
    commandLine("bash", rootProject.file("deploy-background.sh").absolutePath, debugApk.get().asFile.absolutePath)
}
tasks.register<Exec>("verifyBackground") {
    commandLine("bash", rootProject.file("deploy-background.sh").absolutePath, "--check")
}


// Run the same compiled JUnit 4 release tests without Gradle's TCP test-worker
// protocol. The standard testReleaseUnitTest task stays available.
tasks.register<JavaExec>("testReleaseLocal") {
    dependsOn("compileReleaseUnitTestKotlin", "compileReleaseUnitTestJavaWithJavac", "processReleaseUnitTestJavaRes", "bundleReleaseClassesToRuntimeJar")
    mainClass.set("org.junit.runner.JUnitCore")
    doFirst {
        val suite = tasks.named<org.gradle.api.tasks.testing.Test>("testReleaseUnitTest").get()
        classpath = files(suite.testClassesDirs, suite.classpath)
        val names = suite.testClassesDirs.files.flatMap { dir ->
            if (!dir.isDirectory) emptyList() else dir.walkTopDown()
                .filter { it.isFile && it.name.endsWith("Test.class") && !it.name.contains('$') }
                .map { it.relativeTo(dir).invariantSeparatorsPath.removeSuffix(".class").replace('/', '.') }.toList()
        }.distinct().sorted()
        setArgs(names)
    }
}
