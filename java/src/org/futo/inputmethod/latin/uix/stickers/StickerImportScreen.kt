package org.futo.inputmethod.latin.uix.stickers

import org.futo.inputmethod.latin.uix.collections.ui.collectionDisplayFragment
import org.futo.inputmethod.latin.uix.collections.ui.CollectionOutlinedTextField
import org.futo.inputmethod.latin.uix.collections.ui.collectionControlState
import org.futo.inputmethod.latin.uix.collections.ui.CollectionSpacing
import org.futo.inputmethod.latin.uix.collections.ui.CollectionHeading
import org.futo.inputmethod.latin.uix.collections.ui.CollectionOutlinedCard
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import org.futo.inputmethod.latin.R
import org.futo.inputmethod.latin.uix.collections.ui.CollectionAction
import org.futo.inputmethod.latin.uix.collections.ui.CollectionBody
import org.futo.inputmethod.latin.uix.collections.ui.CollectionNotice
import org.futo.inputmethod.latin.uix.collections.ui.CollectionScreen
import org.futo.inputmethod.latin.uix.collections.ui.CollectionStatus
import org.futo.inputmethod.latin.uix.collections.ui.PrivateCollectionInput

@Composable
internal fun StickerImportScreen(
    state: StickerImportScreenState, externalShare: Boolean, onBack: () -> Unit, onChoose: () -> Unit,
    onDestination: (StickerImportScreenState.Review, String?) -> Unit,
    onConfirm: (StickerImportScreenState.Review) -> Unit, onStop: () -> Unit, onDone: () -> Unit
) {
    val title = stringResource(if (externalShare) R.string.futox_import_share_title else R.string.futox_import_title)
    CollectionScreen(title, onBack, Modifier.imePadding()) {
        if (state is StickerImportScreenState.Review) {
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.TopCenter) {
                ReviewImport(state, externalShare, { onDestination(state, it) }, { onConfirm(state) }, onBack)
            }
        } else CollectionBody(Modifier.weight(1f)) {
            when (state) {
                StickerImportScreenState.Choose -> {
                    if (externalShare) CollectionStatus(stringResource(R.string.futox_backup_working), busy = true)
                    else {
                        CollectionNotice(stringResource(R.string.futox_import_choose_notice))
                        CollectionAction(stringResource(R.string.futox_import_choose), primary = true, onClick = onChoose)
                        CollectionAction(stringResource(android.R.string.cancel), onClick = onBack)
                    }
                }
                StickerImportScreenState.Picking, StickerImportScreenState.Loading ->
                    CollectionStatus(stringResource(R.string.futox_backup_working), busy = true)
                is StickerImportScreenState.Running -> {
                    val progress = state.progress
                    CollectionStatus(stringResource(if (state.stopping) R.string.futox_import_stopping else R.string.futox_import_running), busy = true)
                    LinearProgressIndicator(progress = { progress.processed.toFloat() / progress.total }, modifier = Modifier.fillMaxWidth())
                    Text(stringResource(R.string.futox_import_progress, progress.processed, progress.total),
                        Modifier.semantics {
                            liveRegion = LiveRegionMode.Polite
                        }, style = MaterialTheme.typography.titleLarge)
                    ImportCounts(progress, finished = false)
                    CollectionAction(stringResource(R.string.futox_import_stop), enabled = !state.stopping, onClick = onStop)
                }
                is StickerImportScreenState.Result -> {
                    Text(stringResource(R.string.futox_import_result), style = MaterialTheme.typography.titleLarge)
                    ImportCounts(state.progress, finished = true)
                    if (state.progress.unconfirmed > 0) CollectionNotice(stringResource(R.string.futox_import_uncertain_notice))
                    CollectionAction(stringResource(android.R.string.ok), primary = true, onClick = onDone)
                }
                StickerImportScreenState.Error -> {
                    CollectionNotice(stringResource(R.string.settings_unknown_error_title))
                    CollectionAction(stringResource(android.R.string.ok), primary = true, onClick = onDone)
                }
                is StickerImportScreenState.Review -> Unit
            }
        }
    }
}

@Composable
private fun ReviewImport(review: StickerImportScreenState.Review, externalShare: Boolean,
                         onDestination: (String?) -> Unit, onConfirm: () -> Unit, onCancel: () -> Unit) {
    var query by remember { mutableStateOf("") }
    val packs = remember(review.packs, query) { review.packs.filter { it.name.contains(query.trim(), ignoreCase = true) } }
    BoxWithConstraints(Modifier.widthIn(max = 680.dp).fillMaxSize().padding(12.dp)) {
        // Keep the confirmation reachable on landscape, with the IME up, and at large font sizes.
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(CollectionSpacing.medium)) {
            LazyColumn(Modifier.weight(1f).fillMaxWidth().selectableGroup(), verticalArrangement = Arrangement.spacedBy(CollectionSpacing.medium)) {
                item {
                    Text(stringResource(R.string.futox_import_review, review.count), style = MaterialTheme.typography.titleLarge)
                    CollectionNotice(stringResource(if (externalShare) R.string.futox_import_share_notice else R.string.futox_import_review_notice))
                }
                if (review.mustChoose) item { CollectionNotice(stringResource(R.string.futox_import_missing_pack)) }
                item(key = "review-actions") { ReviewActions(review, onConfirm, onCancel) }
                item {
                    CollectionHeading(stringResource(R.string.futox_seq_collections))
                    PrivateCollectionInput {
                        CollectionOutlinedTextField(query, { if (it.length <= 80) query = it }, Modifier.fillMaxWidth(), singleLine = true,
                            label = { Text(stringResource(R.string.settings_search_menu_title)) },
                            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false))
                    }
                }
                item(key = "ungrouped") {
                    DestinationRow(stringResource(R.string.futox_import_no_pack), !review.mustChoose && review.destination == null) { onDestination(null) }
                }
                items(packs, key = { "pack-${it.id}" }) { pack ->
                    DestinationRow(pack.name, !review.mustChoose && review.destination == pack.id) { onDestination(pack.id) }
                }
                if (packs.isEmpty() && query.isNotBlank()) item { Text(stringResource(R.string.action_emoji_search_no_results_found)) }
            }
        }
    }
}

@Composable
private fun ReviewActions(review: StickerImportScreenState.Review, onConfirm: () -> Unit, onCancel: () -> Unit) {
    val destinationName = if (review.mustChoose) stringResource(R.string.futox_import_missing_pack)
        else review.packs.firstOrNull { it.id == review.destination }?.name ?: stringResource(R.string.futox_import_no_pack)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(CollectionSpacing.medium)) {
        Text(stringResource(R.string.futox_import_destination, collectionDisplayFragment(destinationName)), style = MaterialTheme.typography.bodyMedium)
        CollectionAction(stringResource(R.string.futox_import_confirm, review.count), enabled = !review.mustChoose, primary = true, onClick = onConfirm)
        CollectionAction(stringResource(android.R.string.cancel), onClick = onCancel)
    }
}

@Composable
private fun DestinationRow(label: String, selected: Boolean, onClick: () -> Unit) {
    CollectionOutlinedCard(Modifier.fillMaxWidth().collectionControlState().selectable(selected, onClick = onClick, role = Role.RadioButton), selected = selected) {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            RadioButton(selected = selected, onClick = null)
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        }
    }
}

@Composable
private fun ImportCounts(progress: StickerImportProgress, finished: Boolean) {
    CollectionOutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(CollectionSpacing.large), verticalArrangement = Arrangement.spacedBy(CollectionSpacing.medium)) {
            CountRow(stringResource(R.string.language_settings_resource_imported_indicator), progress.imported)
            CountRow(stringResource(R.string.futox_import_existing), progress.duplicates)
            CountRow(stringResource(R.string.futox_import_unconfirmed), progress.unconfirmed)
            CountRow(stringResource(if (finished) R.string.futox_import_not_attempted else R.string.futox_import_remaining), progress.remaining)
        }
    }
}

@Composable
private fun CountRow(label: String, count: Int) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Text(count.toString(), style = MaterialTheme.typography.titleMedium)
    }
}
