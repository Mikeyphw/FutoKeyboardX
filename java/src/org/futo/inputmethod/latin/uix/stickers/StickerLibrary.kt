package org.futo.inputmethod.latin.uix.stickers

import android.content.Context
import org.futo.inputmethod.latin.uix.collections.CollectionStore
import org.futo.inputmethod.latin.uix.collections.LocalCollections
import java.io.InputStream

/** Lock order is repository -> collection store. Shared pack metadata is never a second media store. */
object StickerLibrary {
    internal fun <T> locked(context: Context, operation: (StickerRepository, CollectionStore) -> T): T {
        val repo = LocalStickers.get(context)
        return synchronized(repo) {
            check(LocalCollections.unlocked(context))
            val store = LocalCollections.get(context)
            operation(repo, store)
        }
    }

    fun catalog(context: Context, authorized: () -> Boolean = { true }): StickerCatalog = locked(context) { repo, store ->
        check(authorized())
        val records = repo.list()
        check(authorized())
        val library = store.library()
        check(authorized())
        StickerCatalog(records, library)
    }

    fun importSticker(context: Context, input: InputStream, mime: String?, authorized: () -> Boolean, collection: String? = null): StickerImport =
        locked(context) { repo, store ->
            check(authorized())
            // Clean up a previous interrupted deletion before an identical original can be imported again.
            store.withAuthorization(authorized) { scoped ->
                scoped.pruneMissingStickers(repo.list().map { it.id }.toSet())
                if (collection != null) require(scoped.snapshot().any { it.id == collection })
            }
            val imported = repo.importSticker(input, mime, authorized)
            // Original publication and membership are separate atomic records. A failed pack
            // update leaves the original private and import unconfirmed; never replay a send/import.
            if (collection != null) {
                check(authorized() && LocalCollections.unlocked(context))
                store.withAuthorization(authorized) { scoped ->
                    scoped.add(collection, org.futo.inputmethod.latin.uix.collections.CollectionEntry(
                        org.futo.inputmethod.latin.uix.collections.CollectionKind.STICKER, imported.record.id))
                }
            }
            imported
        }

    fun delete(context: Context, record: StickerRecord, authorized: () -> Boolean) = locked(context) { repo, store ->
        repo.delete(record, authorized)
        // The original is already inaccessible if cleanup fails; future import reconciles first.
        check(authorized())
        store.withAuthorization(authorized) { it.forgetSticker(record.id) }
    }

    fun <T> edit(context: Context, record: StickerRecord, authorized: () -> Boolean,
                 action: (CollectionStore) -> T): T = locked(context) { repo, store ->
        check(authorized())
        repo.read(record, authorized) {
            check(authorized())
            store.withAuthorization(authorized, action)
        }
    }
}
