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

/** Ferramentas que vão dentro da app e correm no Java do telemóvel. */
val tools: Configuration by configurations.creating
val composePlugin: Configuration by configurations.creating { isTransitive = false }

dependencies {
    val kotlinc = "org.jetbrains.kotlin:kotlin-compiler-embeddable:2.0.21"
    val r8 = "com.android.tools:r8:8.7.18"
    val apksig = "com.android.tools.build:apksig:8.7.2"
    listOf(kotlinc, r8, apksig).forEach { compileOnly(it); tools(it) }
    composePlugin("org.jetbrains.kotlin:kotlin-compose-compiler-plugin-embeddable:2.0.21")
    implementation(project(":core"))
}

tasks.register<Sync>("exportTools") {
    into(rootProject.file("toolchain/out/tools"))
    from(tools)
    from(tasks.jar)
    from(project(":core").tasks.named("jar"))
    from(composePlugin) { rename { "compose-plugin.jar" } }
}

/** Gera um projeto a partir de um modelo, para dele extrair as bibliotecas. */
tasks.register<JavaExec>("sample") {
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set("pt.forja.builder.SampleKt")
    args(rootProject.file("toolchain/out/samples").path)
}

/**
 * Os nomes dos parâmetros do Android, que o android.jar não traz. Vêm do código das assinaturas que a Google
 * põe no mesmo pacote do SDK (`-PandroidStubs=` indica outro ficheiro, onde não houver SDK).
 */
val parameterNames = tasks.register<JavaExec>("parameterNames") {
    val sdk = System.getenv("ANDROID_HOME") ?: System.getenv("ANDROID_SDK_ROOT")
        ?: rootProject.file("local.properties").takeIf { it.exists() }?.let { f -> Properties().apply { f.inputStream().use { load(it) } }.getProperty("sdk.dir") }
    val stubs = providers.gradleProperty("androidStubs").orNull?.let { rootProject.file(it) } ?: File(sdk ?: "sem-sdk", "platforms/android-35/android-stubs-src.jar")
    val out = layout.buildDirectory.dir("nomes")
    inputs.file(stubs)
    outputs.dir(out)
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set("pt.forja.builder.NamesGenerator")
    args(stubs.path, out.get().asFile.path)
}

/**
 * A documentação do Android e das bibliotecas que vêm com a Forja (`toolchain/fontes.txt`), lida do código-fonte delas. Assim aparece
 * sem Internet. O que se descarrega fica na cache do Gradle.
 */
val documentation = tasks.register<JavaExec>("documentation") {
    val sdk = System.getenv("ANDROID_HOME") ?: System.getenv("ANDROID_SDK_ROOT")
        ?: rootProject.file("local.properties").takeIf { it.exists() }?.let { f -> Properties().apply { f.inputStream().use { load(it) } }.getProperty("sdk.dir") }
    val stubs = providers.gradleProperty("androidStubs").orNull?.let { rootProject.file(it) } ?: File(sdk ?: "sem-sdk", "platforms/android-35/android-stubs-src.jar")
    val list = rootProject.file("toolchain/fontes.txt")
    val out = layout.buildDirectory.dir("documentacao")
    inputs.files(stubs, list)
    outputs.dir(out)
    classpath = sourceSets.main.get().runtimeClasspath + tools
    mainClass.set("pt.forja.builder.DocsGenerator")
    maxHeapSize = "2g"
    args(stubs.path, list.path, out.get().asFile.path, gradle.gradleUserHomeDir.resolve("caches/forja-fontes").path)
}
// no telemóvel, os dois índices vêm da Forja instalada: gerá-los pedia centenas de MB de código-fonte e muita memória
val phone: String? = System.getenv("FORJA_PROPRIA")
tasks.jar { if (phone != null) from(zipTree("$phone/assets/motor/forja-builder.jar")) { include("nomes/**", "docs/**") } else { from(parameterNames); from(documentation) } }

/** Posto com -Xbootclasspath/a no Java do telemóvel. Ver [pt.forja.builder.SqlGenerator]. */
val sqlClasses = tasks.register<JavaExec>("sqlClasses") {
    val out = layout.buildDirectory.dir("sql")
    outputs.dir(out)
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set("pt.forja.builder.SqlGenerator")
    args(out.get().asFile.path)
}
/** Posto com --patch-module no Java do telemóvel. Ver [pt.forja.builder.DesktopGenerator]. */
val desktopClasses = tasks.register<JavaExec>("desktopClasses") {
    val out = layout.buildDirectory.dir("desktop")
    outputs.dir(out)
    classpath = sourceSets.main.get().runtimeClasspath + tools
    mainClass.set("pt.forja.builder.DesktopGenerator")
    args(out.get().asFile.path)
}
tasks.register<Jar>("desktopJar") {
    from(desktopClasses)
    archiveFileName.set("java-desktop.jar")
    destinationDirectory.set(layout.buildDirectory.dir("arranque"))
}
tasks.register<Jar>("sqlJar") {
    from(sqlClasses)
    archiveFileName.set("java-sql.jar")
    destinationDirectory.set(layout.buildDirectory.dir("arranque"))
}
