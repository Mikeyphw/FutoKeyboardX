package org.futo.inputmethod.latin.uix.collections.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import org.futo.inputmethod.latin.R
import org.futo.inputmethod.latin.uix.collections.KeyboardCollection
import org.futo.inputmethod.latin.uix.collections.SequenceDraft
import org.futo.inputmethod.latin.uix.collections.SequenceManagerActivity
import org.futo.inputmethod.latin.uix.collections.SequenceRecord
import org.futo.inputmethod.latin.uix.collections.validCollectionEditorName
import org.futo.inputmethod.latin.uix.collections.validSequenceEditorLabel
import org.futo.inputmethod.latin.uix.collections.validSequenceEditorText

/** Identity-bound, ephemeral requests; no draft or callback is written into a Bundle. */
internal sealed interface SequencePrompt {
    class Choice(val title: String, val options: List<Pair<String, () -> Unit>>) : SequencePrompt
    class Confirmation(val title: String, val message: String, val accept: () -> Unit) : SequencePrompt
    class Name(val initial: String, val accept: (String) -> Unit) : SequencePrompt
    class Editor(val record: SequenceRecord?, val groups: List<KeyboardCollection>, val collection: String?,
                 val accept: (SequenceDraft, String?) -> Unit) : SequencePrompt
    class ImportPreview(val drafts: List<SequenceDraft>, val accept: () -> Unit) : SequencePrompt
}

@Composable
internal fun PrivateDialog(
    title: String, cancel: () -> Unit, confirmLabel: String? = null,
    confirmEnabled: Boolean = true, confirm: () -> Unit = {}, content: @Composable () -> Unit
) {
    AlertDialog(
        onDismissRequest = cancel,
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        title = { Text(title, maxLines = 3, overflow = TextOverflow.Ellipsis) },
        text = { PrivateDialogBody(content) },
        confirmButton = {
            if (confirmLabel != null) Button(onClick = confirm, enabled = confirmEnabled,
                modifier = Modifier.heightIn(min = 48.dp)) { Text(confirmLabel) }
            else TextButton(onClick = cancel, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(android.R.string.cancel)) }
        },
        dismissButton = {
            if (confirmLabel != null) TextButton(onClick = cancel, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(android.R.string.cancel)) }
        }
    )
}

@Composable
internal fun SequencePromptContent(prompt: SequencePrompt, cancel: () -> Unit, submit: (() -> Unit, Boolean) -> Unit) {
    when (prompt) {
        is SequencePrompt.Choice -> PrivateDialog(prompt.title, cancel) {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 320.dp)) {
                items(prompt.options) { (label, action) ->
                    TextButton(onClick = { submit(action, false) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                        Text(label, Modifier.fillMaxWidth(), maxLines = 3, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        is SequencePrompt.Confirmation -> CollectionConfirmation(prompt.title, prompt.message,
            stringResource(android.R.string.ok), { submit(prompt.accept, false) }, cancel)
        is SequencePrompt.Name -> {
            var name by remember { mutableStateOf(prompt.initial) }
            val valid = validCollectionEditorName(name)
            PrivateDialog(stringResource(R.string.futox_seq_collections), cancel,
                stringResource(R.string.futox_editor_save), valid, { submit({ prompt.accept(name) }, true) }) {
                PrivateCollectionInput {
                    OutlinedTextField(value = name, onValueChange = { if (it.length <= 80) name = it },
                        modifier = Modifier.fillMaxWidth(), singleLine = true,
                        label = { Text(stringResource(R.string.futox_seq_label)) },
                        isError = name.isNotEmpty() && !valid,
                        supportingText = { Text(if (name.isNotEmpty() && !valid) stringResource(R.string.futox_editor_invalid) else "${name.length} / 80") },
                        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false))
                }
            }
        }
        is SequencePrompt.Editor -> SequenceEditor(prompt, cancel, submit)
        is SequencePrompt.ImportPreview -> PrivateDialog(
            "${stringResource(R.string.resource_importer_import_button)} (${prompt.drafts.size})", cancel,
            stringResource(R.string.resource_importer_import_button), confirm = { submit(prompt.accept, false) }) {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 320.dp), verticalArrangement = Arrangement.spacedBy(CollectionSpacing.medium)) {
                items(prompt.drafts) { draft ->
                    CollectionOutlinedCard(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(CollectionSpacing.small)) {
                            if (draft.label.isNotEmpty()) Text(draft.label, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(SequenceManagerActivity.shortPreview(draft.text), style = MaterialTheme.typography.bodyLarge, maxLines = 4, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}

/** Dedicated editor rather than a cramped modal; draft text is never normalized or saved in view state. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SequenceEditor(prompt: SequencePrompt.Editor, cancel: () -> Unit, submit: (() -> Unit, Boolean) -> Unit) {
    var label by remember { mutableStateOf(prompt.record?.label.orEmpty()) }
    var text by remember { mutableStateOf(prompt.record?.text.orEmpty()) }
    var collection by remember { mutableStateOf(prompt.collection) }
    val validLabel = validSequenceEditorLabel(label)
    val validText = validSequenceEditorText(text)
    val valid = validLabel && validText && (prompt.record != null || collection == null || prompt.groups.any { it.id == collection })
    BackHandler(onBack = cancel)
    CollectionScreen(
        stringResource(if (prompt.record == null) R.string.futox_seq_new else R.string.user_dict_settings_context_menu_edit_title),
        cancel, Modifier.imePadding()
    ) {
        CollectionBody(Modifier.weight(1f)) {
            PrivateCollectionInput {
                OutlinedTextField(value = label, onValueChange = { if (it.length <= 120) label = it },
                    modifier = Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text(stringResource(R.string.futox_seq_label)) }, isError = !validLabel,
                    supportingText = { Text(if (!validLabel) stringResource(R.string.futox_editor_invalid) else "${label.length} / 120") },
                    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false))
            }
            PrivateCollectionInput {
                OutlinedTextField(value = text, onValueChange = { if (it.length <= SequenceRecord.MAX_TEXT) text = it },
                    modifier = Modifier.fillMaxWidth(), minLines = 3, maxLines = 8,
                    label = { Text(stringResource(R.string.futox_seq_text)) }, isError = text.isNotEmpty() && !validText,
                    supportingText = { Text(if (text.isNotEmpty() && !validText) stringResource(R.string.futox_editor_invalid) else "${text.length} / ${SequenceRecord.MAX_TEXT}") },
                    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false))
            }
            if (validText) {
                Text(stringResource(R.string.futox_editor_preview), style = MaterialTheme.typography.titleSmall)
                CollectionOutlinedCard(Modifier.fillMaxWidth()) {
                    Text(SequenceManagerActivity.shortPreview(text), Modifier.padding(16.dp),
                        style = MaterialTheme.typography.headlineSmall, maxLines = 6, overflow = TextOverflow.Ellipsis)
                }
            }
            // Editing a record never silently changes collection membership. New records can select a destination.
            if (prompt.record == null) {
                Text(stringResource(R.string.futox_seq_collections), style = MaterialTheme.typography.titleSmall)
                Text(prompt.groups.firstOrNull { it.id == collection }?.name ?: stringResource(R.string.language_settings_resource_none),
                    style = MaterialTheme.typography.bodyMedium)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(CollectionSpacing.medium)) {
                    item(key = "none") {
                        CollectionFilterChip(selected = collection == null, onClick = { collection = null },
                            label = { Text(stringResource(R.string.language_settings_resource_none)) })
                    }
                    items(prompt.groups, key = { "group-${it.id}" }) { group ->
                        CollectionFilterChip(selected = collection == group.id, onClick = { collection = group.id },
                            label = { Text(group.name, Modifier.widthIn(max = 180.dp), maxLines = 1, overflow = TextOverflow.Ellipsis) })
                    }
                }
            }
            FlowRow(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = cancel, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(android.R.string.cancel)) }
                Button(enabled = valid, modifier = Modifier.heightIn(min = 48.dp), onClick = {
                    // Only the exact editor contents reach the store; the bounded preview is display-only.
                    submit({ prompt.accept(SequenceDraft(label, text, prompt.record?.favorite ?: false), collection) }, true)
                }) { Text(stringResource(R.string.futox_editor_save)) }
            }
        }
    }
}
