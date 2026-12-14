"""Standalone API-boundary regression, compiled against real SDK; no Gradle/device claim."""
import argparse
import subprocess
from pathlib import Path


def run(*argv):
    subprocess.run([str(a) for a in argv], check=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--android-jar', type=Path, required=True)
    parser.add_argument('--output', type=Path, required=True)
    args = parser.parse_args()
    out = args.output.resolve()
    out.mkdir(parents=True, exist_ok=False)
    root = Path(__file__).resolve().parents[2]
    sdk = args.android_jar.resolve(strict=True)
    source = root / 'java/src/org/futo/inputmethod/latin/uix'
    jar = out / 'boundary.jar'
    # Compile the production provider dependency graph, not a replacement provider stub.
    paths = [source / 'stickers' / name for name in (
        'StickerDeliveryPolicy.kt', 'StickerDelivery.kt', 'StickerShareProvider.kt',
        'StickerLeaseTable.kt', 'StickerMedia.kt', 'StickerRepository.kt', 'LocalStickers.kt',
    )] + [source / 'collections' / name for name in (
        'SequenceTarget.kt', 'CollectionStore.kt', 'SequenceRecord.kt', 'LocalCollections.kt', 'SequenceLockObserver.kt',
    )]
    run('kotlinc', *paths, root / 'futox/tests/kotlin/ApiBoundaryChecks.kt',
        '-cp', sdk, '-Werror', '-include-runtime', '-d', jar)
    for api in (24, 25, 26, 33, 35):
        work = out / str(api)
        src = work / 'src'
        classes = work / 'classes'
        classes.mkdir(parents=True)
        fields = 'public String[] contentMimeTypes;' if api >= 25 else ''
        # Match the runtime linkage surface required by the exact compiled target classes.
        # These fixtures cannot establish real Android behavior or replace hosted lint.
        definitions = {
            'android/os/Build.java': f'package android.os; public class Build {{ public static class VERSION {{ public static final int SDK_INT = {api}; }} }}',
            'android/os/Bundle.java': 'package android.os; public class Bundle { private final java.util.Map<String,String> strings = new java.util.HashMap<>(); public void putString(String k,String v) { strings.put(k,v); } public String getString(String k) { return strings.get(k); } }',
            'android/os/Looper.java': 'package android.os; public class Looper { private static final Looper MAIN = new Looper(); public static Looper myLooper() { return MAIN; } public static Looper getMainLooper() { return MAIN; } }',
            'android/view/inputmethod/EditorInfo.java': f'package android.view.inputmethod; public class EditorInfo {{ public String packageName; public int inputType, imeOptions; public android.os.Bundle extras; {fields} }}',
            'android/view/inputmethod/InputConnection.java': 'package android.view.inputmethod; public interface InputConnection {}',
        }
        paths = []
        for name, text in definitions.items():
            file = src / name
            file.parent.mkdir(parents=True, exist_ok=True)
            file.write_text(text + '\n')
            paths.append(file)
        run('javac', '-cp', sdk, '-d', classes, *paths)
        run('java', '-cp', f'{classes}:{jar}:{sdk}', 'org.futo.inputmethod.latin.uix.stickers.ApiBoundaryChecksKt')


if __name__ == '__main__':
    main()
