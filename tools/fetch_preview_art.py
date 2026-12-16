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
import urllib.parse
import urllib.request

API = "https://commons.wikimedia.org/w/api.php"
UA = "GlassTV-screenshot-tests/1.0 (https://github.com/brandonscott1/iptv-player; personal project)"

FILMS = {
    "sintel": "Sintel",
    "bbb": "Big Buck Bunny",
    "ed": "Elephants Dream",
    "cosmos": "Cosmos Laundromat",
    "spring": "Spring Blender open movie",
    "agent327": "Agent 327 Operation Barbershop",
    "caminandes": "Caminandes",
    "sprite": "Sprite Fright",
    "coffee": "Coffee Run Blender",
    "charge": "Charge Blender open movie",
}

# Skip software screenshots, logos and photos of people/events.
BANNED = re.compile(
    r"logo|icon|interface|editor|\bui\b|gui|window|desktop|kde|gnome|vlc|player|youtube|opencast|kdenlive|"
    r"firefox|linux|ubuntu|website|web |photo|foto|premiere|team|crew|roosendaal|conference|festival|"
    r"presentation|speech|portrait of|award|booth|stand|diagram|map|chart|wikipedia|commons|blender[ _-]?2\.|"
    r"blender[ _-]?[34]\.|splash|screencast|tutorial|render ?farm|\.svg|\.gif|\.tif",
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
    req = urllib.request.Request(API + "?" + urllib.parse.urlencode(params), headers={"User-Agent": UA})
    with urllib.request.urlopen(req, timeout=40) as r:
        data = json.load(r)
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


def download(url, path):
    req = urllib.request.Request(url, headers={"User-Agent": UA})
    with urllib.request.urlopen(req, timeout=60) as r, open(path, "wb") as f:
        f.write(r.read())


def main():
    out_dir = sys.argv[1]
    os.makedirs(out_dir, exist_ok=True)
    manifest = {}
    credits = []
    for slot, name in FILMS.items():
        try:
            results = search(name)
            posters = search(name + " poster", 20)
        except Exception as e:  # network trouble: tests fall back to bundled art
            print(f"[{slot}] search failed: {e}")
            continue
        stills = [r for r in results if r["w"] >= 1000 and 1.4 <= r["w"] / max(r["h"], 1) <= 2.7]
        portrait = [r for r in posters + results if r["h"] >= 800 and r["w"] / max(r["h"], 1) <= 0.8]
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
