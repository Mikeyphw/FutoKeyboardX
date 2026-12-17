package org.futo.inputmethod.latin.uix.collections

import android.content.Context
import android.util.AtomicFile
import android.app.KeyguardManager
import android.os.UserManager
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException

/** Credential-protected, app-private, excluded from automatic backup. No access before unlock. */
object LocalCollections {
    private var instance: CollectionStore? = null

    fun unlocked(context: Context): Boolean {
        val user = context.getSystemService(UserManager::class.java) ?: return false
        val keyguard = context.getSystemService(KeyguardManager::class.java) ?: return false
        return user.isUserUnlocked && !keyguard.isDeviceLocked && !keyguard.isKeyguardLocked
    }

    @Synchronized fun get(context: Context): CollectionStore {
        val app = context.applicationContext
        check(!app.isDeviceProtectedStorage) { "Credential-protected context required" }
        check(unlocked(app)) { "Collections unavailable while locked" }
        return instance ?: CollectionStore(object : CollectionStorage {
            private val file = AtomicFile(File(app.noBackupFilesDir, "futox-collections-v1"))
            private fun checkUnlocked() {
                check(unlocked(app)) { "Collections unavailable while locked" }
            }

            override fun read(): ByteArray? {
                checkUnlocked()
                return try {
                    file.openRead().use { stream ->
                        val length = stream.channel.size()
                        if (length !in 1..(8L * 1024 * 1024)) throw IOException("Invalid collection record size")
                        val bytes = ByteArray(length.toInt())
                        java.io.DataInputStream(stream).readFully(bytes)
                        if (stream.read() != -1) throw IOException("Collection record changed during read")
                        bytes
                    }
                } catch (missing: FileNotFoundException) {
                    if (file.baseFile.exists() || File(file.baseFile.path + ".bak").exists()) throw missing
                    null
                }
            }

            override fun replace(bytes: ByteArray) = replaceAuthorized(bytes) { true }

            override fun replaceAuthorized(bytes: ByteArray, permitted: () -> Boolean) {
                checkUnlocked(); check(permitted())
                val stream = file.startWrite()
                try {
                    stream.write(bytes)
                    stream.fd.sync()
                    checkUnlocked(); check(permitted())
                } catch (failure: Exception) {
                    file.failWrite(stream)
                    throw failure
                }
                file.finishWrite(stream)
                // AtomicFile can log rather than throw on some platform rename failures.
                // Never acknowledge a write unless the committed bytes can be read back.
                if (read()?.contentEquals(bytes) != true) throw IOException("Collection write not committed")
            }
        }).also { instance = it }
    }
}
