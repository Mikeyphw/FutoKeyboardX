"""Validate the exact reviewed Instagram APK's static symbol map; never invoke hooks."""
import argparse
import hashlib
import json
import struct
import zipfile
from pathlib import Path


def require(condition, message):
    if not condition:
        raise ValueError(message)


def sha(path):
    with path.open('rb') as stream:
        return hashlib.file_digest(stream, 'sha256').hexdigest()


def methods(data, targets):
    require(data.startswith(b'dex\n') and len(data) >= 112, 'Not a supported DEX')

    def uint(offset):
        return struct.unpack_from('<I', data, offset)[0]

    def ushort(offset):
        return struct.unpack_from('<H', data, offset)[0]

    def leb(offset):
        result = 0
        for shift in range(0, 35, 7):
            byte = data[offset]
            offset += 1
            result |= (byte & 127) << shift
            if not byte & 128:
                return result, offset
        raise ValueError('Invalid DEX integer')

    strings = []
    for index in range(uint(56)):
        _, start = leb(uint(uint(60) + 4 * index))
        strings.append(data[start:data.index(b'\0', start)].decode('utf-8', 'replace'))
    types = [strings[uint(uint(68) + 4 * index)] for index in range(uint(64))]
    found = []
    for index in range(uint(96)):
        offset = uint(100) + 32 * index
        owner = types[uint(offset)]
        cursor = uint(offset + 24)
        if owner not in targets or not cursor:
            continue
        sizes = []
        for _ in range(4):
            count, cursor = leb(cursor)
            sizes.append(count)
        for _ in range(sizes[0] + sizes[1]):
            _, cursor = leb(cursor)
            _, cursor = leb(cursor)
        for count in sizes[2:]:
            method_id = 0
            for _ in range(count):
                delta, cursor = leb(cursor)
                method_id += delta
                access, cursor = leb(cursor)
                code, cursor = leb(cursor)
                method = uint(92) + method_id * 8
                name = strings[uint(method + 4)]
                if name not in targets[owner]:
                    continue
                require(types[ushort(method)] == owner and code, 'Method owner or bytecode absent')
                proto = uint(76) + ushort(method + 2) * 12
                params = uint(proto + 8)
                args = [types[ushort(params + 4 + 2 * j)] for j in range(uint(params))] if params else []
                end = code + 16 + uint(code + 12) * 2
                require(end <= len(data), 'Truncated DEX instructions')
                found.append({'class': owner, 'name': name, 'parameters': args,
                              'return': types[uint(proto + 4)], 'access': access,
                              'code_sha256': hashlib.sha256(data[code + 16:end]).hexdigest()})
    return found


def verify(apk, expected):
    require(apk.is_file() and not apk.is_symlink(), 'APK must be an ordinary file')
    require(apk.stat().st_size == expected['apk_size'] and sha(apk) == expected['apk_sha256'],
            'APK identity differs; no symbol reuse permitted')
    require(expected['dispatch_authorized'] is False and expected['runtime_acceptance'] == 'NOT_OBSERVED',
            'Static evidence cannot authorize native dispatch')
    result = []
    with zipfile.ZipFile(apk) as archive:
        for name, pin in expected['dex'].items():
            require(archive.namelist().count(name) == 1, 'DEX entry missing or duplicate')
            raw = archive.read(name)
            require(hashlib.sha256(raw).hexdigest() == pin, 'DEX identity differs')
            selected = [m for m in expected['methods'] if m['dex'] == name]
            targets = {}
            for row in selected:
                targets.setdefault(row['class'], set()).add(row['name'])
            result.extend({'dex': name, **row} for row in methods(raw, targets))
    def canonical(rows):
        return sorted(json.dumps(row, sort_keys=True) for row in rows)

    require(canonical(result) == canonical(expected['methods']), 'Static method roster differs')
    return {'state': 'STATIC_MAP_VERIFIED', 'apk_sha256': expected['apk_sha256'],
            'methods': len(result), 'runtime_acceptance': 'NOT_OBSERVED', 'dispatch_authorized': False}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('apk', type=Path)
    args = parser.parse_args()
    expected = json.loads(Path(__file__).with_name('ime-map.json').read_text())
    try:
        print(json.dumps(verify(args.apk, expected), sort_keys=True))
    except (OSError, ValueError, KeyError, struct.error, zipfile.BadZipFile) as error:
        raise SystemExit(f'APK MAP REFUSED: {error}') from error


if __name__ == '__main__':
    main()
