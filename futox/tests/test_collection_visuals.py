import unittest
from pathlib import Path

UIX = Path(__file__).resolve().parents[2] / 'java/src/org/futo/inputmethod/latin/uix'

class CollectionVisualTests(unittest.TestCase):
    def test_shared_scope_and_card_calls(self):
        for name in ('actions/StickerAction.kt', 'actions/emoji/SequencePanel.kt',
                     'collections/ui/SequenceDialogs.kt', 'collections/ui/SequenceManagerScreen.kt',
                     'stickers/StickerManagerScreen.kt', 'stickers/StickerDetailsScreen.kt',
                     'stickers/StickerImportScreen.kt', 'stickers/CollectionBackupScreen.kt'):
            source = (UIX / name).read_text()
            self.assertIn('CollectionOutlinedCard(', source)
            self.assertNotIn('import androidx.compose.material3.OutlinedCard', source)
            self.assertNotIn('import androidx.compose.material3.FilterChip', source)
        host = (UIX / 'collections/ui/CollectionUi.kt').read_text()
        self.assertLess(host.index('UixThemeAuto {'), host.index('CollectionVisualTheme {'))
        emoji = (UIX / 'actions/EmojiAction.kt').read_text()
        branch = emoji.split('if (sequences.value) {', 1)[-1]
        self.assertIn('CollectionVisualTheme {', branch)
        self.assertIn('CollectionVisualTheme { StickerPanel(', (UIX / 'actions/StickerAction.kt').read_text())
        visuals = (UIX / 'collections/ui/CollectionVisuals.kt').read_text()
        self.assertIn('MaterialTheme(colorScheme = colors)', visuals)
        self.assertIn('original.copy(', visuals)
        self.assertIn('surfaceTint = Color(anchor)', visuals)

    def test_selection_disabled_and_callbacks(self):
        visuals = (UIX / 'collections/ui/CollectionVisuals.kt').read_text()
        self.assertIn('.then(modifier).semantics { this.selected = selected }.toggleable(value = selected, enabled = enabled, role = Role.Checkbox, interactionSource = interaction, indication = androidx.compose.foundation.LocalIndication.current, onValueChange = { onClick() })', visuals)
        self.assertIn('if (selected) Text("✓", Modifier.clearAndSetSemantics { })', visuals)
        self.assertIn('if (!enabled) Text("—", Modifier.clearAndSetSemantics { })', visuals)
        self.assertIn('foreground(original.outline, 3.0)', visuals)
        self.assertIn('if (selected) 2.dp else 1.dp', visuals)
        self.assertIn('heightIn(min = CollectionSpacing.target)', visuals)
        self.assertNotIn('rememberSaveable', visuals)
        self.assertIn('selected = selected', (UIX / 'stickers/StickerImportScreen.kt').read_text())
        self.assertIn('selected = selected', (UIX / 'stickers/StickerManagerScreen.kt').read_text())

    def test_shared_action_and_field_styles_are_wired(self):
        import re
        for name in ('actions/StickerAction.kt', 'actions/emoji/SequencePanel.kt',
                     'collections/ui/CollectionUi.kt', 'collections/ui/SequenceDialogs.kt', 'collections/ui/SequenceManagerScreen.kt',
                     'stickers/StickerManagerScreen.kt', 'stickers/StickerDetailsScreen.kt', 'stickers/StickerImportScreen.kt', 'stickers/CollectionBackupScreen.kt'):
            source = (UIX / name).read_text()
            self.assertIsNone(re.search(r'\b(?:Button|TextButton|OutlinedButton|IconButton|IconToggleButton|Checkbox|OutlinedTextField|DropdownMenuItem)\(', source), name)
        visuals = (UIX / 'collections/ui/CollectionVisuals.kt').read_text()
        for token in ('CollectionButtonImpl(', 'collectionControlState(enabled, pressed)', 'onFocusChanged { focused = it.isFocused }',
                      'PathEffect.dashPathEffect', 'Color.Black, Color.White', 'disabledContentColor = colors.onSurface',
                      'CollectionContrast.fieldPalette(', 'focusedContainerColor = fill', 'selectionColors = selection',
                      'focusedBorderColor = outline', 'disabledBorderColor = outline'):
            self.assertIn(token, visuals)
        native = (UIX / 'ActionTextEdit.kt').read_text()
        for token in ('if (privateText) CollectionContrast.fieldPalette(', 'editText.highlightColor = palette?.selection ?: highlight',
                      'setColor(palette.background)', 'android.R.attr.state_focused', 'editText.setPadding(pad, pad, pad, pad)'):
            self.assertIn(token, native)
        emoji = (UIX / 'actions/EmojiAction.kt').read_text()
        self.assertIn('CollectionTextButton(onClick = { if (mounted() && generation == sequenceSearchGeneration)', emoji)
        self.assertIn('IconButton(onClick = { searching.value = true })', emoji)
