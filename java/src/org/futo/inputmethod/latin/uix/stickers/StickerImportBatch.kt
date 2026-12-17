package org.futo.inputmethod.latin.uix.stickers

/** Only independently acknowledged imports count as imported or duplicate. */
internal data class StickerImportProgress(
    val total: Int,
    val imported: Int = 0,
    val duplicates: Int = 0,
    val unconfirmed: Int = 0
) {
    init {
        require(total in 1..16 && imported >= 0 && duplicates >= 0 && unconfirmed >= 0)
        require(imported.toLong() + duplicates + unconfirmed <= total)
    }
    val processed: Int get() = imported + duplicates + unconfirmed
    val remaining: Int get() = total - processed
}

/** Each source is attempted at most once. Stop requests take effect between attempts. */
internal fun <T> runStickerImportBatch(
    sources: List<T>,
    shouldContinue: () -> Boolean,
    importOne: (T) -> Boolean,
    onProgress: (StickerImportProgress) -> Unit
): StickerImportProgress {
    require(sources.distinct().size == sources.size)
    var progress = StickerImportProgress(sources.size)
    for (source in sources) {
        if (!shouldContinue()) break
        progress = try {
            if (importOne(source)) progress.copy(duplicates = progress.duplicates + 1)
            else progress.copy(imported = progress.imported + 1)
        } catch (_: Exception) {
            // A publication or pack update may have happened before an exception. Never retry.
            progress.copy(unconfirmed = progress.unconfirmed + 1)
        }
        onProgress(progress)
    }
    return progress
}

internal data class StickerImportDestination(val id: String, val name: String)

/** Deliberately contains no external URIs, file names, thumbnails or provider data. */
internal sealed interface StickerImportScreenState {
    data object Choose : StickerImportScreenState
    data object Picking : StickerImportScreenState
    data object Loading : StickerImportScreenState
    data class Review(val count: Int, val packs: List<StickerImportDestination>, val destination: String?,
                      val mustChoose: Boolean) : StickerImportScreenState {
        fun choose(id: String?): Review {
            require(id == null || packs.any { it.id == id })
            return copy(destination = id, mustChoose = false)
        }

        companion object {
            fun create(count: Int, packs: List<StickerImportDestination>, requested: String?): Review {
                require(count in 1..16 && packs.map { it.id }.distinct().size == packs.size)
                val missing = requested != null && packs.none { it.id == requested }
                return Review(count, packs.toList(), requested.takeUnless { missing }, missing)
            }
        }
    }
    data class Running(val progress: StickerImportProgress, val stopping: Boolean = false) : StickerImportScreenState
    data class Result(val progress: StickerImportProgress) : StickerImportScreenState
    data object Error : StickerImportScreenState
}
