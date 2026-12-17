"""Source integration guards. Real repository/cache JVM tests and connected bitmap tests are separate."""
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
UIX = ROOT / 'java/src/org/futo/inputmethod/latin/uix'
STICKERS = UIX / 'stickers'

class StickerPreviewCacheTests(unittest.TestCase):
    def test_shared_verified_still_cache(self):
        local = (STICKERS / 'LocalStickers.kt').read_text()
        shared = (STICKERS / 'RememberStickerPreview.kt').read_text()
        panel = (UIX / 'actions/StickerAction.kt').read_text()
        manager = (STICKERS / 'StickerManagerScreen.kt').read_text()
        details = (STICKERS / 'StickerDetailsScreen.kt').read_text()
        self.assertIn('StickerPreviewCache<PreviewKey, Bitmap>(8L * 1024 * 1024, 128)', local)
        self.assertIn('it.allocationByteCount.toLong()', local)
        self.assertIn('PreviewKey(record, edge)', local)
        loader = (STICKERS / 'StickerPreviewLoader.kt').read_text()
        body = local.split('internal suspend fun preview(', 1)[1].split('internal fun clearPreviewCache', 1)[0]
        self.assertIn('previewLoader.load(PreviewKey(record, edge)', body)
        self.assertIn('get(app).read(record, permitted, consume)', body)
        self.assertLess(loader.index('cache.ticket('), loader.index('lane.withLock'))
        self.assertLess(loader.index('readVerified(permitted)'), loader.index('cache.get(ticket)'))
        self.assertIn('finally { cache.finish(ticket) }', loader)
        self.assertIn('return cache.publish(ticket, permitted) { deliver(value) }', loader)
        self.assertNotIn('recycle()', shared + body + loader)
        for source in (manager, panel):
            self.assertIn('rememberStickerPreview(context, record, edge, authorized)', source)
        self.assertIn('StickerLimits.PREVIEW_EDGE, authorized)', details)
        animation = local.split('internal suspend fun animatedPreview(', 1)[1].split('private fun decode(file:', 1)[0]
        self.assertNotIn('previews.', animation)
        self.assertNotIn('previewLoader', animation)

    def test_lifecycle_invalidation_and_lock_order(self):
        local = (STICKERS / 'LocalStickers.kt').read_text()
        repo = (STICKERS / 'StickerRepository.kt').read_text()
        cache = (STICKERS / 'StickerPreviewCache.kt').read_text()
        self.assertIn('SequenceLockObserver(app) { previews.clear(); playbackRequests.stopAll() }', local)
        self.assertIn('override fun onTrimMemory(level: Int)', local)
        self.assertIn('if (level != ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) { previews.clear(); playbackRequests.stopAll() }', local)
        self.assertIn('override fun onLowMemory() { previews.clear(); playbackRequests.stopAll() }', local)
        self.assertIn('?.isInteractive == true', local)
        self.assertIn('onDeleted = { id -> previews.invalidate { it.record.id == id }; playbackRequests.stopRecord(id) }', local)
        deletion = repo.split('fun delete(record:', 1)[1]
        self.assertLess(deletion.index('check(dir.renameTo(deleted))'), deletion.index('onDeleted(record.id)'))
        self.assertLess(deletion.index('onDeleted(record.id)'), deletion.index('syncDirectory(root)'))
        self.assertIn('digest(original, authorized) == record.id', repo)
        self.assertIn('requests.forEach { if (matches(it.key)) it.valid = false }', cache)
        self.assertIn('requests.size < maxRequests', cache)
        self.assertIn('bytes > maxBytes - cost', cache)
        self.assertNotIn('recycle(', cache)

    def test_connected_and_jvm_coverage_registered(self):
        scenario = (ROOT / 'tests/src/org/futo/inputmethod/latin/uix/collections/CollectionReturnNavigationTest.kt').read_text()
        self.assertIn('@Test fun sharedStickerPreviewCacheIntegrityAndRevocation()', scenario)
        self.assertIn('@Test fun sharedStickerPreviewCacheAcrossSurfaces()', scenario)
        self.assertIn('keyboardEntry.identity === managerEntry.identity && keyboardEntry.hits > managerEntry.hits', scenario)
        body = scenario.split('@Test fun sharedStickerPreviewCacheIntegrityAndRevocation()', 1)[1].split('@Test fun ', 1)[0]
        for token in ('first === b.await()', 'original.writeBytes(', 'onTrimMemory(', 'device.sleep()', 'StickerLibrary.delete(', '!afterWake.isRecycled'):
            self.assertIn(token, body)
        checks = (ROOT / 'src/test/java/org/futo/inputmethod/latin/uix/stickers/StickerPreviewCacheTest.kt').read_text()
        for name in ('entryAndByteBudgets', 'lruAndPreviewSizeIdentity', 'deletionAndRevocationTickets', 'outstandingBoundAndRaces', 'originalVerificationAndDeleteFailure', 'realLoaderSharesVerifiedDecode', 'realLoaderCancellationAndInvalidation'):
            self.assertIn('@Test fun ' + name, checks)
