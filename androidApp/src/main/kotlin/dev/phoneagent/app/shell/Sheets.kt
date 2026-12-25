package dev.phoneagent.app.shell

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.FrameLayout
import dev.phoneagent.app.R
import dev.phoneagent.app.shell
import dev.phoneagent.core.contract.BrainFailure
import dev.phoneagent.core.contract.Picture
import dev.phoneagent.core.contract.Suggestion
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A card at the bottom edge, for the moments when there is no overlay to show it in. A press beside it closes it. */
abstract class Sheet : Activity() {
    protected val scope = MainScope()
    protected val cards by lazy { Cards(Look(speaking(shell.lang.value))) }
    private lateinit var frame: FingerOnly
    private val edge get() = (12 * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Nobody may lay a window over this one and steer the owner's finger.
        if (Build.VERSION.SDK_INT >= 31) window.setHideOverlayWindows(true)
        @Suppress("DEPRECATION") // Android 11 to 14 need both lines; later versions do this by themselves.
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or WindowManager.LayoutParams.SOFT_INPUT_STATE_UNSPECIFIED)
        frame = FingerOnly(this).apply {
            clipToPadding = false
            setOnClickListener { finish() }
            setOnApplyWindowInsetsListener { view, insets ->
                val room = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime() or WindowInsets.Type.displayCutout())
                view.setPadding(room.left + edge, room.top + edge, room.right + edge, room.bottom + edge)
                WindowInsets.CONSUMED
            }
        }
        @Suppress("DEPRECATION")
        window.setDecorFitsSystemWindows(false)
        setContentView(frame)
    }

    protected fun show(content: View) {
        val widest = (560 * resources.displayMetrics.density).toInt()
        val room = resources.displayMetrics.widthPixels - 2 * edge
        frame.removeAllViews()
        content.isClickable = true // Keeps presses on the card from closing it.
        frame.addView(
            content,
            FrameLayout.LayoutParams(minOf(room, widest), FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL),
        )
    }

    override fun onResume() {
        super.onResume()
        shell.overlays.ownScreen.value = true
    }

    override fun onPause() {
        shell.overlays.ownScreen.value = false
        super.onPause()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}

/**
 * Asks for a sentence, or runs one shortcut after asking for its blanks. Icons, the tile and notifications lead here.
 * Not exported: other apps can't start it, and so can't start a task.
 */
class AskActivity : Sheet() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val id = intent.getStringExtra(SHORTCUT)
        val starter = shell.starter
        if (id == null) {
            val content = cards.ask(
                newest = starter.newest(),
                go = { finish(); starter.say(it) },
                run = { finish(); starter.run(it.id) },
                lookHere = null, // The page is behind this sheet; a look would only see the sheet.
                openApp = { finish(); starter.openApp() },
                close = ::finish,
            )
            show(content)
            content.typeNow()
            return
        }
        scope.launch {
            val shortcut = starter.find(id)
            if (shortcut == null) {
                starter.tell(R.string.shell_gone)
                finish()
            } else if (shortcut.blanks.none { it.ask }) {
                finish()
                starter.run(id, emptyMap())
            } else {
                val content = cards.blanks(shortcut) { values -> finish(); starter.run(id, values) }
                show(content)
                content.typeNow()
            }
        }
    }

    companion object {
        private const val SHORTCUT = "shortcut"

        fun forShortcut(context: Context, id: String) = Intent(context, AskActivity::class.java).putExtra(SHORTCUT, id)
    }
}

/**
 * The entry in the share sheet, open to every app. So what arrives is shown and nothing more: the field for the owner's
 * sentence stays empty, and only a press by the owner starts anything.
 */
class ShareActivity : Sheet() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val help = shell.lookAndDo
        val text = listOfNotNull(intent.getStringExtra(Intent.EXTRA_SUBJECT), intent.getCharSequenceExtra(Intent.EXTRA_TEXT))
            .joinToString("\n").trim().take(MOST_LETTERS)
        @Suppress("DEPRECATION") // The typed form is broken on Android 13.
        val picture = (intent.getParcelableExtra<android.os.Parcelable>(Intent.EXTRA_STREAM) as? Uri)?.takeIf { intent.type?.startsWith("image/") == true }
        when {
            text.isNotEmpty() -> show(
                cards.shared(text, go = { said ->
                    finish()
                    shell.starter.say(withMaterial(said, text))
                }, lookHere = { find { help.inText(text) } }),
            )
            // The agent can't take a picture along into a task, so only the direct pages are offered.
            picture != null -> show(cards.shared(null, go = null) { find { help.inPicture(read(picture)) } })
            else -> finish()
        }
    }

    private fun withMaterial(said: String, text: String) = "$said\n\n${shell.words(R.string.shell_material)}\n「$text」"

    private fun find(look: suspend () -> Found) {
        show(cards.wait(R.string.shell_reading))
        scope.launch {
            try {
                val found = look()
                show(cards.suggestions(found.pages, { page -> open(found, page) }, ::finish))
            } catch (e: BrainFailure) {
                show(cards.failed(e.message.orEmpty(), ::finish))
            } catch (_: IOException) {
                show(cards.failed(shell.words(R.string.shell_bad_picture), ::finish))
            }
        }
    }

    private fun open(found: Found, page: Suggestion) {
        scope.launch {
            val why = shell.lookAndDo.open(found, page)
            if (why == null) finish() else show(cards.failed(why, ::finish))
        }
    }

    private suspend fun read(uri: Uri): Picture = withContext(Dispatchers.IO) {
        val bitmap = try {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(contentResolver, uri)) { decoder, info, _ ->
                val longest = maxOf(info.size.width, info.size.height)
                decoder.setTargetSampleSize(maxOf(1, longest / LONGEST_SIDE))
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        } catch (e: SecurityException) {
            throw IOException(e)
        }
        val jpeg = ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, 85, it) }.toByteArray()
        Picture(jpeg, bitmap.width, bitmap.height)
    }

    private companion object {
        const val MOST_LETTERS = 4_000
        const val LONGEST_SIDE = 1_400
    }
}

/** "Save on the phone" in the share sheet of a shortcut file. */
class SaveFileActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) return
        val name = intent.data?.lastPathSegment?.substringAfterLast('/') ?: return finish()
        val pick = Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(FileExchange.TYPE).putExtra(Intent.EXTRA_TITLE, name)
        @Suppress("DEPRECATION")
        if (runCatching { startActivityForResult(pick, 1) }.isFailure) finish()
    }

    @Deprecated("Enough for one answer")
    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        val from = intent.data
        val to = data?.data
        if (result == RESULT_OK && from != null && to != null) {
            val saved = runCatching {
                contentResolver.openInputStream(from)!!.use { input -> contentResolver.openOutputStream(to, "wt")!!.use { input.copyTo(it) } }
            }.isSuccess
            shell.starter.tell(if (saved) R.string.shell_file_saved else R.string.shell_file_not_saved)
        }
        finish()
    }
}
