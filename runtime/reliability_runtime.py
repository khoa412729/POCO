"""Read current text and stream verified, explicitly selected files."""
import hashlib
import os
from pathlib import Path
import stat

import autonomous_runtime as ar


def visible_text(f, selector):
    hits = [n for n in f["nodes"] if selector(n)]
    if len(hits) != 1:
        raise RuntimeError("Text target absent or ambiguous")
    t = hits[0].get("text")
    cap = ar.owner_count("MAX_VISIBLE_TEXT_CHARS")
    if not isinstance(t, str) or not t.strip() or (cap is not None and len(t) > cap):
        raise RuntimeError("No verified visible text or owner budget exceeded")
    return t


def downloads_root():
    """Android Terminal shares Downloads through virtiofs. A desktop may set its actual mount."""
    override = os.environ.get("POCO_DOWNLOADS")
    if override:
        return Path(override).expanduser().resolve(strict=True)
    for path in (Path("/mnt/shared"), Path("/sdcard/Download")):
        if path.is_dir():
            return path.resolve()
    raise RuntimeError("Downloads mount unavailable")


def find_local_file(directory, name):
    if not isinstance(name, str) or not name:
        raise ValueError("Expected a file path relative to the selected directory")
    path = Path(directory).resolve(strict=True) / name
    try:
        if stat.S_ISREG(path.lstat().st_mode):
            return path
    except FileNotFoundError:
        pass
    raise RuntimeError("Regular file unavailable")


def _identity(st):
    return st.st_dev, st.st_ino, st.st_size, st.st_mtime_ns, st.st_ctime_ns


def _read(path, limit, sink=None):
    fd = os.open(path, os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK)
    with os.fdopen(fd, "rb") as fp:
        st = os.fstat(fd)
        if not stat.S_ISREG(st.st_mode) or (limit is not None and st.st_size > limit):
            raise RuntimeError("Unsupported file or owner size budget exceeded")
        h = hashlib.sha256()
        size = 0
        for chunk in iter(lambda: fp.read(1024 * 1024), b""):
            size += len(chunk)
            if size > st.st_size:
                raise RuntimeError("File grew during read")
            h.update(chunk)
            if sink is not None:
                sink.write(chunk)
        after = _identity(os.fstat(fd))
        if size != st.st_size or after != _identity(os.lstat(path)):
            raise RuntimeError("File changed during read")
        return _identity(st), after, h.hexdigest()


def hash_local_file(path, limit=None, *, sink=None):
    """Check descriptor and pathname together. Account for a ctime-only virtiofs refresh."""
    before, after, digest = _read(path, limit, sink)
    if before != after:
        if before[:-1] != after[:-1] or _read(path, limit) != (after, after, digest):
            raise RuntimeError("File changed during verification")
    return digest


def bounded_bytes(path, limit=None):
    import io
    data = io.BytesIO()
    hash_local_file(path, limit, sink=data)
    return data.getvalue()


def publish_verified(source, target, digest, size):
    """Exclusive publication also works on virtiofs, where hard links may be unavailable."""
    target = Path(target)
    with target.open("xb") as out:
        created = os.fstat(out.fileno())
        try:
            if hash_local_file(source, sink=out) != digest or out.tell() != size:
                raise RuntimeError("Source changed during copy")
            out.flush()
            os.fsync(out.fileno())
            if hash_local_file(target) != digest:
                raise RuntimeError("Published file digest mismatch")
        except BaseException:
            try:
                if os.path.samestat(created, target.lstat()):
                    target.unlink()
            except FileNotFoundError:
                pass
            raise


def image_read(path, lang="eng"):
    import native_vision as nv
    import local_vision as lv
    raw = bounded_bytes(path, ar.owner_count("MAX_LOCAL_IMAGE_BYTES"))
    width, height = lv.image_dimensions(raw)
    limit = ar.owner_count("MAX_LOCAL_IMAGE_PIXELS")
    if limit is not None and width * height > limit:
        raise RuntimeError("Owner local image pixel budget exceeded")
    result = nv.ocr(raw, lang, timeout=ar.owner_duration("LOCAL_OCR_SECONDS", 30))
    return {k: result[k] for k in ("width", "height", "words", "language", "backend")}


def text_read(path):
    try:
        text = bounded_bytes(path, ar.owner_count("MAX_TEXT_BYTES")).decode("utf-8-sig")
    except UnicodeError:
        raise RuntimeError("Not UTF-8 text") from None
    cap = ar.owner_count("MAX_TEXT_CHARS")
    if "\x00" in text or (cap is not None and len(text) > cap):
        raise RuntimeError("Invalid text or owner output budget exceeded")
    return text
