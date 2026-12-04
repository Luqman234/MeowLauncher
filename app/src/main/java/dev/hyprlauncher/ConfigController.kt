package dev.hyprlauncher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.FileObserver
import android.os.Trace
import dev.hyprlauncher.config.ConfigBundle
import dev.hyprlauncher.config.ConfigException
import dev.hyprlauncher.config.ConfigSession
import dev.hyprlauncher.config.ConfigState
import dev.hyprlauncher.config.ConfigStore
import dev.hyprlauncher.config.Diagnostic
import dev.hyprlauncher.config.LauncherConfig
import dev.hyprlauncher.config.LuaEvaluator
import dev.hyprlauncher.config.SourceLocation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.util.concurrent.atomic.AtomicBoolean

class LauncherApplication : android.app.Application() {
    val configuration by lazy { ConfigController(this) }
    val catalog by lazy { AppCatalog(this) }
    val signals by lazy { DeviceSignals(this) }
}

enum class Example(val directory: String, val title: String) {
    MIDNIGHT("midnight", "Midnight"),
    PAPER("paper", "Paper"),
}

class ConfigController(private val context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    private val store = ConfigStore(context.filesDir.toPath())
    private val lua = LuaEvaluator()
    private val session = ConfigSession(
        store,
        evaluate = { bundle -> trace("Hyprlauncher.config.evaluate") { lua.evaluateSnapshot(bundle) } },
        prepare = ::prepareWallpaper,
    )
    private val reloads = Channel<Unit>(Channel.CONFLATED)
    private val changes = Channel<Unit>(Channel.CONFLATED)
    private val operation = AtomicBoolean()
    private val mutableState = MutableStateFlow(ConfigState<Bitmap?>())
    private val mutableBusy = MutableStateFlow(false)
    private val mutableMessage = MutableStateFlow<String?>(null)
    val state = mutableState.asStateFlow()
    val busy = mutableBusy.asStateFlow()
    val message = mutableMessage.asStateFlow()
    private val observers = mutableListOf<FileObserver>()
    @Volatile private var visible = false

    init {
        scope.launch {
            publish(session.restore())
            reload()
            for (request in reloads) reload()
        }
        observeChanges()
    }

    @OptIn(FlowPreview::class)
    private fun observeChanges() {
        scope.launch {
            changes.receiveAsFlow().debounce(240).collect {
                configureObservers()
                if (visible) requestReload()
            }
        }
    }

    fun setVisible(value: Boolean) {
        visible = value
        changes.trySend(Unit)
        if (value) requestReload()
    }

    fun requestReload() { reloads.trySend(Unit) }

    fun install(example: Example) = perform("Loaded ${example.title}") {
        session.install { readExample(example) }
    }

    fun restoreLastGood() = perform("Restored last working files") {
        session.install { store.readLastGood() ?: throw ConfigException(Diagnostic("No last working configuration is saved")) }
    }

    fun import(uri: Uri) = perform("Configuration imported") {
        session.install {
            ConfigBundle.readZip(context.contentResolver.openInputStream(uri) ?: throw IOException("Cannot open the selected ZIP"))
        }
    }

    fun export(uri: Uri) = perform("Working configuration exported", exporting = true) {
        session.export {
            context.contentResolver.openOutputStream(uri, "wt") ?: throw IOException("Cannot open the destination")
        }
    }

    private fun perform(success: String, exporting: Boolean = false, block: () -> ConfigState<Bitmap?>) {
        if (!operation.compareAndSet(false, true)) return
        mutableBusy.value = true
        mutableMessage.value = null
        scope.launch {
            try {
                val previous = mutableState.value.diagnostic
                val result = block()
                publish(result)
                if (result.diagnostic == null || (exporting && result.diagnostic === previous)) {
                    mutableMessage.value = success
                }
                configureObservers()
            } finally {
                operation.set(false)
                mutableBusy.value = false
            }
        }
    }

    private fun reload() = trace("Hyprlauncher.reload") {
        val next = if (!store.workingExists() && mutableState.value.active == null) {
            session.install { readExample(Example.MIDNIGHT) }
        } else {
            session.reload()
        }
        publish(next)
    }

    private inline fun <T> trace(name: String, block: () -> T): T {
        Trace.beginSection(name)
        try { return block() } finally { Trace.endSection() }
    }

    private fun publish(state: ConfigState<Bitmap?>) { mutableState.value = state }

    private fun configureObservers() {
        observers.forEach(FileObserver::stopWatching)
        observers.clear()
        if (!visible) return
        watch(context.filesDir, root = true)
        if (!Files.isDirectory(store.working, LinkOption.NOFOLLOW_LINKS)) return
        try {
            Files.walk(store.working, 8).use { paths ->
                paths.filter { Files.isDirectory(it, LinkOption.NOFOLLOW_LINKS) }
                    .limit(256)
                    .forEach { watch(it.toFile()) }
            }
        } catch (_: IOException) {
            // The reload reads the tree independently and reports storage errors.
        } catch (_: java.io.UncheckedIOException) {
            // An editor may remove directories while the watches are installed.
        }
    }

    private fun watch(directory: java.io.File, root: Boolean = false) {
        val mask = FileObserver.CLOSE_WRITE or FileObserver.CREATE or FileObserver.DELETE or
            FileObserver.MOVED_FROM or FileObserver.MOVED_TO or FileObserver.DELETE_SELF or FileObserver.MOVE_SELF
        val observer = object : FileObserver(directory, mask) {
            override fun onEvent(event: Int, path: String?) {
                if (!root || path == "config" || path == null) changes.trySend(Unit)
            }
        }
        observers += observer
        observer.startWatching()
    }

    private fun readExample(example: Example): ConfigBundle {
        val files = linkedMapOf<String, ByteArray>()
        val root = "examples/${example.directory}"
        fun read(relative: String) {
            val path = if (relative.isEmpty()) root else "$root/$relative"
            val children = context.assets.list(path).orEmpty()
            if (children.isEmpty()) {
                files[relative] = context.assets.open(path).use { it.readBytes() }
            } else {
                children.forEach { child -> read(if (relative.isEmpty()) child else "$relative/$child") }
            }
        }
        read("")
        return ConfigBundle.fromFiles(files)
    }

    private fun prepareWallpaper(config: LauncherConfig, bundle: ConfigBundle): Bitmap? {
        val wallpaper = config.wallpaper ?: return null
        fun invalid(message: String): Nothing = throw ConfigException(Diagnostic(message, SourceLocation(wallpaper.path)))
        val bytes = bundle.bytes(wallpaper.path) ?: invalid("Wallpaper file is missing")
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        if (options.outMimeType !in setOf("image/png", "image/jpeg", "image/webp") ||
            options.outWidth !in 1..8192 || options.outHeight !in 1..8192 ||
            options.outWidth.toLong() * options.outHeight > 24_000_000L
        ) invalid("Wallpaper must be a supported image up to 8192 px per side and 24 megapixels")
        var sample = 1
        while ((options.outWidth / sample).toLong() * (options.outHeight / sample) > 4_000_000L) sample *= 2
        val decode = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decode) ?: invalid("Wallpaper could not be decoded")
    }
}
