"""One-off: does the subtitle service answer Halo's own request, and are the files usable? Prints no key, token or dialogue."""
import collections, json, os, re, time, urllib.error, urllib.parse, urllib.request
KEY = os.environ.get("WYZIE_API_KEY", "").strip()
print("key:", f"present ({len(KEY)} characters)" if KEY else "MISSING")
def hide(s): return re.sub(r"(key|tok|tk)=[^&\s\"]+", r"\1=***", s).replace(KEY, "***") if KEY else s
def get(url):
    try:
        with urllib.request.urlopen(urllib.request.Request(url, headers={"User-Agent": "Halo/1.0"}), timeout=60) as r:
            return r.status, {k.lower(): v for k, v in r.headers.items()}, r.read()
    except urllib.error.HTTPError as e:
        return e.code, {k.lower(): v for k, v in e.headers.items()}, e.read()
    except Exception as e:
        return 0, {}, repr(e).encode()
T = re.compile(r"(\d{1,2}):(\d{2}):(\d{2})[,.:](\d{1,3})\s*-->\s*(\d{1,2}):(\d{2}):(\d{2})[,.:](\d{1,3})")
def ms(g): return (int(g[0]) * 60 + int(g[1])) * 60 + int(g[2])
def clock(s): return f"{s//3600}:{s%3600//60:02d}:{s%60:02d}"
FORCED = re.compile(r"(?i)\b(forced|foreign[ ._-]?parts?)\b")
os.makedirs("/tmp/subs", exist_ok=True)
for name, q in [("01 The Martian", "id=tt3659388"), ("02 Oppenheimer", "id=tt15398776"), ("03 Barbie", "id=tt1517268"), ("04 Dune 2", "id=tt15239678"), ("05 Wicked", "id=tt1262426"),
                ("06 Breaking Bad 1x01", "id=tt0903747&season=1&episode=1"), ("07 The Office 2x05", "id=tt0386676&season=2&episode=5"), ("08 Slow Horses 4x01", "id=tt5875444&season=4&episode=1"),
                ("09 The Bear 1x07", "id=tt14452776&season=1&episode=7"), ("10 Peaky Blinders 1x01", "id=tt2442560&season=1&episode=1"), ("11 Adolescence 1x01", "id=tt31806037&season=1&episode=1")]:
    t = time.time()
    st, h, body = get(f"https://sub.wyzie.io/search?{q}&language=en&format=srt&source=all&machine=exclude&key={urllib.parse.quote(KEY)}")
    print(f"\n== {name}: HTTP {st} in {time.time()-t:.1f}s", {k: v for k, v in h.items() if "wyzie" in k or "ratelimit" in k or k == "retry-after"})
    if st != 200: print("  ", hide(body.decode("utf8", "replace"))[:400]); continue
    a = json.loads(body); a = a if isinstance(a, list) else []
    c = lambda f: dict(collections.Counter(str(f(o)) for o in a).most_common(8))
    if False: print("  results", len(a), "| language", c(lambda o: o.get("language")), "| format", c(lambda o: o.get("format")), "| source", c(lambda o: o.get("source")))
    if False: print("  ai", c(lambda o: o.get("ai")), "| machine", c(lambda o: o.get("machine")), "| HI", c(lambda o: o.get("isHearingImpaired")), "| fields", sorted({k for o in a for k in o}))
    rel = lambda o: o.get("release") or o.get("fileName") or ""
    a.sort(key=lambda o: (bool(FORCED.search(rel(o))), bool(o.get("isHearingImpaired")), -(o.get("downloadCount") or 0)))
    pool = [o for o in a if not FORCED.search(rel(o)) and not o.get("isHearingImpaired")][:4] or a[:4]
    pool = pool[:3] + [o for o in a if o.get("isHearingImpaired")][:1]
    for o in pool:
        st, h, b = get(o["url"])
        line = f"  {str(o.get('source')):8} dl={o.get('downloadCount')} rank={(o.get('rank') or {}).get('score')} HTTP {st} {h.get('content-type')} {len(b)}B"
        if st == 200:
            open("/tmp/subs/" + f"{name} {pool.index(o)}{' HI' if o.get('isHearingImpaired') else ''}.srt".replace("/", ""), "wb").write(b)
            cues = [(ms(m.groups()[:3]), ms(m.groups()[4:7])) for m in T.finditer(b.decode("utf8", "replace"))]
            line += f" cues={len(cues)}" + (f" first={clock(min(x[0] for x in cues))} last={clock(max(x[1] for x in cues))}" if cues else " starts:" + repr(b[:60]))
        else: line += " " + hide(b.decode("utf8", "replace"))[:200]
        print(line, "|", rel(o)[:70], "|", str(o.get("fileName"))[:60], "|", str(o.get("releases"))[:120])
