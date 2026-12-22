"""Offline Tesseract OCR and visual matching in the active POCO compute environment."""
import csv
from functools import lru_cache
import io
import re
import shutil
import subprocess
import time
import unicodedata

import local_vision as lv
import ui_agent as u

BASE = u.BASE


@lru_cache(maxsize=1)
def language_sources():
    """Prefer the installed POCO language data. Fall back to system packs as a group."""
    root = BASE / "native-tessdata"
    local = {p.stem for p in root.glob("*.traineddata") if p.is_file()}
    system = set()
    if shutil.which("tesseract"):
        try:
            p = subprocess.run(["tesseract", "--list-langs"], capture_output=True, text=True, timeout=5)
            if p.returncode == 0:
                system.update(x.strip() for x in p.stdout.splitlines()[1:] if x.strip())
        except (OSError, subprocess.TimeoutExpired):
            pass
    return local, system


def language_args(lang):
    if not isinstance(lang, str) or not re.fullmatch(r"[\w-]+(?:\+[\w-]+)*", lang):
        raise ValueError("Invalid OCR language")
    local, system = language_sources()
    requested = set(lang.split("+"))
    if requested <= local:
        return ["--tessdata-dir", str(BASE / "native-tessdata"), "-l", lang]
    if requested <= system:
        return ["-l", lang]
    raise RuntimeError("Requested OCR languages are unavailable together")


def recognize(raw, lang, psm, timeout, *, tsv):
    args = ["tesseract", "stdin", "stdout", *language_args(lang), "--psm", str(psm)]
    if tsv:
        args.extend(["-c", "tessedit_create_tsv=1"])
    p = subprocess.run(args, input=raw, capture_output=True, timeout=timeout)
    if p.returncode:
        raise RuntimeError("Tesseract OCR failed")
    return p.stdout.decode("utf-8", errors="replace")


def words(data, include_line):
    from autonomous_runtime import owner_count
    cap = owner_count("MAX_OCR_WORDS")
    rows = csv.DictReader(io.StringIO(data), delimiter="\t", quoting=csv.QUOTE_NONE)
    if not {"text", "conf", "left", "top", "width", "height"}.issubset(rows.fieldnames or []):
        raise RuntimeError("Incomplete OCR result")
    result = []
    for row in rows:
        try:
            text = (row.get("text") or "").strip()
            score = float(row["conf"])
            x, y, w, h = (int(row[k]) for k in ("left", "top", "width", "height"))
            if not text or not 0 <= score <= 100 or min(x, y) < 0 or min(w, h) < 1:
                continue
            item = {"text": text, "confidence": round(score, 1), "bounds": [x, y, x+w, y+h]}
            if include_line:
                item["line"] = [int(row[k]) for k in ("page_num", "block_num", "par_num", "line_num")]
                item["position"] = int(row["word_num"])
        except (TypeError, ValueError, KeyError):
            continue
        result.append(item)
        if cap is not None and len(result) > cap:
            raise RuntimeError("Owner OCR output budget exceeded")
    return result


def ocr(raw, lang="eng", *, include_line=False, max_bytes=None, timeout=15):
    if max_bytes is not None and len(raw) > max_bytes:
        raise ValueError("Image byte budget exceeded")
    width, height = lv.image_dimensions(raw)
    start = time.monotonic()
    data = recognize(raw, lang, 11, timeout, tsv=True)
    return {"status": "PASS", "operation": "ocr", "words": words(data, include_line),
            "backend": "tesseract", "language": lang, "width": width, "height": height,
            "elapsed_ms": round((time.monotonic()-start)*1000)}


def region_ocr(raw, roi=(0, 0, 1, 1), *, lang="eng", psm=7, scale=1, timeout=12, tsv=False):
    """Read a normalized crop. Accept decoded RGB to avoid decoding the same frame per cell."""
    image = raw if isinstance(raw, tuple) else lv.decode(raw, scale)
    w, h, pixels = lv.crop_rgb(image, roi)
    text = recognize(f"P6\n{w} {h}\n255\n".encode() + pixels, lang, psm, timeout, tsv=tsv)
    return (text if tsv else text.strip()), w, h


def lines(items):
    groups = {}
    for item in items:
        groups.setdefault(tuple(item["line"]), []).append(item)
    for group in groups.values():
        group.sort(key=lambda w: w["position"])
        boxes = [w["bounds"] for w in group]
        yield (" ".join(w["text"] for w in group),
               [min(b[0] for b in boxes), min(b[1] for b in boxes),
                max(b[2] for b in boxes), max(b[3] for b in boxes)],
               min(w["confidence"] for w in group))


def region_labels(raw, roi=(0, 0, 1, 1), *, lang="eng", scale=2, timeout=12, anchor="center"):
    data, w, h = region_ocr(raw, roi, lang=lang, psm=11, scale=scale, timeout=timeout, tsv=True)
    labels = []
    for text, (l, t, r, b), _ in lines(words(data, True)):
        x = roi[0] + (l+r)/2/w * (roi[2]-roi[0])
        y = roi[1] + (t if anchor == "top" else (t+b)/2)/h * (roi[3]-roi[1])
        labels.append((text, x, y))
    return labels


def label_key(text):
    value = unicodedata.normalize("NFKD", str(text).casefold().replace("đ", "d"))
    return "".join(c for c in value if c.isalnum())


def locate_region_label(raw, name, roi=(0, 0, 1, 1), *, contains=False, normalizer=label_key, **kwargs):
    key = normalizer(name)
    if not key:
        return None
    hits = [(x, y) for t, x, y in region_labels(raw, roi, **kwargs)
            if (key in normalizer(t) if contains else key == normalizer(t))]
    return hits[0] if len(hits) == 1 else None


def locate_cell_label(raw, name, cells, *, normalizer=label_key, **kwargs):
    key = normalizer(name)
    if not key:
        return None
    image = raw if isinstance(raw, tuple) else lv.decode(raw, kwargs.pop("scale", 1))
    found = None
    for roi, point in cells:
        if normalizer(region_ocr(image, roi, **kwargs)[0]) == key:
            if found is not None and found != point:
                return None
            found = point
    return found


def match(reference, raw, roi, width, height):
    start = time.monotonic()
    a, b = lv.decode(reference), lv.decode(raw)
    if a[:2]!=b[:2]:
        return {"match_status":"GEOMETRY_CHANGED","backend":"local_pixels"}
    result = lv.match_template(b, lv.crop_rgb(a, roi), min_score=1-12/255)
    if not result["matched"]:
        return {"match_status": result["status"], "backend": "local_pixels"}
    w, h = b[:2]
    x0, y0, x1, y1 = result["bounds"]
    return {"match_status": "MATCH", "score": result["score"],
            "bounds": [round(x0*width/w),round(y0*height/h),round(x1*width/w),round(y1*height/h)],
            "backend": "local_pixels", "elapsed_ms": round((time.monotonic()-start)*1000)}
