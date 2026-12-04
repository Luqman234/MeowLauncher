plugins { kotlin("jvm") }
kotlin { jvmToolchain(17) }

dependencies { testImplementation("junit:junit:4.13.2") }

val nativeBuild = layout.buildDirectory.dir("host-native")
val hostNativeTestLibrary by tasks.registering(Exec::class) {
    val nativeSources = rootProject.layout.projectDirectory.dir("app/src/main/cpp")
    inputs.dir(nativeSources)
    outputs.dir(nativeBuild)
    val javaHome = javaToolchains.launcherFor {
        languageVersion.set(JavaLanguageVersion.of(17))
    }.map { it.metadata.installationPath.asFile.absolutePath }
    commandLine(
        "sh", "-eu", "-c",
        "cmake -S \"\$1\" -B \"\$2\" -DCMAKE_BUILD_TYPE=Release && cmake --build \"\$2\"",
        "cmake", nativeSources.asFile.absolutePath, nativeBuild.get().asFile.absolutePath,
    )
    doFirst { environment("JAVA_HOME", javaHome.get()) }
}

tasks.test {
    dependsOn(hostNativeTestLibrary)
    systemProperty("java.library.path", nativeBuild.get().asFile.absolutePath)
    systemProperty("examples.dir", rootProject.file("app/src/main/assets/examples").absolutePath)
}
