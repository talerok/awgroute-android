package io.awgroute

import android.content.ContentResolver
import android.content.Context
import androidx.core.net.toUri
import android.provider.OpenableColumns
import java.io.File

/** A null URI is reserved for explicit TV transfers using fixed file names. */
internal class Documents(private val context: Context) {
    private val resolver get() = context.contentResolver

    private fun contentUri(value: String) = value.toUri().also {
        require(it.scheme == ContentResolver.SCHEME_CONTENT)
    }

    @Suppress("DEPRECATION")
    fun folder(): File = checkNotNull(context.externalMediaDirs.firstOrNull())

    private fun file(name: String): File {
        val dir = folder()
        return dir.resolve(name).also { require(it.canonicalFile.parentFile == dir.canonicalFile) }
    }

    fun name(value: String): String =
        resolver.query(contentUri(value), arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null }
            ?.substringBeforeLast('.')?.filterNot(Char::isISOControl)?.trim()?.take(64)
            ?.takeIf(String::isNotBlank) ?: "Профиль"

    fun read(uri: String?, name: String): String {
        val limit = 256 * 1024
        val bytes = ByteArray(limit + 1)
        var size = 0
        try {
            val stream = if (uri == null) file(name).inputStream()
                else checkNotNull(resolver.openInputStream(contentUri(uri)))
            stream.use {
                while (size <= limit) {
                    val count = it.read(bytes, size, bytes.size - size)
                    if (count < 0) break
                    require(count > 0)
                    size += count
                }
            }
            require(size <= limit)
            return bytes.decodeToString(endIndex = size, throwOnInvalidSequence = true)
        } finally {
            bytes.fill(0)
        }
    }

    fun write(uri: String?, json: String) {
        val stream = if (uri == null) file("rules-export.json").outputStream()
            else checkNotNull(resolver.openOutputStream(contentUri(uri), "wt"))
        stream.bufferedWriter().use { it.write(json) }
    }
}
