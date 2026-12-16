package org.futo.inputmethod.latin.uix.collections;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.res.AssetFileDescriptor;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.ParcelFileDescriptor;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;

/**
 * Test APK only. Android can instantiate this provider in the test package's
 * own process, outside the instrumentation classloader. Keep its entire
 * implementation on Android/Java platform APIs; the target supplies Kotlin
 * classes to instrumentation, not to that independent process.
 */
public final class LifecycleDocumentFixtureProvider extends ContentProvider {
    public static final String AUTHORITY = "org.futo.inputmethod.latin.tests.lifecycle-documents";
    public static final byte[] FIXTURE = "Synthetic document fixture\n".getBytes(StandardCharsets.UTF_8);
    private static final Pattern TOKEN = Pattern.compile("[a-f0-9-]{36}");

    private static final class State {
        final AtomicBoolean opened = new AtomicBoolean(false);
        final AtomicBoolean cancelled = new AtomicBoolean(false);
        final CountDownLatch release = new CountDownLatch(1);
        volatile ParcelFileDescriptor peer;

        synchronized void closePeer() {
            if (peer == null) return;
            try {
                peer.close();
            } catch (IOException ignored) {
                // Explicit release is best effort; the transfer itself must reject revocation.
            } finally {
                peer = null;
            }
        }
    }

    private final ConcurrentHashMap<String, State> states = new ConcurrentHashMap<>();

    private void requireFixtureCaller() {
        String caller = getCallingPackage();
        if (!"org.futo.inputmethod.latin".equals(caller)
                && !"org.futo.inputmethod.latin.unstable".equals(caller)
                && !"org.futo.inputmethod.latin.playstore".equals(caller)
                && !"org.futo.inputmethod.latin.tests".equals(caller)) {
            throw new SecurityException("Unexpected fixture caller");
        }
    }

    private static String validate(String token) {
        if (token == null || !TOKEN.matcher(token).matches()) {
            throw new IllegalArgumentException("Invalid fixture token");
        }
        return token;
    }

    private File file(String token) {
        if (getContext() == null) throw new IllegalStateException("Provider not attached");
        return new File(getContext().getCacheDir(), "futox-lifecycle-" + token);
    }

    @Override public boolean onCreate() { return true; }
    @Override public String getType(Uri uri) { return "application/octet-stream"; }
    @Override public Cursor query(Uri uri, String[] projection, String selection,
            String[] selectionArgs, String sortOrder) { return null; }
    @Override public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri uri, ContentValues values, String selection,
            String[] selectionArgs) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri uri, String selection, String[] selectionArgs) { throw new UnsupportedOperationException(); }

    @Override
    public AssetFileDescriptor openAssetFile(Uri uri, String mode, CancellationSignal signal)
            throws FileNotFoundException {
        requireFixtureCaller();
        List<String> segments = uri.getPathSegments();
        if (segments.size() != 2) throw new IllegalArgumentException("Invalid fixture URI");
        String key = validate(segments.get(0));
        State state = states.computeIfAbsent(key, unused -> new State());
        String kind = segments.get(1);
        if (signal != null) signal.throwIfCanceled();
        ParcelFileDescriptor descriptor;
        try {
            switch (kind) {
                case "open-block":
                    if (signal != null) {
                        signal.setOnCancelListener(() -> {
                            state.cancelled.set(true);
                            state.release.countDown();
                        });
                    }
                    try {
                        state.opened.set(true);
                        if (!state.release.await(15, TimeUnit.SECONDS)) {
                            throw new IllegalStateException("Blocked open timed out");
                        }
                        if (signal != null) signal.throwIfCanceled();
                        throw new IllegalStateException("Blocked open was released without cancellation");
                    } catch (InterruptedException error) {
                        Thread.currentThread().interrupt();
                        throw new IllegalStateException("Fixture open interrupted", error);
                    } finally {
                        if (signal != null) signal.setOnCancelListener(null);
                    }
                case "read-block":
                case "write-block":
                    ParcelFileDescriptor[] pipe = ParcelFileDescriptor.createPipe();
                    boolean reader = "read-block".equals(kind);
                    synchronized (state) {
                        state.peer = pipe[reader ? 1 : 0];
                        state.opened.set(true);
                    }
                    descriptor = pipe[reader ? 0 : 1];
                    break;
                case "read":
                    try (FileOutputStream output = new FileOutputStream(file(key))) {
                        output.write(FIXTURE);
                    }
                    descriptor = ParcelFileDescriptor.open(file(key), ParcelFileDescriptor.MODE_READ_ONLY);
                    break;
                case "write":
                    descriptor = ParcelFileDescriptor.open(file(key), ParcelFileDescriptor.MODE_CREATE
                            | ParcelFileDescriptor.MODE_TRUNCATE | ParcelFileDescriptor.MODE_WRITE_ONLY);
                    break;
                case "readback":
                    descriptor = ParcelFileDescriptor.open(file(key), ParcelFileDescriptor.MODE_READ_ONLY);
                    break;
                default:
                    throw new IllegalArgumentException("Unknown fixture mode");
            }
        } catch (IOException error) {
            FileNotFoundException wrapped = new FileNotFoundException("Fixture I/O failed");
            wrapped.initCause(error);
            throw wrapped;
        }
        state.opened.set(true);
        return new AssetFileDescriptor(descriptor, 0, AssetFileDescriptor.UNKNOWN_LENGTH);
    }

    @Override
    public AssetFileDescriptor openTypedAssetFile(Uri uri, String mimeTypeFilter, Bundle opts,
            CancellationSignal signal) throws FileNotFoundException {
        return openAssetFile(uri, "r", signal);
    }

    @Override
    public Bundle call(String method, String arg, Bundle extras) {
        requireFixtureCaller();
        String key = validate(arg);
        State state = states.computeIfAbsent(key, unused -> new State());
        if ("release".equals(method) || "cleanup".equals(method)) {
            state.release.countDown();
            state.closePeer();
        }
        if ("cleanup".equals(method)) {
            states.remove(key, state);
            file(key).delete();
        } else if (!"status".equals(method) && !"release".equals(method)) {
            throw new IllegalArgumentException("Unknown fixture method");
        }
        Bundle result = new Bundle();
        result.putBoolean("opened", state.opened.get());
        result.putBoolean("cancelled", state.cancelled.get());
        return result;
    }
}
