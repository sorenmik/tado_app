package dk.somi.radiators.data

import kotlinx.serialization.encodeToString
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Null when the file is missing or can't be read. */
inline fun <reified T> File.readJson(): T? =
    if (exists()) runCatching { AppJson.decodeFromString<T>(readText()) }.getOrNull() else null

/** Writes to a temporary file first, so a crash never leaves a half-written file behind. */
inline fun <reified T> File.writeJson(value: T) = writeAtomically(AppJson.encodeToString(value))

fun File.writeAtomically(text: String) {
    val temp = File(parentFile, "$name.tmp")
    FileOutputStream(temp).use {
        it.write(text.toByteArray())
        it.fd.sync()
    }
    Files.move(temp.toPath(), toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
}
