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
