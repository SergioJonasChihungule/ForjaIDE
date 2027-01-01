import java.util.Properties

plugins {
    id("org.jetbrains.kotlin.jvm")
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    // a última série que ainda corre no Android 8
    implementation("org.eclipse.jgit:org.eclipse.jgit:5.13.3.202401111512-r")
    testImplementation("junit:junit:4.13.2")
}

/**
 * Tudo o que existe em XML no Android (atributos, valores, vistas, permissões), lido do SDK. Vai em `assets/xml` na app.
 * Ver [pt.forja.core.XmlCatalog].
 */
tasks.register<JavaExec>("xmlCatalog") {
    val sdk = System.getenv("ANDROID_HOME") ?: System.getenv("ANDROID_SDK_ROOT")
        ?: rootProject.file("local.properties").takeIf { it.exists() }?.let { f -> Properties().apply { f.inputStream().use { load(it) } }.getProperty("sdk.dir") }
    val platform = File(sdk ?: "sem-sdk", "platforms/android-35")
    val out = layout.buildDirectory.file("xml/android.txt")
    inputs.files(File(platform, "data/res/values"), File(platform, "android.jar"))
    outputs.file(out)
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set("pt.forja.core.XmlCatalog")
    args(platform.path, out.get().asFile.path)
}

// o que os testes mostram fica nos registos do GitHub
tasks.test { testLogging { showStandardStreams = true; exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL } }
