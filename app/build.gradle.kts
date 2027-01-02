plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "pt.forja.ide"
    compileSdk = 35

    defaultConfig {
        applicationId = "pt.forja.ide"
        minSdk = 26
        // Até à API 28 o Android deixa executar o compilador extraído para a pasta da aplicação
        targetSdk = 28
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        versionCode = 10
        versionName = "0.8.0"
    }
    signingConfigs {
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }
    buildTypes {
        // Sem R8: o desenhador da pré-visualização procura ícones por reflexão
        release { isMinifyEnabled = false }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
        freeCompilerArgs += listOf(
            "-opt-in=androidx.compose.material3.ExperimentalMaterial3Api",
            "-opt-in=androidx.compose.foundation.ExperimentalFoundationApi",
            "-opt-in=androidx.compose.foundation.layout.ExperimentalLayoutApi"
        )
    }
    buildFeatures {
        compose = true
    }
    // o pseudo-terminal: ver Pty.kt. Sem SDK (a prova em ARM só usa o core e o builder) isto impedia o Gradle de arrancar
    // no telemóvel não há NDK: usa-se a biblioteca da Forja instalada (ver GradleTool.kt)
    val phone = System.getenv("FORJA_PROPRIA")
    if (phone != null) sourceSets["main"].jniLibs.srcDir("$phone/lib")
    else if (System.getenv("ANDROID_HOME") != null || System.getenv("ANDROID_SDK_ROOT") != null || rootProject.file("local.properties").exists()) externalNativeBuild {
        ndkBuild { path = file("src/main/jni/Android.mk") }
    }
    lint {
        checkReleaseBuilds = false
    }
}

dependencies {
    implementation(project(":core"))
    implementation(platform("androidx.compose:compose-bom:2024.10.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    // a mesma versão que o compilador offline usa
    implementation("com.android.tools.build:apksig:8.7.2")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test.uiautomator:uiautomator:2.3.0")
}

// O motor de compilação e análise vai dentro do APK, em assets/motor
evaluationDependsOn(":core")
evaluationDependsOn(":builder")

abstract class CopyEngine : DefaultTask() {
    @get:InputFiles abstract val jars: ConfigurableFileCollection
    @get:InputFiles abstract val catalog: ConfigurableFileCollection
    @get:OutputDirectory abstract val out: DirectoryProperty

    @TaskAction fun copy() {
        val dir = out.get().asFile.resolve("motor")
        dir.deleteRecursively()
        dir.mkdirs()
        jars.forEach { it.copyTo(dir.resolve("forja-${it.name}")) }
        catalog.forEach { it.copyTo(out.get().asFile.resolve("xml/${it.name}"), overwrite = true) }
    }
}

val copyEngine = tasks.register<CopyEngine>("copyEngine") {
    jars.from(project(":core").tasks.named("jar"), project(":builder").tasks.named("jar"), project(":builder").tasks.named("sqlJar"), project(":builder").tasks.named("desktopJar"))
    catalog.from(project(":core").tasks.named("xmlCatalog"))
}

androidComponents {
    onVariants { it.sources.assets?.addGeneratedSourceDirectory(copyEngine, CopyEngine::out) }
}
