import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    if (project.hasProperty("kitsuBeta")) sourceSets.getByName("debug").assets.srcDir("src/beta/assets")
    namespace = "com.example.procam"
    compileSdk = 36
    buildToolsVersion = "35.0.0"
    ndkVersion = "27.2.12479018"
    testOptions { unitTests.isIncludeAndroidResources = true }
    defaultConfig {
        applicationId = "io.github.feliperosa35_create.kitsu"
        manifestPlaceholders["kitsuLabel"] = "Kitsu Camera"
        minSdk = 29
        targetSdk = 36
        val stableVersionCode = 108
        val stableVersionName = "1.8.4"
        versionCode = when {
            project.hasProperty("kitsuBeta") -> 123
            project.hasProperty("filmLooksLab") -> 110
            project.hasProperty("kitsuTest") -> 104
            project.hasProperty("recordingLab") -> 101
            project.hasProperty("kncsLab") -> 10
            project.hasProperty("paperLab") && project.hasProperty("filmTest") -> 9
            project.hasProperty("paperLab") -> 6
            project.findProperty("retinalLab") == "true" -> 6
            project.findProperty("klogLab") == "true" -> 3
            project.hasProperty("eisLab") -> 6
            project.hasProperty("liveLutLab") -> 4
            else -> stableVersionCode
        }
        versionName = if (project.hasProperty("recordingLab")) "1.8.1" else if (project.hasProperty("paperLab") && project.hasProperty("filmTest")) "1.8.0" else if (project.hasProperty("kncsLab") || project.hasProperty("paperLab") || project.hasProperty("eisLab") || project.hasProperty("liveLutLab") || project.findProperty("retinalLab")=="true" || project.findProperty("klogLab")=="true") "1.0.0-steady2.1" else stableVersionName
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    bundle { abi { enableSplit = true } }
    packaging {
        jniLibs {
            useLegacyPackaging = false
            // Cargo strips libfoxycore itself with the pinned Rust toolchain.
            // Do not let AGP strip it a second time: the optional local NDK
            // installation otherwise changes APK bytes between build hosts.
            keepDebugSymbols.add("**/libfoxycore.so")
        }
    }
    // Chave de upload: crie keystore.properties (veja LEIA-ME_PUBLICAR.md). Fica fora do git.
    val ksFile = rootProject.file("keystore.properties")
    val ksProps = Properties().apply { if (ksFile.isFile) ksFile.inputStream().use { load(it) } }
    signingConfigs {
        if (ksFile.isFile && !project.hasProperty("signExternally")) {
            create("upload") {
                storeFile = rootProject.file(ksProps.getProperty("storeFile"))
                storePassword = ksProps.getProperty("storePassword")
                keyAlias = ksProps.getProperty("keyAlias")
                keyPassword = ksProps.getProperty("keyPassword")
            }
        }
    }
    buildTypes {
        debug {
            if (project.hasProperty("kitsuBeta")) {
                applicationIdSuffix = ".beta"
                manifestPlaceholders["kitsuLabel"] = "Kitsu Beta"
                versionNameSuffix = "-beta.13"
            } else if (project.hasProperty("filmLooksLab")) {
                applicationIdSuffix = ".filmlookslab"
                manifestPlaceholders["kitsuLabel"] = "Kitsu Film Lab"
                versionNameSuffix = "-filmlooks.3"
            } else if (project.hasProperty("recordingLab")) {
                applicationIdSuffix = ".recordinglab"
                manifestPlaceholders["kitsuLabel"] = "Kitsu Test"
                versionNameSuffix = "-recording-test"
            } else if (project.hasProperty("kncsLab")) {
                applicationIdSuffix = ".kncslab"
                versionNameSuffix = "-kncs1.3"
            } else if (project.hasProperty("paperLab")) {
                isDebuggable = false
                val filmTest = project.hasProperty("filmTest")
                applicationIdSuffix = if (filmTest && project.hasProperty("updateLab")) ".paperlab.filme.updater" else if (filmTest) ".paperlab.filme" else ".paperlab"
                if (filmTest) versionNameSuffix = "-en-pt-update-test" else versionNameSuffix = "-paper.6"
            } else if (project.hasProperty("eisLab")) {
                applicationIdSuffix = ".eislab"
                versionNameSuffix = "-selfie3.0-eis1-steadyplus"
            } else if (project.hasProperty("liveLutLab")) {
                applicationIdSuffix = ".livelutlab2"
                versionNameSuffix = "-lut-live2.1-selfie3.0"
            }
            // Isolated testing package. The production ID and signing are unchanged.
            if (project.findProperty("klogLab")=="true") {
                applicationIdSuffix=".kloglab"
                versionNameSuffix="-klog14-lab"
            }
        }
        if (project.findProperty("retinalLab")=="true") {
            getByName("debug") {
                applicationIdSuffix=if (project.findProperty("parallelLab")=="true") ".selfie22lab" else ".retinallab"
                versionNameSuffix="-selfie2.2"
            }
        }
        release {
            // Isolated, optimized preview. Never use production signing for this package.
            if (project.hasProperty("templatePreview")) {
                applicationIdSuffix = ".templatefree"
                versionNameSuffix = "-preview.2"
            } else if (project.hasProperty("selfieHdrPreview")) {
                applicationIdSuffix = ".selfiehdrdetail"
                versionNameSuffix = "-preview.4"
            } else if (project.hasProperty("kitsuTest")) {
                applicationIdSuffix = ".analoglab"
                manifestPlaceholders["kitsuLabel"] = "Kitsu"
                versionNameSuffix = "-test.4"
            } else if (project.hasProperty("recordingPreview")) {
                applicationIdSuffix = ".recordingpreview"
                manifestPlaceholders["kitsuLabel"] = "Kitsu Preview"
                versionNameSuffix = "-preview.2"
            }
            // R8: remove código/recursos não usados e otimiza: abre mais rápido e usa menos memória no celular fraco
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // sem keystore.properties o release sai SEM assinatura (não serve para a Play); com ele, assina com a chave de upload
            signingConfig = if (project.hasProperty("templatePreview") || project.hasProperty("selfieHdrPreview") || project.hasProperty("recordingPreview") || project.hasProperty("kitsuTest")) null else signingConfigs.findByName("upload")
        }
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
    implementation("androidx.exifinterface:exifinterface:1.3.7")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.6.1")
    implementation("androidx.core:core-splashscreen:1.0.1")
}

// Native source build (default). No implicit fallback to unverified binaries.
val rustSource = project.findProperty("rust")?.toString() != "false"
val rustAbis = (project.findProperty("rustAbis")?.toString() ?: "arm64-v8a,armeabi-v7a,x86_64,x86")
if (rustSource) {
    val nativeOut = layout.buildDirectory.dir("generated/kitsuJniLibs")
    val targetDir = layout.buildDirectory.dir("kitsuCargoTarget")
    android.sourceSets.getByName("main").jniLibs.setSrcDirs(listOf(nativeOut.get().asFile))
    val buildNative = tasks.register<Exec>("buildKitsuNative") {
        val isWin = System.getProperty("os.name").lowercase().contains("win")
        val python = project.findProperty("pythonCommand")?.toString() ?: if (isWin) "python" else "python3"
        workingDir = rootProject.projectDir
        inputs.files(rootProject.fileTree("native/foxycore") { exclude("target/**") })
        inputs.file(rootProject.file("tools/build/build_native.py"))
        inputs.file(rootProject.file("rust-toolchain.toml"))
        inputs.property("abis", rustAbis)
        outputs.dir(nativeOut)
        val args = mutableListOf(python, rootProject.file("tools/build/build_native.py").absolutePath,
            "--output", nativeOut.get().asFile.absolutePath, "--target-dir", targetDir.get().asFile.absolutePath,
            "--abis", rustAbis)
        if (project.hasProperty("rustOffline")) args.add("--offline")
        commandLine(args)
    }
    tasks.matching { it.name == "preBuild" || (it.name.startsWith("merge") && it.name.endsWith("JniLibFolders")) }
        .configureEach { dependsOn(buildNative) }
} else {
    tasks.matching { it.name == "preBuild" }.configureEach {
        doFirst {
            val missing = rustAbis.split(",").filter { !file("src/main/jniLibs/$it/libfoxycore.so").isFile }
            check(missing.isEmpty()) { "No verified prebuilt native binaries for $missing. Build with Rust enabled." }
        }
    }
}
