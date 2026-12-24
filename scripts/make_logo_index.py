#!/usr/bin/env python3
"""Builds app/src/main/assets/tvlogos-index.tsv from a checkout of github.com/tv-logo/tv-logos.

Each line: country<TAB>key<TAB>path<TAB>plain
  country  top folder under countries/ (united-kingdom, germany, international…)
  key      channel name as Halo compares it (lower-case letters and digits only)
  path     file path under countries/ (the app adds the raw.githubusercontent.com prefix)
  plain    1 = the main logo, 0 = a variant (HD, light, icon…) that only fills gaps

Usage: python3 scripts/make_logo_index.py /path/to/tv-logos > app/src/main/assets/tvlogos-index.tsv
(list files without downloading images: git clone --filter=blob:none --no-checkout --depth 1)
"""
import collections, re, subprocess, sys

repo = sys.argv[1]
files = subprocess.run(["git", "-C", repo, "ls-tree", "-r", "--name-only", "HEAD"], capture_output=True, text=True, check=True).stdout.split("\n")
files = [f[len("countries/"):] for f in files if f.startswith("countries/") and f.endswith(".png")]
# Watermark-style "screen bugs" aren't logos for a list.
files = [f for f in files if "/screen-bug/" not in f]

VARIANT = {"hz", "light", "white", "icon", "square", "logo", "default", "dark", "alt", "vertical", "hd", "uhd", "4k", "color", "colour", "mono", "black", "flat", "old", "new"}

# The country/region code each folder's files end with ("-uk", "-de", "-int"): the commonest last word.
by_folder = collections.defaultdict(collections.Counter)
for f in files:
    folder = f.rsplit("/", 1)[0]
    by_folder[folder][f.rsplit("/", 1)[1][:-4].split("-")[-1]] += 1
suffix = {folder: c.most_common(1)[0][0] for folder, c in by_folder.items()}

seen = set()
for f in sorted(files):
    folder, name = f.rsplit("/", 1)
    country = f.split("/", 1)[0]
    parts = name[:-4].split("-")
    if len(parts) > 1 and parts[-1] == suffix[folder]:
        parts = parts[:-1]
    clean = [p for p in parts if p not in VARIANT and not re.fullmatch(r"\d{4}", p)]
    if not clean:
        continue
    plain = 1 if len(clean) == len(parts) and not any(x in "/" + folder + "/" for x in ("/hd/", "/old/")) else 0
    key = re.sub(r"[^a-z0-9]", "", "".join(clean).lower())
    if not key or (country, key, plain) in seen:
        continue
    seen.add((country, key, plain))
    print(f"{country}\t{key}\t{f}\t{plain}")
