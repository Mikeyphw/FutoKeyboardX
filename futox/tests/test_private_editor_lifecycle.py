"""Lifecycle source integration; actual ownership and UI assertions run on Android."""
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
IME = ROOT / 'java/src/org/futo/inputmethod/latin'
UIX = IME / 'uix'


class PrivateEditorLifecycleTests(unittest.TestCase):
    def test_epoch_bound_revocation_precedes_framework_transition(self):
        ime = (IME / 'LatinIME.kt').read_text().split('class LatinIME :', 1)[1]
        for name in ('onStartInput(', 'onFinishInputView(', 'onFinishInput(', 'onWindowHidden('):
            body = ime.split('override fun ' + name, 1)[1].split('\n    }', 1)[0]
            self.assertLess(body.index('sequenceEpochState.longValue++'), body.index('uixManager.invalidatePrivateCollection()'))
            self.assertLess(body.index('uixManager.invalidatePrivateCollection()'), body.index('super.'))
        self.assertIn('SequenceLockObserver(this) { uixManager.invalidatePrivateCollection() }', ime)
        self.assertIn('uixManager.validatePrivateCollectionTarget()', ime)
        manager = (UIX / 'UixManager.kt').read_text()
        self.assertIn('releasePrivateEditor(resumeKeyboard)', manager)
        self.assertIn('restartInput = resumeKeyboard', manager)
        self.assertIn('activeDialogRequest.value = null', manager)

    def test_old_wrapper_revoked_and_no_native_view_reuse_after_close(self):
        source = (UIX / 'ActionTextEdit.kt').read_text()
        self.assertIn('private val ic: InputConnection', source)
        self.assertIn('view.connectionGate.access(false) { ic.commitText(text, newCursorPosition) }', source)
        self.assertIn('view.connectionGate.access(null) { ic.getTextBeforeCursor(n, flags) }', source)
        self.assertIn('if(inspection || !connectionGate.isActive()) return null', source)
        self.assertIn('if(editText.connectionGate.isActive() && text.value', source)
        self.assertIn('mayAcquirePrivateConnection?.invoke() == false', source)
        self.assertIn('if (!privateText) imm.showSoftInput(editText, 0)', source)
        self.assertIn('View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS', source)
        ime = (IME / 'LatinIME.kt').read_text().split('fun overrideInputConnection(', 1)[1]
        self.assertLess(ime.index('revokePrivateEditor()'), ime.index('this.overrideInputConnection = to'))
        self.assertIn('if (restartInput)', ime)

    def test_parent_authority_and_configuration_continuity(self):
        sticker = (UIX / 'actions/StickerAction.kt').read_text()
        self.assertIn('private val searchState = StickerSearchState()', sticker)
        self.assertIn('open.set(false); LocalStickers.playbackRequests.stopOwner(open); searchState.clear()', sticker)
        self.assertIn('fun sessionAuthorized() = parentOpen.get() && sessionOpen.get()', sticker)
        for operation in ('StickerShareProvider.prepare(context, record, target.capability, ::sessionAuthorized',
                          'StickerLibrary.edit(context, record, ::sessionAuthorized)',
                          'StickerLibrary.delete(context, record, ::sessionAuthorized)'):
            self.assertIn(operation, sticker)
        for file in ('actions/StickerAction.kt', 'actions/EmojiAction.kt'):
            s = (UIX / file).read_text()
            self.assertIn('searchConnection?.let { manager.unsetInputConnection(it) }', s)
            self.assertIn('mayAcquirePrivateConnection = {', s)
        emoji = (UIX / 'actions/EmojiAction.kt').read_text()
        self.assertIn('session == sequenceSessionGeneration', emoji)
        self.assertIn('windowOpen = false', emoji)
        for file in ('actions/emoji/SequencePanel.kt', 'collections/ui/SequenceManagerScreen.kt', 'stickers/StickerManagerScreen.kt'):
            s = (UIX / file).read_text()
            self.assertIn('isTraversalGroup = true', s)
            self.assertIn('traversalIndex = 0f', s)
            self.assertIn('traversalIndex = 1f', s)


if __name__ == '__main__': unittest.main()
