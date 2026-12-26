import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "com.example.procam"
    compileSdk = 36
    testOptions { unitTests.isIncludeAndroidResources = true }
    defaultConfig {
        applicationId = "io.github.feliperosa35_create.kitsu"
        minSdk = 29
        targetSdk = 36
        versionCode = when {
            project.hasProperty("kncsLab") -> 10
            project.hasProperty("paperLab") && project.hasProperty("filmTest") -> 9
            project.hasProperty("paperLab") -> 6
            project.findProperty("retinalLab") == "true" -> 6
            project.findProperty("klogLab") == "true" -> 3
            project.hasProperty("eisLab") -> 6
            project.hasProperty("liveLutLab") -> 4
            else -> 100
        }
        versionName = if (project.hasProperty("paperLab") && project.hasProperty("filmTest")) "1.8.0" else if (project.hasProperty("kncsLab") || project.hasProperty("paperLab") || project.hasProperty("eisLab") || project.hasProperty("liveLutLab") || project.findProperty("retinalLab")=="true" || project.findProperty("klogLab")=="true") "1.0.0-steady2.1" else "1.8.0"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    bundle { abi { enableSplit = true } }
    packaging { jniLibs { useLegacyPackaging = false } }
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
            if (project.hasProperty("kncsLab")) {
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
            // R8: remove código/recursos não usados e otimiza: abre mais rápido e usa menos memória no celular fraco
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // sem keystore.properties o release sai SEM assinatura (não serve para a Play); com ele, assina com a chave de upload
            signingConfig = signingConfigs.findByName("upload")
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

// ---- Rust (opcional) ----
// gradle.properties: rust=true  (ou -Prust)  -> compila native/foxycore para Android (precisa de rustup, cargo-ndk e do NDK)
// Se o cargo não for encontrado, o build tenta usar as bibliotecas já incluídas no projeto.
if (project.findProperty("rust")?.toString() != "false") { // ligado por padrão (gradle.properties: rust=true); desligue com -Prust=false
    val isWin = System.getProperty("os.name").lowercase().contains("win")
    val exe = if (isWin) "cargo.exe" else "cargo"
    val fromPath = System.getenv("PATH").orEmpty().split(File.pathSeparator).map { File(it, exe) }.firstOrNull { it.isFile }
    val fromHome = File(System.getProperty("user.home"), ".cargo/bin/$exe").takeIf { it.isFile }
    val cargo = fromPath ?: fromHome
    if (cargo == null) {
        logger.warn("Kitsu: 'cargo' não encontrado (Rust não instalado ou fora do PATH do Android Studio). Usando bibliotecas incluídas, se presentes.")
    } else {
        val cargoNdk = tasks.register<Exec>("cargoNdkBuild") {
            workingDir = rootProject.file("native/foxycore")
            // o Android Studio nem sempre herda o PATH do terminal: garante ~/.cargo/bin
            val extra = File(System.getProperty("user.home"), ".cargo/bin").absolutePath
            environment("PATH", extra + File.pathSeparator + System.getenv("PATH").orEmpty())
            // 16 KB: a Play exige libs nativas alinhadas a páginas de 16 KB (Android 15+)
            environment("RUSTFLAGS", "-C link-arg=-Wl,-z,max-page-size=16384")
            // ABIs: recompila as 4 ABIs. Para desenvolvimento local pode-se usar -PrustAbis=arm64-v8a
            val abis = (project.findProperty("rustAbis") as String? ?: "arm64-v8a,armeabi-v7a,x86_64,x86").split(",").map { it.trim() }.filter { it.isNotEmpty() }
            val abiArgs = abis.flatMap { listOf("-t", it) }
            commandLine(listOf(cargo.absolutePath, "ndk") + abiArgs + listOf("--platform","29","-o", file("src/main/jniLibs").absolutePath, "build", "--release", "--locked"))
        }
        tasks.matching { it.name == "preBuild" }.configureEach { dependsOn(cargoNdk) }
    }
}
