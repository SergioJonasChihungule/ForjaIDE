// Aplicado ao projeto de exemplo para listar as bibliotecas exatas que o Gradle usaria
allprojects {
    afterEvaluate {
        if (name == "app") {
            dependencies.add("implementation", "androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
            dependencies.add("implementation", "org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
            tasks.register("exportDeps") {
                doLast {
                    val out = File(System.getenv("DEPS_OUT"))
                    out.writeText(configurations.getByName("debugRuntimeClasspath").resolvedConfiguration.resolvedArtifacts
                        .joinToString("\n") { a -> a.moduleVersion.id.run { "$group:$name:$version" } + "|" + a.file.path })
                }
            }
        }
    }
}
