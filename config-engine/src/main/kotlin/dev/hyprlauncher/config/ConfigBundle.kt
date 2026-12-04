package dev.hyprlauncher.config

import java.io.ByteArrayInputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** A bounded snapshot of the portable tree. No evaluator reads live filesystem paths. */
class ConfigBundle private constructor(private val entries: Map<String, ByteArray>) {
    internal val fingerprint: String by lazy {
        val digest = MessageDigest.getInstance("SHA-256")
        for ((path, bytes) in entries) {
            val name = path.toByteArray(Charsets.US_ASCII)
            digest.update(ByteBuffer.allocate(8).putInt(name.size).putInt(bytes.size).array())
            digest.update(name)
            digest.update(bytes)
        }
        digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun contains(path: String): Boolean = entries.containsKey(path)
    fun bytes(path: String): ByteArray? = entries[path]?.copyOf()

    internal fun luaInputs(): Array<ByteArray> = entries.entries
        .filter { (path, _) -> path.endsWith(".lua") }
        .flatMap { (path, bytes) -> listOf(path.toByteArray(Charsets.US_ASCII), bytes) }
        .toTypedArray()

    fun writeZip(output: OutputStream) {
        ZipOutputStream(output).use { zip ->
            for ((name, bytes) in entries) {
                zip.putNextEntry(ZipEntry(name).apply { time = 0 })
                zip.write(bytes)
                zip.closeEntry()
            }
        }
    }

    internal fun writeDirectory(target: Path) {
        for ((name, bytes) in entries) {
            val file = target.resolve(name)
            Files.createDirectories(file.parent)
            Files.write(file, bytes)
        }
    }

    companion object {
        private const val MAX_FILES = 128
        private const val MAX_ENTRIES = 256
        private const val MAX_SOURCE_FILE = 128 * 1024
        private const val MAX_SOURCE = 512 * 1024
        private const val MAX_ASSET = 8 * 1024 * 1024
        private const val MAX_TOTAL = 16 * 1024 * 1024
        private const val MAX_ZIP = MAX_TOTAL + 1024 * 1024
        private val segment = Regex("[A-Za-z0-9_][A-Za-z0-9_.-]{0,63}")

        private fun validPath(path: String): Boolean = path.length in 1..240 &&
            path.split('/').let { parts -> parts.size <= 8 && parts.all(segment::matches) }

        fun isWallpaper(path: String): Boolean = validPath(path) && path.startsWith("assets/wallpapers/") &&
            path.substringAfterLast('.') in setOf("png", "jpg", "jpeg", "webp")

        private fun isFile(path: String): Boolean = validPath(path) && (path.endsWith(".lua") || isWallpaper(path))

        fun fromFiles(files: Map<String, ByteArray>): ConfigBundle = build {
            for ((path, bytes) in files) add(path, ByteArrayInputStream(bytes))
        }

        fun readZip(input: InputStream): ConfigBundle {
            val archive = input.use { readBounded(it, MAX_ZIP, "ZIP input") }
            val directoryCount = zipEntryCount(archive)
            return build {
                ZipInputStream(ByteArrayInputStream(archive)).use { zip ->
                    val seen = mutableSetOf<String>()
                    while (true) {
                        val entry = zip.nextEntry ?: break
                        val name = if (entry.isDirectory) entry.name.dropLast(1) else entry.name
                        if (!validPath(name) || !seen.add(name) || seen.size > MAX_ENTRIES)
                            invalid("ZIP contains an unsafe, duplicate, or excessive number of entries")
                        if (entry.isDirectory) {
                            if (zip.read() != -1) invalid("ZIP directory entry unexpectedly contains data")
                        } else {
                            add(name, zip)
                        }
                        zip.closeEntry()
                    }
                    if (seen.size != directoryCount) invalid("ZIP directory does not match its entries")
                }
            }
        }

        private fun zipEntryCount(bytes: ByteArray): Int {
            fun u16(at: Int): Int = (bytes[at].toInt() and 255) or ((bytes[at + 1].toInt() and 255) shl 8)
            fun u32(at: Int): Long = u16(at).toLong() or (u16(at + 2).toLong() shl 16)
            for (end in bytes.size - 22 downTo maxOf(0, bytes.size - 65_557)) {
                if (u32(end) != 0x06054b50L || end + 22 + u16(end + 20) != bytes.size) continue
                val count = u16(end + 10)
                if (u32(end + 4) != 0L || u16(end + 8) != count || count > MAX_ENTRIES ||
                    u32(end + 12) + u32(end + 16) != end.toLong()
                ) invalid("Expected a single-volume, non-ZIP64 configuration ZIP")
                return count
            }
            invalid("ZIP central directory is missing or truncated")
        }

        fun readDirectory(root: Path): ConfigBundle = build {
            if (!Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)) invalid("Private configuration directory is missing")
            Files.walk(root, 9).use { paths ->
                val scan = paths.iterator()
                var scanned = 0
                while (scan.hasNext()) {
                    val path = scan.next()
                    if (++scanned > MAX_ENTRIES + 1) invalid("Private configuration directory has too many entries")
                    if (Files.isSymbolicLink(path)) invalid("Symbolic links are forbidden in the configuration directory")
                    if (path == root) continue
                    val relative = root.relativize(path).toString()
                    if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
                        if (!validPath(relative)) invalid("Unsupported configuration directory name")
                    } else if (isFile(relative)) {
                        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) invalid("Configuration entries must be regular files")
                        Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS).use { add(relative, it) }
                    }
                }
            }
        }

        private fun build(block: Builder.() -> Unit): ConfigBundle = Builder().apply(block).finish()

        private fun invalid(message: String): Nothing = throw ConfigException(Diagnostic(message))

        private fun readBounded(input: InputStream, limit: Int, label: String): ByteArray {
            val output = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            var remaining = limit
            while (true) {
                val count = input.read(buffer, 0, minOf(buffer.size, remaining + 1))
                if (count < 0) return output.toByteArray()
                if (count > remaining) invalid("$label exceeds its size limit")
                output.write(buffer, 0, count)
                remaining -= count
            }
        }

        private class Builder {
            private val files = sortedMapOf<String, ByteArray>()
            private var total = 0
            private var source = 0

            fun add(path: String, input: InputStream) {
                if (!isFile(path)) invalid("Unsupported configuration file '${path.take(100)}'")
                if (files.size >= MAX_FILES || path in files) invalid("Too many files or duplicate file '$path'")
                val lua = path.endsWith(".lua")
                val available = minOf(MAX_TOTAL - total, if (lua) minOf(MAX_SOURCE_FILE, MAX_SOURCE - source) else MAX_ASSET)
                val bytes = readBounded(input, available, path)
                total += bytes.size
                if (lua) source += bytes.size
                files[path] = bytes
            }

            fun finish(): ConfigBundle {
                if ("init.lua" !in files) invalid("Expected init.lua at the root of the configuration")
                for (name in files.keys) {
                    var parent = name.substringBeforeLast('/', "")
                    while (parent.isNotEmpty()) {
                        if (parent in files) invalid("'$parent' is used as both a file and a directory")
                        parent = parent.substringBeforeLast('/', "")
                    }
                }
                return ConfigBundle(files)
            }
        }
    }
}
