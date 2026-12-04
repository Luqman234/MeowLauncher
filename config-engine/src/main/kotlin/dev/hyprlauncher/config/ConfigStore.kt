package dev.hyprlauncher.config

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.io.UncheckedIOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import kotlin.io.path.deleteIfExists

/** Files belong to the app. This store has one in-process owner. */
class ConfigStore(private val root: Path) {
    val working: Path = root.resolve("config")
    private val backup = root.resolve("config.previous")
    private val lastGood = root.resolve("last-good.bundle")

    fun workingExists(): Boolean = Files.exists(working, LinkOption.NOFOLLOW_LINKS)
    fun readWorking(): ConfigBundle = ConfigBundle.readDirectory(working)
    fun readLastGood(): ConfigBundle? = readSaved()?.source

    internal fun readSaved(): SavedConfig? = if (Files.exists(lastGood)) {
        DataInputStream(Files.newInputStream(lastGood)).use { input ->
            val version = input.readInt()
            val length = input.readInt()
            if (version != SNAPSHOT_V1 || length !in 1..LuaEvaluator.MAX_RESULT_BYTES)
                throw ConfigException(Diagnostic("Invalid last-known-good snapshot header"))
            val declarations = ByteArray(length)
            input.readFully(declarations)
            SavedConfig(ConfigBundle.readZip(input), declarations)
        }
    } else null

    fun recoverWorkingDirectory() {
        if (!workingExists() && Files.exists(backup, LinkOption.NOFOLLOW_LINKS))
            Files.move(backup, working, StandardCopyOption.ATOMIC_MOVE)
        removeTree(backup)
    }

    internal fun replaceWorking(bundle: ConfigBundle, persist: () -> Unit) {
        Files.createDirectories(root)
        val stage = Files.createTempDirectory(root, "config-stage-")
        try {
            bundle.writeDirectory(stage)
            recoverWorkingDirectory()
            if (workingExists()) Files.move(working, backup, StandardCopyOption.ATOMIC_MOVE)
            try {
                Files.move(stage, working, StandardCopyOption.ATOMIC_MOVE)
                try {
                    persist()
                } catch (failure: IOException) {
                    Files.move(working, stage, StandardCopyOption.ATOMIC_MOVE)
                    throw failure
                } catch (failure: SecurityException) {
                    Files.move(working, stage, StandardCopyOption.ATOMIC_MOVE)
                    throw failure
                }
            } catch (failure: IOException) {
                recoverWorkingDirectory()
                throw failure
            } catch (failure: SecurityException) {
                recoverWorkingDirectory()
                throw failure
            }
        } finally {
            removeTree(stage)
        }
    }

    internal fun saveLastGood(bundle: ConfigBundle, declarations: ByteArray) {
        Files.createDirectories(root)
        val stage = Files.createTempFile(root, "last-good-", ".tmp")
        try {
            FileOutputStream(stage.toFile()).use { file ->
                val data = DataOutputStream(file)
                data.writeInt(SNAPSHOT_V1)
                data.writeInt(declarations.size)
                data.write(declarations)
                val withoutClose = object : OutputStream() {
                    override fun write(value: Int) = file.write(value)
                    override fun write(bytes: ByteArray, offset: Int, length: Int) = file.write(bytes, offset, length)
                }
                bundle.writeZip(withoutClose)
                file.fd.sync()
            }
            Files.move(stage, lastGood, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            stage.deleteIfExists()
        }
    }

    private fun removeTree(root: Path) {
        if (!Files.exists(root, LinkOption.NOFOLLOW_LINKS)) return
        Files.walk(root).use { paths ->
            paths.sorted(Comparator.reverseOrder()).forEach { Files.delete(it) }
        }
    }

    internal data class SavedConfig(val source: ConfigBundle, val declarations: ByteArray)

    private companion object {
        const val SNAPSHOT_V1 = 0x484c4331 // HLC1
    }
}

data class ActiveConfig<T>(val config: LauncherConfig, val prepared: T)
data class ConfigState<T>(val active: ActiveConfig<T>? = null, val diagnostic: Diagnostic? = null)

/** Validates and prepares a candidate before replacing the durable and in-memory snapshots. */
class ConfigSession<T>(
    private val store: ConfigStore,
    private val evaluate: (ConfigBundle) -> ConfigEvaluation = LuaEvaluator()::evaluateSnapshot,
    private val prepare: (LauncherConfig, ConfigBundle) -> T,
) {
    private var accepted: ConfigBundle? = null
    private var state = ConfigState<T>()

    @Synchronized
    fun restore(): ConfigState<T> = update {
        store.recoverWorkingDirectory()
        store.readSaved()?.let { saved ->
            val evaluation = LuaEvaluator.restoreSnapshot(saved.source, saved.declarations)
            val candidate = prepare(evaluation, saved.source)
            accepted = saved.source
            state = ConfigState(candidate)
        }
    }

    @Synchronized
    fun reload(): ConfigState<T> = update { commit(store.readWorking(), replaceWorking = false) }

    @Synchronized
    fun install(read: () -> ConfigBundle): ConfigState<T> = update { commit(read(), replaceWorking = true) }

    @Synchronized
    fun export(output: () -> OutputStream): ConfigState<T> = update(clearDiagnostic = false) {
        store.readWorking().writeZip(output())
    }

    private fun commit(bundle: ConfigBundle, replaceWorking: Boolean) {
        val evaluation = if (bundle.fingerprint == accepted?.fingerprint) null else evaluate(bundle)
        val candidate = if (evaluation == null) checkNotNull(state.active) else prepare(evaluation, bundle)
        if (replaceWorking) {
            store.replaceWorking(bundle) { if (evaluation != null) store.saveLastGood(bundle, evaluation.declarations) }
        } else if (evaluation != null) {
            store.saveLastGood(bundle, evaluation.declarations)
        }
        accepted = bundle
        state = ConfigState(candidate)
    }

    private fun prepare(evaluation: ConfigEvaluation, bundle: ConfigBundle): ActiveConfig<T> {
        return ActiveConfig(evaluation.config, prepare(evaluation.config, bundle))
    }

    private inline fun update(clearDiagnostic: Boolean = true, operation: () -> Unit): ConfigState<T> {
        try {
            if (clearDiagnostic) state = state.copy(diagnostic = null)
            operation()
        } catch (failure: ConfigException) {
            state = state.copy(diagnostic = failure.diagnostic)
        } catch (failure: IOException) {
            state = state.copy(diagnostic = Diagnostic("Configuration storage error: ${failure.message?.take(220) ?: "I/O error"}"))
        } catch (failure: UncheckedIOException) {
            state = state.copy(diagnostic = Diagnostic("Configuration storage error: ${failure.cause?.message?.take(220) ?: "I/O error"}"))
        } catch (failure: SecurityException) {
            state = state.copy(diagnostic = Diagnostic("Configuration access denied: ${failure.message?.take(220) ?: "permission denied"}"))
        }
        return state
    }
}
