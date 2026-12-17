package org.futo.inputmethod.latin.uix.stickers

import java.io.File
import java.util.UUID

/** Private, bounded staging ownership. Only our inactive, well-formed sessions are cleaned.
 * Never follow links or delete unexpected members; a failed cleanup is reported, not ignored. */
internal class BackupStaging private constructor(val directory: File) : AutoCloseable {
    override fun close() = synchronized(active) {
        if (directory in active) {
            try { remove(directory) } finally { active.remove(directory) }
        }
    }

    companion object {
        private val active = mutableSetOf<File>()
        private val sessionName = Regex("session-[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
        private val memberName = Regex("media-(0|[1-9][0-9]{0,2})|archive\\.fxb")

        private fun owned(file: File) = file.absoluteFile == file.canonicalFile
        private fun remove(directory: File) {
            if (!directory.exists()) return
            check(sessionName.matches(directory.name) && owned(directory) && directory.isDirectory)
            val members = checkNotNull(directory.listFiles())
            check(members.size <= StickerLimits.MAX_ITEMS + 1)
            check(members.all { owned(it) && it.isFile && memberName.matches(it.name) })
            members.forEach { check(it.delete()) }
            check(directory.delete())
        }

        fun open(cache: File): BackupStaging = openIn(cache, "futox-collection-transfer-v1")
        fun openStickerSource(cache: File): BackupStaging = openIn(cache, "futox-sticker-source-v1")

        private fun openIn(cache: File, name: String): BackupStaging = synchronized(active) {
            val root = File(cache.canonicalFile, name)
            check(owned(root) && (root.isDirectory || root.mkdir()))
            // A prior process cannot have a live session. Do not touch other live activities.
            checkNotNull(root.listFiles()).filter { sessionName.matches(it.name) && it !in active }.forEach(::remove)
            // One operation at a time limits private staging space, even during a slow provider read.
            check(active.none { it.parentFile == root }) { "Another transfer session is active" }
            val directory = File(root, "session-${UUID.randomUUID()}")
            check(owned(directory) && directory.mkdir())
            active.add(directory)
            BackupStaging(directory)
        }
    }
}
