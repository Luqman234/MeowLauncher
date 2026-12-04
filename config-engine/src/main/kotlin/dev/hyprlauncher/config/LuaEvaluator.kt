package dev.hyprlauncher.config

import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException

class ConfigEvaluation internal constructor(val config: LauncherConfig, internal val declarations: ByteArray)

class LuaEvaluator {
    private val bootstrap by lazy {
        checkNotNull(javaClass.getResourceAsStream("/native/bootstrap.lua")).use { it.readBytes() }
    }

    fun evaluate(bundle: ConfigBundle): LauncherConfig = evaluateSnapshot(bundle).config

    fun evaluateSnapshot(bundle: ConfigBundle): ConfigEvaluation {
        val result = try {
            NativeLua.run(bootstrap, bundle.luaInputs())
        } catch (_: LinkageError) {
            throw ConfigException(Diagnostic("Lua runtime could not load for this device ABI"))
        }
        return when (result.firstOrNull()?.toInt()) {
            0 -> restoreSnapshot(bundle, result)
            1 -> throw ConfigException(luaDiagnostic(result))
            2 -> throw ConfigException(Diagnostic("Lua memory budget exceeded (8 MiB)"))
            else -> throw ConfigException(Diagnostic("Invalid response from the Lua runtime"))
        }
    }

    internal companion object {
        const val MAX_RESULT_BYTES = 256 * 1024 + 1

        fun restoreSnapshot(bundle: ConfigBundle, bytes: ByteArray): ConfigEvaluation {
            if (bytes.firstOrNull()?.toInt() != 0) throw ConfigException(Diagnostic("Invalid saved Lua declarations"))
            val declarations = readDeclarations(bytes)
            return ConfigEvaluation(ConfigSchema.validate(declarations, bundle), bytes)
        }

        private fun readDeclarations(result: ByteArray): List<Declaration> {
            try {
                require(result.size <= MAX_RESULT_BYTES)
                val stream = DataInputStream(ByteArrayInputStream(result, 1, result.size - 1))
                val reader = WireReader(stream)
                val declarations = List(reader.count(128)) {
                    val name = reader.text()
                    val file = reader.text()
                    val line = stream.readInt().takeIf { it > 0 }
                    val args = reader.value(0) as? List<*> ?: error("Invalid declarations")
                    require(args.size == if (name == "bind") 2 else 1)
                    Declaration(name, SourceLocation(file, line), args.filterNotNull())
                }
                require(stream.read() == -1)
                return declarations
            } catch (_: IOException) {
                throw ConfigException(Diagnostic("Lua output is truncated or contains invalid UTF-8"))
            } catch (_: IllegalArgumentException) {
                throw ConfigException(Diagnostic("Lua output has an invalid structure"))
            } catch (_: IllegalStateException) {
                throw ConfigException(Diagnostic("Lua output has an invalid structure"))
            }
        }
    }

    private fun luaDiagnostic(result: ByteArray): Diagnostic {
        val message = result.decodeToString(1)
        val match = Regex("^([A-Za-z0-9_./-]+\\.lua):(\\d+): (.*)$", RegexOption.DOT_MATCHES_ALL)
            .matchEntire(message)
        return if (match == null) Diagnostic(message.take(1000)) else Diagnostic(
            match.groupValues[3].take(1000),
            SourceLocation(match.groupValues[1], match.groupValues[2].toIntOrNull()),
        )
    }

    private class WireReader(private val stream: DataInputStream) {
        private var nodes = 0

        fun count(limit: Int): Int = stream.readInt().also { require(it in 0..limit) }

        @Throws(CharacterCodingException::class)
        fun text(): String {
            val bytes = ByteArray(count(8192))
            stream.readFully(bytes)
            return Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
        }

        fun value(depth: Int): Any {
            require(++nodes <= 4096 && depth <= 12)
            return when (stream.readUnsignedByte().toChar()) {
                's' -> text()
                'n' -> stream.readDouble().also { require(it.isFinite()) }
                't' -> true
                'f' -> false
                'a' -> List(count(4096)) { value(depth + 1) }
                'o' -> buildMap {
                    repeat(count(4096)) { require(put(text(), value(depth + 1)) == null) }
                }
                else -> error("Unknown value tag")
            }
        }
    }
}
