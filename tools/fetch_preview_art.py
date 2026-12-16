#!/usr/bin/env python3
"""
Downloads real, openly licensed film artwork for the screenshot tests.

Source: Wikimedia Commons, Blender Foundation / Blender Studio open movies
(Creative Commons Attribution). These are real cinematic stills and posters,
with no photos of real people, so the screenshots look like a real library.

Usage: fetch_preview_art.py <output dir>
Writes <slot>_1.jpg, <slot>_2.jpg, <slot>_poster.jpg, manifest.json and ATTRIBUTION.md.
"""
import json
import os
import re
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

API = "https://commons.wikimedia.org/w/api.php"
UA = "GlassTV-screenshot-tests/1.0 (https://github.com/brandonscott1/iptv-player; personal project)"

FILMS = {
    "sintel": ["Sintel"],
    "bbb": ["Big Buck Bunny screenshot", "Big Buck Bunny", "Big.Buck.Bunny"],
    "ed": ["Elephants Dream screenshot", "Elephants Dream"],
    "cosmos": ["Cosmos Laundromat screenshot", "Cosmos Laundromat", "Gooseberry Blender"],
    "spring": ["Spring 2019 Blender Animation Studio", "Spring Blender open movie", "Spring short film Blender"],
    "agent327": ["Agent 327 Operation Barbershop", "Agent 327 Blender"],
    "caminandes": ["Caminandes Llamigos", "Caminandes"],
    "sprite": ["Sprite Fright", "Sprite Fright Blender"],
    "coffee": ["Coffee Run Blender"],
    "charge": ["Charge Blender Studio 2022", "Charge Blender open movie"],
}

# Each image must name its film (stops e.g. a Manet painting called "Spring" matching).
MUST = {
    "sintel": r"sintel|durian",
    "bbb": r"bunny|\bbbb\b|peach",
    "ed": r"elephants",
    "cosmos": r"cosmos|gooseberry",
    "spring": r"spring ?open ?movie|open movie.*spring|spring.*(blender|open movie|2019)",
    "agent327": r"agent ?327|barbershop",
    "caminandes": r"caminandes|llam",
    "sprite": r"sprite ?fright",
    "coffee": r"coffee ?run",
    "charge": r"charge.*(blender|movie|poster|still|screenshot)|blender.*charge",
}

# Prefer real frames over anything else.
GOOD = re.compile(r"still|scene|frame|wallpaper|screenshot|final|shot", re.IGNORECASE)

# Skip software screenshots, logos and photos of people/events.
BANNED = re.compile(
    r"logo|icon|interface|editor|\bui\b|gui|window|desktop|kde|gnome|vlc|player|youtube|opencast|kdenlive|"
    r"firefox|linux|ubuntu|website|web |photo|foto|premiere|team|crew|roosendaal|conference|festival|"
    r"presentation|speech|portrait of|award|booth|stand|diagram|map|chart|wikipedia|commons|blender[ _-]?2\.|"
    r"blender[ _-]?[34]\.|splash|screencast|tutorial|render ?farm|\.svg|\.gif|\.tif|"
    r"img[p_ ]?\d|\bdscn?\d|\bp\d{6,}|_mg_|\bpict\d|cover thumbnail|title card|credits|"
    r"popcorn|blu-?ray|blender open movie - |screenshot blender|blender screenshot|graph|plotbitrate|bitrate|\bmpv\b|playing|dvd|box ?set|concept|sketch|turnaround|model ?sheet|\bwip\b|storyboard",
    re.IGNORECASE,
)


def strip_html(s):
    return re.sub(r"<[^>]+>", "", s or "").strip()


def search(query, limit=40):
    params = {
        "action": "query", "format": "json", "generator": "search",
        "gsrnamespace": "6", "gsrsearch": f"{query} filetype:bitmap", "gsrlimit": str(limit),
        "prop": "imageinfo", "iiprop": "url|size|mime|extmetadata", "iiurlwidth": "1600",
    }
    data = json.loads(get(API + "?" + urllib.parse.urlencode(params)))
    pages = sorted(data.get("query", {}).get("pages", {}).values(), key=lambda p: p.get("index", 0))
    out = []
    for p in pages:
        info = (p.get("imageinfo") or [{}])[0]
        if info.get("mime") not in ("image/jpeg", "image/png"):
            continue
        title = p.get("title", "")
        if BANNED.search(title):
            continue
        meta = info.get("extmetadata", {})
        licence = strip_html(meta.get("LicenseShortName", {}).get("value", ""))
        if not (licence.upper().startswith("CC") or "public domain" in licence.lower()):
            continue
        out.append({
            "title": title,
            "w": info.get("width", 0),
            "h": info.get("height", 0),
            "url": info.get("thumburl") or info.get("url"),
            "page": info.get("descriptionurl", ""),
            "licence": licence,
            "artist": strip_html(meta.get("Artist", {}).get("value", "")) or "Blender Foundation",
        })
    return out


def get(url):
    """GET with polite pacing and retries (Wikimedia rate-limits bursts)."""
    for attempt in range(5):
        time.sleep(1.0 + attempt * 4)
        try:
            req = urllib.request.Request(url, headers={"User-Agent": UA})
            with urllib.request.urlopen(req, timeout=60) as r:
                return r.read()
        except urllib.error.HTTPError as e:
            if e.code not in (429, 500, 502, 503, 504):
                raise
            print(f"  HTTP {e.code}, retrying")
    raise RuntimeError("gave up after retries: " + url)


def download(url, path):
    data = get(url)
    with open(path, "wb") as f:
        f.write(data)


def main():
    out_dir = sys.argv[1]
    os.makedirs(out_dir, exist_ok=True)
    manifest = {}
    credits = []
    for slot, queries in FILMS.items():
        results, posters, seen = [], [], set()
        for q in queries:
            try:
                for r in search(q):
                    if r["title"] not in seen:
                        seen.add(r["title"]); results.append(r)
                for r in search(q + " poster", 20):
                    if r["title"] not in seen:
                        seen.add(r["title"]); posters.append(r)
            except Exception as e:  # network trouble: tests fall back to bundled art
                print(f"[{slot}] search '{q}' failed: {e}")
        must = re.compile(MUST[slot], re.IGNORECASE)
        results = [r for r in results if must.search(r["title"])]
        posters = [r for r in posters + results if must.search(r["title"]) and "poster" in r["title"].lower()]
        stills = [r for r in results if r["w"] >= 900 and 1.3 <= r["w"] / max(r["h"], 1) <= 2.8]
        stills.sort(key=lambda r: 0 if GOOD.search(r["title"]) else 1)
        portrait = [r for r in posters if r["h"] >= 700 and r["w"] / max(r["h"], 1) <= 0.8]
        picks = [(f"{slot}_{i + 1}", r) for i, r in enumerate(stills[:2])]
        if portrait:
            picks.append((f"{slot}_poster", portrait[0]))
        for key, r in picks:
            path = os.path.join(out_dir, key + ".jpg")
            try:
                download(r["url"], path)
            except Exception as e:
                print(f"[{key}] download failed: {e}")
                continue
            manifest[key] = r["title"]
            credits.append(f"- `{key}`: [{r['title']}]({r['page']}) by {r['artist']}, {r['licence']}")
            print(f"[{key}] {r['title']} ({r['w']}x{r['h']}, {r['licence']})")
    with open(os.path.join(out_dir, "manifest.json"), "w") as f:
        json.dump(manifest, f, indent=1)
    with open(os.path.join(out_dir, "ATTRIBUTION.md"), "w") as f:
        f.write("# Artwork used in screenshot tests\n\nBlender Foundation open movies via Wikimedia Commons.\n\n")
        f.write("\n".join(credits) + "\n")
    print(f"{len(manifest)} images")


if __name__ == "__main__":
    main()
