package dev.phoneagent.app.shell

import dev.phoneagent.core.contract.TextFiles
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Text files below one private folder. A name may contain folders: "shortcuts/3f2a.json". */
class FolderFiles(private val root: File) : TextFiles {
    private val lock = Mutex()

    override suspend fun read(name: String): String? = onDisk { place(name).takeIf { it.isFile }?.readText() }

    override suspend fun write(name: String, text: String) = onDisk {
        val target = place(name)
        val half = File(target.path + HALF)
        target.parentFile?.mkdirs()
        FileOutputStream(half).use {
            it.write(text.toByteArray())
            it.fd.sync()
        }
        Files.move(half.toPath(), target.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
        Unit
    }

    override suspend fun delete(name: String) = onDisk {
        place(name).delete()
        Unit
    }

    override suspend fun names(folder: String): List<String> = onDisk {
        place(folder).listFiles().orEmpty().filter { it.isFile && !it.name.endsWith(HALF) }.map { it.name }.sorted()
    }

    private suspend fun <T> onDisk(block: () -> T): T = withContext(Dispatchers.IO) { lock.withLock { block() } }

    /** Names can come from a shared shortcut, so a name must not be able to leave the folder. */
    private fun place(name: String): File {
        require('\\' !in name && name.split('/').none { it.isEmpty() || it == "." || it == ".." }) { "Bad file name" }
        return File(root, name)
    }

    private companion object {
        /** A write that was cut off leaves only this behind. */
        const val HALF = ".half"
    }
}
