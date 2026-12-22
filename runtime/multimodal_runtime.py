"""Correlate offline OCR with current accessibility evidence on the same display."""
import time
import unicodedata

import native_vision as vision
import local_vision as pixels


def normalized(s):
    return " ".join(unicodedata.normalize("NFC", str(s)).casefold().split())


def intersect(a, b):
    return max(0, min(a[2], b[2])-max(a[0], b[0])) * max(0, min(a[3], b[3])-max(a[1], b[1]))


def align(f, receipt, *, offset=(0, 0)):
    """Associate only spatially unique, text-equivalent lines, including repeated labels."""
    words = receipt.get("words", [])
    candidates = [(x["text"], x["bounds"], x["confidence"]) for x in words]
    if all("line" in word and "position" in word for word in words):
        candidates.extend(vision.lines(words))
    nodes = {}
    for node in f.get("nodes", ()):
        if node.get("editable") or not node.get("bounds"):
            continue
        for label in {normalized(node.get(k) or "") for k in ("text", "description")
                      if node.get(k+"_complete", True)} - {""}:
            nodes.setdefault(label, []).append(node)
    pairs = {}
    for label, box, confidence in candidates:
        b = [value + offset[i % 2] for i, value in enumerate(box)]
        area = (b[2]-b[0]) * (b[3]-b[1])
        if area <= 0:
            continue
        matches = [n for n in nodes.get(normalized(label), ()) if intersect(b, n["bounds"]) / area >= .7]
        if len(matches) != 1:
            continue
        node = matches[0]
        pairs[node["id"]] = {"node": node["id"], "bounds": b, "confidence": confidence}
    return list(pairs.values())


def perceive(display, call, *, language="eng+vie", region=(0, 0, 1, 1)):
    """Reobserve before accepting the mapping. Never dispatch from stale text or a stored image."""
    start = time.monotonic()
    params = {"package": display.package, "display_id": display.did, "include_text": True}
    def read():
        f = call("observe", params)
        g = f.get("geometry", {})
        if (f.get("package") != display.package or g.get("display_id") != display.did or
                not f.get("snapshot") or f.get("window") is None or
                not g.get("window_bounds_verified")):
            raise RuntimeError("Perception scope unavailable")
        return f
    first = read()
    _, png = display.capture()
    size = pixels.image_dimensions(png)
    if list(size) != first["geometry"].get("display_size"):
        raise RuntimeError("Screen geometry changed")
    image = pixels.decode(png, 1)
    text, _, _ = vision.region_ocr(image, region, lang=language, psm=11, tsv=True)
    words = vision.words(text, include_line=True)
    offset = int(region[0]*size[0]), int(region[1]*size[1])
    initial = align(first, {"words": words}, offset=offset)
    latest = read()
    if latest.get("window") != first.get("window") or latest["geometry"] != first["geometry"]:
        raise RuntimeError("Window changed during recognition")
    # Accessibility node IDs are private to one observation. Match a new
    # snapshot by equivalent bounds and semantic labels, then return its IDs.
    def identity(frame, pair):
        node = next(n for n in frame["nodes"] if n["id"] == pair["node"])
        return tuple(pair["bounds"]), tuple(node["bounds"]), node.get("view_id"), node.get("text"), node.get("description")
    seen = {identity(first, pair) for pair in initial}
    current = align(latest, {"words": words}, offset=offset)
    matched = [pair for pair in current if identity(latest, pair) in seen]
    return {"display_id": display.did, "package": display.package, "size": list(size),
            "region": region, "language": language, "snapshot": latest.get("snapshot"),
            "ocr_words": len(words), "nodes": len(latest["nodes"]), "anchors": matched,
            "backend": "accessibility+tesseract", "read_only": True, "stored_frames": 0,
            "elapsed_ms": round((time.monotonic()-start)*1000)}
