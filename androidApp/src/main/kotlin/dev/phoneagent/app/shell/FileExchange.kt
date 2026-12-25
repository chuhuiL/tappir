package dev.phoneagent.app.shell

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import dev.phoneagent.app.R
import dev.phoneagent.core.contract.ImportCheck
import dev.phoneagent.core.contract.Lang
import dev.phoneagent.core.contract.Shortcut
import dev.phoneagent.core.contract.ShortcutFiles
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Shortcut files in and out, always through Android's own file picker or share sheet, so no storage permission. */
class FileExchange(
    private val app: Context,
    private val scope: CoroutineScope,
    private val files: ShortcutFiles,
    private val lang: () -> Lang,
) {
    /** Set by the activity in front. */
    var openPicker: (() -> Unit)? = null

    private var picking: CompletableDeferred<Uri?>? = null

    /** The activity may be created again while the picker is open; the answer still arrives here. */
    fun picked(uri: Uri?) { picking?.complete(uri) }

    /** Null when the owner changed their mind. */
    suspend fun pickImport(): ImportCheck? {
        val open = openPicker ?: return null
        picking?.complete(null)
        val answer = CompletableDeferred<Uri?>()
        picking = answer
        open()
        val uri = answer.await() ?: return null
        val text = withContext(Dispatchers.IO) {
            try {
                app.contentResolver.openInputStream(uri)?.use(::readSmallText)
            } catch (_: IOException) {
                null
            } catch (_: RuntimeException) {
                null // The app that holds the file can answer with any of these, not only with a SecurityException.
            }
        }
        return if (text == null) ImportCheck.Bad(app.speaking(lang()).getString(R.string.shell_bad_file)) else files.check(text, lang())
    }

    /** Android's share sheet with the file attached. Its first entry saves the file on the phone. */
    fun share(shortcut: Shortcut) {
        scope.launch {
            val file = withContext(Dispatchers.IO) {
                val folder = File(app.cacheDir, "shared")
                folder.deleteRecursively()
                folder.mkdirs()
                File(folder, fileName(shortcut.name)).apply { writeText(files.export(shortcut)) }
            }
            val uri = FileProvider.getUriForFile(app, "${app.packageName}.files", file)
            val send = Intent(Intent.ACTION_SEND).setType(TYPE).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            send.clipData = ClipData.newRawUri(file.name, uri)
            val save = Intent(app, SaveFileActivity::class.java).setData(uri)
            app.startActivity(
                Intent.createChooser(send, null).putExtra(Intent.EXTRA_INITIAL_INTENTS, arrayOf(save)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }

    companion object {
        const val TYPE = "application/json"
    }
}

/** A name every file system takes, with the owner's own letters kept. */
fun fileName(name: String): String {
    val plain = name.filter { it.isLetterOrDigit() || it in " -_" }.trim().take(40).ifEmpty { "shortcut" }
    return "$plain.json"
}

/** Null when it is larger than any real shortcut or not text at all. */
fun readSmallText(input: InputStream): String? {
    val bytes = ByteArray(MOST_BYTES + 1)
    var size = 0
    while (size < bytes.size) {
        val more = input.read(bytes, size, bytes.size - size)
        if (more < 0) break
        size += more
    }
    if (size > MOST_BYTES) return null
    return try {
        Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes, 0, size)).toString().removePrefix("\uFEFF")
    } catch (_: CharacterCodingException) {
        null
    }
}

private const val MOST_BYTES = 256 * 1024
