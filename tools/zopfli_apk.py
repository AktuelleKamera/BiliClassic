import argparse
import hashlib
import os
import pickle
import re
import struct
import subprocess
import sys
import tempfile
import time
import zlib
import zipfile

try:
    import zopfli.zlib as zopfli_zlib
    import zopfli.png as zopfli_png
except Exception as exc:
    raise SystemExit("zopfli is required: python -m pip install zopfli") from exc


def target(name):
    return (name.startswith("lib/") and name.endswith(".so")) or bool(
        re.match(r"classes\d*\.dex$", name)
    )


def _paeth(a, b, c):
    p = a + b - c
    pa = abs(p - a)
    pb = abs(p - b)
    pc = abs(p - c)
    if pa <= pb and pa <= pc:
        return a
    if pb <= pc:
        return b
    return c


def _filter_rows(rows, row_size, bpp, mode):
    out = bytearray()
    previous = bytearray(row_size)
    for row in rows:
        if mode == "auto":
            best = None
            for kind in range(5):
                candidate = bytearray(row_size)
                for i in range(row_size):
                    left = row[i - bpp] if i >= bpp else 0
                    up = previous[i]
                    up_left = previous[i - bpp] if i >= bpp else 0
                    if kind == 0:
                        value = row[i]
                    elif kind == 1:
                        value = (row[i] - left) & 255
                    elif kind == 2:
                        value = (row[i] - up) & 255
                    elif kind == 3:
                        value = (row[i] - ((left + up) >> 1)) & 255
                    else:
                        value = (row[i] - _paeth(left, up, up_left)) & 255
                    candidate[i] = value
                score = sum(min(value, 256 - value) for value in candidate)
                if best is None or score < best[0]:
                    best = (score, kind, candidate)
            out.append(best[1])
            out += best[2]
        else:
            out.append(mode)
            for i in range(row_size):
                left = row[i - bpp] if i >= bpp else 0
                up = previous[i]
                up_left = previous[i - bpp] if i >= bpp else 0
                if mode == 0:
                    value = row[i]
                elif mode == 1:
                    value = (row[i] - left) & 255
                elif mode == 2:
                    value = (row[i] - up) & 255
                elif mode == 3:
                    value = (row[i] - ((left + up) >> 1)) & 255
                else:
                    value = (row[i] - _paeth(left, up, up_left)) & 255
                out.append(value)
        previous = row
    return bytes(out)


def _png_chunks(data):
    if data[:8] != b"\x89PNG\r\n\x1a\n":
        raise ValueError("not png")
    pos = 8
    chunks = []
    idat = []
    while pos + 12 <= len(data):
        size = struct.unpack(">I", data[pos:pos + 4])[0]
        kind = data[pos + 4:pos + 8]
        payload = data[pos + 8:pos + 8 + size]
        chunks.append((kind, payload))
        pos += 12 + size
        if kind == b"IDAT":
            idat.append(payload)
    if not chunks or chunks[0][0] != b"IHDR":
        raise ValueError("no ihdr")
    return chunks, b"".join(idat)


def _png_build(chunks, idat):
    out = bytearray(b"\x89PNG\r\n\x1a\n")
    inserted = False
    for kind, payload in chunks:
        if kind == b"IDAT":
            if inserted:
                continue
            payload = idat
            inserted = True
        out += struct.pack(">I", len(payload)) + kind + payload
        out += struct.pack(">I", zlib.crc32(kind + payload) & 0xffffffff)
    return bytes(out)


def _optimize_png_python(data):
    try:
        chunks, idat = _png_chunks(data)
        if any(kind == b"acTL" for kind, _ in chunks):
            return data
        ihdr = chunks[0][1]
        if len(ihdr) != 13:
            return data
        width, height, depth, color, _, _, interlace = struct.unpack(
            ">IIBBBBB", ihdr
        )
        if interlace != 0 or color not in (0, 2, 3, 4, 6):
            return data
        channels = {0: 1, 2: 3, 3: 1, 4: 2, 6: 4}[color]
        row_size = (width * channels * depth + 7) // 8
        bpp = max(1, (channels * depth + 7) // 8)
        raw = zlib.decompress(idat)
        if len(raw) != (row_size + 1) * height:
            return data

        rows = []
        previous = bytearray(row_size)
        pos = 0
        for _ in range(height):
            kind = raw[pos]
            pos += 1
            row = bytearray(raw[pos:pos + row_size])
            pos += row_size
            if kind == 1:
                for i in range(row_size):
                    row[i] = (row[i] + (row[i - bpp] if i >= bpp else 0)) & 255
            elif kind == 2:
                for i in range(row_size):
                    row[i] = (row[i] + previous[i]) & 255
            elif kind == 3:
                for i in range(row_size):
                    left = row[i - bpp] if i >= bpp else 0
                    row[i] = (row[i] + ((left + previous[i]) >> 1)) & 255
            elif kind == 4:
                for i in range(row_size):
                    left = row[i - bpp] if i >= bpp else 0
                    up_left = previous[i - bpp] if i >= bpp else 0
                    row[i] = (row[i] + _paeth(left, previous[i], up_left)) & 255
            elif kind != 0:
                return data
            rows.append(row)
            previous = row

        filtered = [raw]
        for mode in ("auto", 0, 1, 2, 3, 4):
            filtered.append(_filter_rows(rows, row_size, bpp, mode))
        filtered = list(dict.fromkeys(filtered))
        filtered.sort(key=lambda payload: len(zlib.compress(payload, 9)))
        candidates = []
        for payload in filtered[:2]:
            try:
                candidates.append(zopfli_zlib.compress(payload, numiterations=100))
            except Exception:
                pass
        if not candidates:
            return data
        rebuilt = _png_build(chunks, min(candidates, key=len))
        return rebuilt if len(rebuilt) < len(data) else data
    except Exception:
        return data


def optimize_png(data):
    try:
        chunks, _ = _png_chunks(data)
        if any(kind == b"acTL" for kind, _ in chunks):
            return data
        keepchunks = sorted({
            kind.decode("ascii")
            for kind, _ in chunks
            if kind not in (b"IHDR", b"PLTE", b"IDAT", b"IEND")
        })
        rebuilt = zopfli_png.optimize(
            data,
            lossy_transparent=False,
            lossy_8bit=False,
            keepchunks=keepchunks,
            use_zopfli=True,
            num_iterations=15,
            num_iterations_large=5,
        )
        return rebuilt if len(rebuilt) < len(data) else data
    except Exception:
        return _optimize_png_python(data)


def deflate(data, level=9):
    c = zlib.compressobj(level, zlib.DEFLATED, -15)
    return c.compress(data) + c.flush()


def original_compressed(zin, info):
    try:
        fp = zin.fp
        fp.seek(info.header_offset)
        header = fp.read(30)
        if len(header) != 30:
            return None
        name_len, extra_len = struct.unpack("<HH", header[26:30])
        fp.seek(info.header_offset + 30 + name_len + extra_len)
        raw = fp.read(info.compress_size)
        return raw if len(raw) == info.compress_size else None
    except Exception:
        return None


CACHE_VERSION = b"1"


def cache_root():
    root = os.environ.get("ZOPFLI_CACHE_DIR")
    if not root:
        root = os.path.join(tempfile.gettempdir(), "biliclassic-zopfli-cache")
    return root


def cache_path(kind, key):
    return os.path.join(cache_root(), kind, key[:2], key[2:] + ".bin")


def cache_read(kind, key):
    try:
        with open(cache_path(kind, key), "rb") as f:
            return f.read()
    except Exception:
        return None


def cache_write(kind, key, data):
    path = cache_path(kind, key)
    try:
        os.makedirs(os.path.dirname(path), exist_ok=True)
        fd, tmp = tempfile.mkstemp(prefix=".tmp-", dir=os.path.dirname(path))
        try:
            with os.fdopen(fd, "wb") as f:
                f.write(data)
            os.replace(tmp, path)
        finally:
            try:
                if os.path.exists(tmp):
                    os.remove(tmp)
            except Exception:
                pass
    except Exception:
        pass


def cached_png(data):
    key = hashlib.sha256(CACHE_VERSION + b"png\0" + data).hexdigest()
    hit = cache_read("png", key)
    if hit is not None:
        return hit
    out = optimize_png(data)
    cache_write("png", key, out)
    return out


def cached_zopfli(data):
    key = hashlib.sha256(CACHE_VERSION + b"deflate\0" + data).hexdigest()
    hit = cache_read("deflate", key)
    if hit is not None:
        return hit
    packed = zopfli_zlib.compress(data, numiterations=100)
    raw = packed[2:-4]
    cache_write("deflate", key, raw)
    return raw


def process_entry(task):
    filename, original, original_comp, compress_type, compress_size = task
    data = original
    if filename.lower().endswith(".png"):
        data = cached_png(data)
    png_changed = data != original
    method = compress_type
    comp = data
    compress_it = filename != "resources.arsc" and (
        method == 8 or target(filename) or png_changed)
    if png_changed and len(data) > 64:
        raw = cached_zopfli(data)
        if len(raw) < compress_size:
            method = 8
            comp = raw
        else:
            data = original
            method = compress_type
            comp = original_comp
            if comp is None:
                comp = deflate(data)
    elif compress_it and len(data) > 64:
        raw = cached_zopfli(data)
        if len(raw) < compress_size or method == 0:
            method = 8
            comp = raw
        else:
            comp = original_comp
            if comp is None:
                comp = raw
    elif method == 8:
        comp = original_comp
        if comp is None:
            comp = deflate(data)
    return method, comp, data


def process_entries(tasks, workers):
    """Run independent entry compressors without ProcessPoolExecutor's Windows queue."""
    if workers <= 1 or len(tasks) <= 1:
        results = []
        start = time.monotonic()
        for index, task in enumerate(tasks, 1):
            entry_start = time.monotonic()
            result = process_entry(task)
            results.append(result)
            print("zopfli: [%d/%d] %s %.1fs elapsed %.1fs" % (
                index, len(tasks), task[0], time.monotonic() - entry_start,
                time.monotonic() - start), flush=True)
        return results

    results = [None] * len(tasks)
    start = time.monotonic()
    with tempfile.TemporaryDirectory(prefix="biliclassic-zopfli-") as work:
        active = {}
        next_index = 0
        completed = 0

        def launch(index):
            input_path = os.path.join(work, "%06d.in" % index)
            output_path = os.path.join(work, "%06d.out" % index)
            with open(input_path, "wb") as stream:
                pickle.dump(tasks[index], stream, protocol=4)
            proc = subprocess.Popen(
                [sys.executable, os.path.abspath(__file__), "--worker", input_path, output_path],
                stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL,
                stderr=subprocess.PIPE,
            )
            active[proc] = (index, output_path, time.monotonic())

        while next_index < len(tasks) and len(active) < workers:
            launch(next_index)
            next_index += 1

        try:
            while active:
                finished = [proc for proc in active if proc.poll() is not None]
                if not finished:
                    time.sleep(0.1)
                    continue
                for proc in finished:
                    index, output_path, entry_start = active.pop(proc)
                    stderr = proc.communicate()[1]
                    if proc.returncode:
                        raise RuntimeError("Zopfli worker failed for %s: %s" % (
                            tasks[index][0], stderr.decode(errors="replace")))
                    with open(output_path, "rb") as stream:
                        results[index] = pickle.load(stream)
                    completed += 1
                    print("zopfli: [%d/%d] %s %.1fs elapsed %.1fs" % (
                        completed, len(tasks), tasks[index][0],
                        time.monotonic() - entry_start, time.monotonic() - start), flush=True)
                    if next_index < len(tasks):
                        launch(next_index)
                        next_index += 1
        except Exception:
            for proc in active:
                if proc.poll() is None:
                    proc.terminate()
            for proc in active:
                try:
                    proc.wait(timeout=5)
                except Exception:
                    pass
            raise
    return results


def write_archive(src, dst, resource_table_only=False):
    records = []
    with zipfile.ZipFile(src, "r") as zin:
        for info in zin.infolist():
            if info.filename.startswith("META-INF/") and (
                info.filename.endswith((".SF", ".RSA", ".DSA"))
                or info.filename == "META-INF/MANIFEST.MF"
            ):
                continue
            original = zin.read(info.filename)
            original_comp = original_compressed(zin, info)
            records.append((info, original, original_comp))

    tasks = [
        (info.filename, original, original_comp,
         info.compress_type, info.compress_size)
        for info, original, original_comp in records
    ]
    try:
        workers = int(os.environ.get("ZOPFLI_WORKERS", "0"))
    except Exception:
        workers = 0
    if workers <= 0:
        workers = min(os.cpu_count() or 1, 8)
    if resource_table_only:
        # A size experiment on an already packed APK: preserve other deflate
        # streams, including PNG and DEX contents. The output must be re-signed.
        if not any(task[0] == "resources.arsc" for task in tasks):
            raise ValueError("APK has no resources.arsc")
        results = []
        for name, data, original_comp, method, size in tasks:
            if original_comp is None or method not in (0, 8):
                raise ValueError("Cannot preserve ZIP entry: " + name)
            if name == "resources.arsc":
                raw = cached_zopfli(data)
                if len(raw) < size:
                    method, original_comp = 8, raw
            results.append((method, original_comp, data))
    else:
        results = process_entries(tasks, workers)

    entries = [
        (info, method, comp, data)
        for (info, _, _), (method, comp, data) in zip(records, results)
    ]

    total_before = 0
    total_after = 0
    with open(dst, "wb") as out:
        central = []
        offset = 0
        for info, method, comp, data in entries:
            name = info.filename.encode("utf-8")
            flags = 0x800 if any(c > 127 for c in name) else 0
            crc = zlib.crc32(data) & 0xFFFFFFFF
            header = struct.pack(
                "<IHHHHHIIIHH",
                0x04034B50,
                20,
                flags,
                method,
                0,
                0,
                crc,
                len(comp),
                len(data),
                len(name),
                0,
            )
            out.write(header)
            out.write(name)
            out.write(comp)
            total_before += len(data)
            total_after += len(comp)
            central.append(
                struct.pack(
                    "<IHHHHHHIIIHHHHHII",
                    0x02014B50,
                    20,
                    20,
                    flags,
                    method,
                    0,
                    0,
                    crc,
                    len(comp),
                    len(data),
                    len(name),
                    0,
                    0,
                    0,
                    0,
                    info.external_attr,
                    offset,
                )
                + name
            )
            offset += len(header) + len(name) + len(comp)
        central_start = offset
        for item in central:
            out.write(item)
        central_size = out.tell() - central_start
        out.write(
            struct.pack(
                "<IHHHHIIH",
                0x06054B50,
                0,
                0,
                len(entries),
                len(entries),
                central_size,
                central_start,
                0,
            )
        )
    print("zopfli: %s -> %s (%d -> %d bytes compressed data)" % (
        src, dst, total_before, total_after))


def main():
    if len(sys.argv) == 4 and sys.argv[1] == "--worker":
        with open(sys.argv[2], "rb") as stream:
            task = pickle.load(stream)
        result = process_entry(task)
        with open(sys.argv[3], "wb") as stream:
            pickle.dump(result, stream, protocol=4)
        return
    parser = argparse.ArgumentParser()
    parser.add_argument("--input", required=True)
    parser.add_argument("--output", required=True)
    parser.add_argument("--compress-resource-table-only", action="store_true",
                        help="trial: compress resources.arsc, retaining all other entry streams")
    args = parser.parse_args()
    if not os.path.isfile(args.input):
        raise SystemExit("input APK not found: " + args.input)
    write_archive(args.input, args.output, args.compress_resource_table_only)


if __name__ == "__main__":
    main()
