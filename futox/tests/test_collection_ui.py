"""Source wiring for the shared collection UI; rendering is qualified by hosted Android/device tests."""
import unittest
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
UIX = ROOT / 'java/src/org/futo/inputmethod/latin/uix'
HOST = UIX / 'collections/ui/CollectionUi.kt'
BACKUP = UIX / 'stickers/CollectionBackupActivity.kt'
IMPORT = UIX / 'stickers/StickerImportActivity.kt'
A = '{http://schemas.android.com/apk/res/android}'


class CollectionUiTests(unittest.TestCase):
    def test_host_reuses_existing_theme_and_insets(self):
        src = HOST.read_text()
        self.assertIn('PrivateCollectionActivity : ComponentActivity()', src)
        self.assertLess(src.index('DataStoreCacheProvider {'), src.index('SharedPrefsCacheProvider {'))
        self.assertLess(src.index('SharedPrefsCacheProvider {'), src.index('UixThemeAuto {'))
        self.assertIn('MaterialTheme.colorScheme.background', src)
        self.assertIn('enableEdgeToEdge(style, style)', src)
        self.assertIn('Modifier.safeDrawingPadding()', src)
        self.assertIn('widthIn(max = 680.dp)', src)
        self.assertIn('verticalScroll(rememberScrollState())', src)
        self.assertNotIn('lightColorScheme(', src)
        self.assertNotIn('darkColorScheme(', src)

    def test_secure_host_and_dialog(self):
        src = HOST.read_text()
        self.assertLess(src.index('FLAG_SECURE) != 0'), src.index('setContent {'))
        self.assertIn('LocalSaveableStateRegistry provides null', src)
        self.assertIn('check(!uiRevoked && !isFinishing && !isDestroyed)', src)
        self.assertIn('uiRevoked = true', src)
        self.assertIn('setContentView(FrameLayout(this)', src)
        self.assertIn('isSaveFromParentEnabled = false', src)
        self.assertIn('DialogProperties(securePolicy = SecureFlagPolicy.SecureOn)', src)
        self.assertIn('onDismissRequest = onCancel', src)
        self.assertNotIn('rememberSaveable(', src)

    def test_private_input_compose_opt_in(self):
        src = HOST.read_text()
        self.assertIn('import androidx.compose.ui.ExperimentalComposeUiApi', src)
        self.assertRegex(src, r'@OptIn\(ExperimentalComposeUiApi::class\)\s*'
                         r'@Composable\s+internal fun PrivateCollectionInput\(')
        self.assertNotIn('@file:OptIn', src)
        self.assertNotIn('@Suppress(', src)
        method = src[src.index('internal fun PrivateCollectionInput('):
                     src.index('internal fun PrivateDialogBody(')]
        for guard in ('InterceptPlatformTextInput(interceptor', 'nextHandler.startInputMethod(',
                      'request.createInputConnection(outAttributes)', 'InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS',
                      'EditorInfo.IME_FLAG_NO_EXTRACT_UI', 'Build.VERSION.SDK_INT >= 26',
                      'EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING', 'return connection'):
            self.assertIn(guard, method)

    def test_accessible_primitives(self):
        src = HOST.read_text()
        self.assertIn('Icons.AutoMirrored.Filled.ArrowBack', src)
        self.assertIn('stringResource(R.string.action_keyboard_modes_go_back)', src)
        self.assertIn('semantics { heading(); testTag = "FutoxCollectionTitle"; testTagsAsResourceId = true }', src)
        self.assertIn('testTag = "FutoxCollectionBack"; testTagsAsResourceId = true', src)
        self.assertIn('contentDescription = backLabel', src)
        self.assertIn('heightIn(min = 48.dp)', src)
        self.assertIn('liveRegion = LiveRegionMode.Polite', src)
        self.assertIn('CircularProgressIndicator()', src)
        self.assertIn('OutlinedButton(', src)
        self.assertIn('Button(onClick = onClick', src)

    def test_backup_confirmation_consumed_before_dispatch(self):
        src = BACKUP.read_text()
        for guard in ('!busy && pending == 0 && prompt == null && review == null', 'prompt !== expected',
                      'onConfirm = { resolvePrompt(current, true) }',
                      'onCancel = { resolvePrompt(current, false) }',
                      'review !== expected', 'if (!accept) { work(BackupPhase.DISCARDING, { cleanup() })',
                      'finally { cleanup() }'):
            self.assertIn(guard, src)
        method = src[src.index('private fun resolvePrompt'):src.index('private fun refresh')]
        self.assertLess(method.index('prompt = null'), method.index('expected.accept()'))
        self.assertLess(src.index('CollectionBackup.preflight'), src.index('private fun preview'))
        self.assertIn('snapshot = verified', src)
        self.assertEqual(src.count('CollectionBackup.restore('), 1)
        self.assertNotIn('AlertDialog.Builder', src)

    def test_pilot_activities_revoke_and_preserve_entry_boundaries(self):
        for path in (BACKUP, IMPORT):
            src = path.read_text()
            self.assertIn(': PrivateCollectionActivity()', src)
            self.assertLess(src.index('window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)'),
                            src.index('setCollectionContent {'))
            self.assertLess(src.index('SequenceLockObserver(this) { revoke() }'), src.index('setCollectionContent {'))
            self.assertIn('savedInstanceState != null', src)
            self.assertRegex(src, r'revoked\.(set|getAndSet)\(true\)')
            self.assertIn('revokeCollectionContent(); finish()', src)
            self.assertIn('LocalCollections.unlocked(this)', src)
            self.assertNotIn('takePersistableUriPermission', src)
        src = IMPORT.read_text()
        self.assertIn('if (!available() || screen !== expected || expected.mustChoose) return', src)
        self.assertIn('screen = StickerImportScreenState.Running(', src)
        self.assertIn('checkUriPermission(', src)
        self.assertNotIn('AlertDialog.Builder', src)
        self.assertIn('onConfirm = ::startImport', src)
        app = ET.parse(ROOT / 'java/AndroidManifest.xml').getroot().find('application')
        activities = {x.get(A + 'name'): x for x in app.findall('activity')}
        for name in ('CollectionBackupActivity', 'StickerImportActivity', 'StickerShareActivity'):
            item = activities['.uix.stickers.' + name]
            self.assertEqual(item.get(A + 'theme'), '@style/Theme.AppCompat.DayNight.NoActionBar')
            self.assertEqual(item.get(A + 'exported'), 'true' if name == 'StickerShareActivity' else 'false')
        self.assertEqual(activities['.uix.stickers.StickerImportActivity'].findall('intent-filter'), [])


if __name__ == '__main__':
    unittest.main()
