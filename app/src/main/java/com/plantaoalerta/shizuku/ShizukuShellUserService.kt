package com.plantaoalerta.shizuku

import androidx.annotation.Keep
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

/**
 * UserService executado em processo separado com privilégios de `shell` pelo Shizuku via AIDL.
 * Evita o uso de APIs privadas como Shizuku.newProcess(), respeita timeout estrito
 * e nunca grava comandos recebidos no Logcat (protegendo PINs e dados sensíveis).
 */
@Keep
class ShizukuShellUserService : IShellUserService.Stub() {

    override fun destroy() {
        exitProcess(0)
    }

    override fun exec(command: String?, timeoutMillis: Long): String {
        if (command.isNullOrBlank()) return ""
        val safeTimeout = timeoutMillis.coerceIn(500L, 15_000L)
        var process: Process? = null
        return try {
            process = ProcessBuilder("sh", "-c", command)
                .redirectErrorStream(true)
                .start()

            val outputBuilder = StringBuilder()
            val readerThread = Thread {
                try {
                    BufferedReader(InputStreamReader(process.inputStream)).use { reader ->
                        var line = reader.readLine()
                        var charsRead = 0
                        while (line != null && charsRead < MAX_OUTPUT_CHARS) {
                            outputBuilder.append(line).append('\n')
                            charsRead += line.length + 1
                            line = reader.readLine()
                        }
                    }
                } catch (_: Exception) {
                    // Stream encerrada em timeout
                }
            }
            readerThread.start()

            val finished = process.waitFor(safeTimeout, TimeUnit.MILLISECONDS)
            if (!finished) {
                process.destroyForcibly()
                readerThread.join(250L)
                return "TIMEOUT"
            }
            readerThread.join(500L)
            outputBuilder.toString().trim()
        } catch (e: Exception) {
            "ERROR: ${e.javaClass.simpleName}"
        } finally {
            runCatching { process?.destroyForcibly() }
        }
    }

    override fun execExitCode(command: String?, timeoutMillis: Long): Int {
        if (command.isNullOrBlank()) return -1
        val safeTimeout = timeoutMillis.coerceIn(500L, 15_000L)
        var process: Process? = null
        return try {
            process = ProcessBuilder("sh", "-c", command)
                .redirectErrorStream(true)
                .start()

            val finished = process.waitFor(safeTimeout, TimeUnit.MILLISECONDS)
            if (!finished) {
                process.destroyForcibly()
                -2
            } else {
                process.exitValue()
            }
        } catch (_: Exception) {
            -1
        } finally {
            runCatching { process?.destroyForcibly() }
        }
    }

    companion object {
        private const val MAX_OUTPUT_CHARS = 32_768
    }
}
