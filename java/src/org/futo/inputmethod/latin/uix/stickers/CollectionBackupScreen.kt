package org.futo.inputmethod.latin.uix.stickers

import org.futo.inputmethod.latin.uix.collections.ui.collectionDisplayFragment
import org.futo.inputmethod.latin.uix.collections.ui.CollectionSpacing
import org.futo.inputmethod.latin.uix.collections.ui.CollectionHeading
import org.futo.inputmethod.latin.uix.collections.ui.CollectionOutlinedCard
import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import org.futo.inputmethod.latin.R
import org.futo.inputmethod.latin.uix.collections.ui.CollectionAction
import org.futo.inputmethod.latin.uix.collections.ui.CollectionBody
import org.futo.inputmethod.latin.uix.collections.ui.CollectionNotice
import org.futo.inputmethod.latin.uix.collections.ui.CollectionScreen
import org.futo.inputmethod.latin.uix.collections.ui.CollectionStatus

@Composable
internal fun CollectionBackupScreen(
    overview: BackupSummary?, review: BackupReview?, phase: BackupPhase?, transfer: BackupTransfer?,
    picking: Boolean, result: Int?, enabled: Boolean, onBack: () -> Unit, onRefresh: () -> Unit,
    onExport: () -> Unit, onRestore: () -> Unit, onCleanup: () -> Unit,
    onReview: (BackupReview, Boolean) -> Unit, onManage: () -> Unit
) {
    CollectionScreen(stringResource(R.string.futox_backup_title), onBack) {
        CollectionBody(Modifier.weight(1f)) {
            if (phase != null || picking) {
                val label = when (phase) {
                    BackupPhase.OVERVIEW -> R.string.futox_backup_overview_loading
                    BackupPhase.STAGING_EXPORT -> R.string.futox_backup_preparing
                    BackupPhase.WRITING_EXPORT -> R.string.futox_backup_writing
                    BackupPhase.VERIFYING -> R.string.futox_backup_verifying
                    BackupPhase.RESTORING -> R.string.futox_backup_restoring
                    BackupPhase.CLEANING -> R.string.futox_backup_cleaning
                    BackupPhase.DISCARDING -> R.string.futox_backup_discarding
                    null -> R.string.futox_backup_working
                }
                CollectionStatus(stringResource(label), busy = transfer == null)
                if (phase == BackupPhase.WRITING_EXPORT && transfer != null) {
                    LinearProgressIndicator(progress = { transfer.fraction }, modifier = Modifier.fillMaxWidth())
                    Text(stringResource(R.string.futox_backup_transfer, sizeLabel(transfer.written), sizeLabel(transfer.total)),
                        Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                }
                CollectionNotice(stringResource(R.string.futox_backup_busy_notice))
            } else if (review != null) {
                BackupHeading(stringResource(R.string.futox_backup_review_title))
                CollectionNotice(stringResource(R.string.futox_backup_restore_confirm))
                CollectionOutlinedCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(CollectionSpacing.large), verticalArrangement = Arrangement.spacedBy(CollectionSpacing.medium)) {
                        BackupHeading(stringResource(R.string.futox_backup_archive_contents))
                        Text(stringResource(R.string.futox_backup_counts, review.incoming.packs, review.incoming.sequences,
                            review.incoming.stickers, review.incoming.bytes))
                        Text(stringResource(R.string.futox_backup_review_new, review.newPacks, review.newSequences, review.newStickers))
                        Text(stringResource(R.string.futox_backup_review_existing, review.existingStickers))
                        Text(stringResource(R.string.futox_backup_review_bytes, sizeLabel(review.newBytes)))
                    }
                }
                CollectionNotice(stringResource(R.string.futox_backup_review_notice))
                CollectionAction(stringResource(R.string.futox_backup_restore_action), primary = true) { onReview(review, true) }
                CollectionAction(stringResource(android.R.string.cancel)) { onReview(review, false) }
            } else {
                result?.let { CollectionStatus(stringResource(it), busy = false) }
                BackupHeading(stringResource(R.string.futox_backup_storage_title))
                overview?.let { StorageOverview(it) }
                    ?: CollectionNotice(stringResource(R.string.futox_backup_overview_unavailable))
                CollectionAction(stringResource(R.string.futox_backup_refresh), enabled = enabled, onClick = onRefresh)
                CollectionAction(stringResource(R.string.futox_sticker_title), enabled = enabled, onClick = onManage)
                BackupHeading(stringResource(R.string.futox_backup_transfer_title))
                CollectionNotice(stringResource(R.string.futox_backup_warning))
                CollectionAction(stringResource(R.string.futox_seq_export), enabled = enabled, primary = true, onClick = onExport)
                CollectionAction(stringResource(R.string.futox_backup_restore_action), enabled = enabled, onClick = onRestore)
                BackupHeading(stringResource(R.string.futox_backup_maintenance_title))
                Text(stringResource(R.string.futox_backup_cleanup_confirm), style = MaterialTheme.typography.bodyMedium)
                CollectionAction(stringResource(R.string.futox_backup_cleanup), enabled = enabled, onClick = onCleanup)
            }
        }
    }
}

@Composable
private fun BackupHeading(label: String) {
    CollectionHeading(label)
}

@Composable
private fun sizeLabel(bytes: Long): String = collectionDisplayFragment(Formatter.formatShortFileSize(LocalContext.current, bytes))

@Composable
private fun SummaryCounts(summary: BackupSummary) {
    Text(stringResource(R.string.futox_backup_summary_counts, summary.packs, summary.sequences, summary.stickers))
    Text(stringResource(R.string.futox_backup_summary_bytes, sizeLabel(summary.bytes)))
}

@Composable
private fun StorageOverview(summary: BackupSummary) {
    CollectionOutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(CollectionSpacing.large), verticalArrangement = Arrangement.spacedBy(CollectionSpacing.medium)) {
            SummaryCounts(summary)
            Text(stringResource(R.string.futox_backup_byte_limit, sizeLabel(summary.bytes), sizeLabel(StickerLimits.MAX_LIBRARY_BYTES)))
            LinearProgressIndicator(progress = { summary.byteFraction }, modifier = Modifier.fillMaxWidth())
            Text(stringResource(R.string.futox_backup_item_limit, summary.stickers, StickerLimits.MAX_ITEMS))
            LinearProgressIndicator(progress = { summary.itemFraction }, modifier = Modifier.fillMaxWidth())
            Text(stringResource(R.string.futox_backup_storage_scope), style = MaterialTheme.typography.bodySmall)
            Text(stringResource(R.string.futox_backup_missing_counts, summary.danglingEntries, summary.danglingDetails, summary.danglingRecents))
        }
    }
}
