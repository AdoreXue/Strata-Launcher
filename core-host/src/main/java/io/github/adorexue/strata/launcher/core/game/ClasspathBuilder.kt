package io.github.adorexue.strata.launcher.core.game

import java.io.File
import java.util.Locale

/**
 * Builds the class path handed to the runtime's boot config (`-Djava.class.path`, ':' separated).
 *
 * Order is fixed and deterministic, which matters because the runtime feeds it straight into
 * JNI_CreateJavaVM and cannot change it afterwards:
 * 1. every jar under libraries/, sorted by path;
 * 2. the instance's client jar (versions/<id>/<id>.jar);
 * 3. LWJGL and other runtime-supplied jars last, so nothing in the instance can shadow them.
 */
object ClasspathBuilder {

    fun classpath(
        gameDirectory: GameDirectory,
        instanceId: String,
        runtimeJars: List<File> = emptyList(),
        separator: String = File.pathSeparator,
    ): String = join(entries(gameDirectory, instanceId, runtimeJars), separator)

    fun entries(
        gameDirectory: GameDirectory,
        instanceId: String,
        runtimeJars: List<File> = emptyList(),
    ): List<File> = buildList {
        addAll(gameDirectory.libraryJars())
        val clientJar = gameDirectory.clientJar(instanceId)
        if (clientJar.isFile) add(clientJar)
        addAll(runtimeJars.filter { it.isFile }.sortedBy { it.name.lowercase(Locale.ROOT) })
    }.distinctBy { it.absolutePath }

    fun join(entries: List<File>, separator: String = File.pathSeparator): String =
        entries.asSequence()
            .map { it.absolutePath }
            .filter { it.isNotBlank() }
            .joinToString(separator)
}
