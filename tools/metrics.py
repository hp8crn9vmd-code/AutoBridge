#!/usr/bin/env python3
"""Session numbers per app version and a baseline/candidate comparison (ADR 0135, phase M3).

    python -X utf8 tools/metrics.py <report.zip | folder | session.json | file.log> [...] [--json]
    python -X utf8 tools/metrics.py <reports...> --baseline 6.4.6 --candidate 6.4.7

Reads the `sessions/session-*.json` files the app puts into the report zip (and, for older zips without them, the
`M session start` / `M session summary` lines of the logs). The same session found twice is counted once.
With --baseline/--candidate every metric gets a verdict: better, same, worse or "not enough data" (fewer than
MIN_SESSIONS on a side). The exit code is 1 when any metric is worse, so a release check can stop on it.
Reports stay local: the repository is public. Python 3 stdlib only.
"""
import json
import os
import re
import statistics
import sys
import zipfile

MIN_SESSIONS = 3

# name, how to read it from a session, direction (+1: higher is better), relative threshold, absolute threshold
METRICS = [
    ("time to picture, ms", lambda s: num(s.get("firstVideoMs"), positive=True), -1, 0.15, 150),
    ("fps median", lambda s: num(dig(s, "video", "fpsP50")), +1, 0.10, 1.5),
    ("fps worst 5%", lambda s: num(dig(s, "video", "fpsP5")), +1, 0.15, 2.0),
    ("longest write to head unit, ms", lambda s: num(dig(s, "video", "writeMaxMs")), -1, 0.25, 100),
    ("frame-rate steps down for congestion", lambda s: num(dig(s, "video", "fpsDowns")), -1, 0.50, 2),
    ("touch -> picture p95, ms", lambda s: num(dig(s, "resources", "touchToFrameP95Ms"), positive=True), -1, 0.15, 20),
    ("CPU max, %", lambda s: num(dig(s, "resources", "cpuMaxPct")), -1, 0.20, 10),
    ("heap max, MB", lambda s: num(dig(s, "resources", "heapMaxMb")), -1, 0.20, 15),
    ("app open median, ms", lambda s: median_or_none([num(a.get("openP50Ms")) for a in (s.get("apps") or {}).values()]), -1, 0.15, 100),
    ("apps gone per session", lambda s: sum(int(a.get("gone") or 0) for a in (s.get("apps") or {}).values()), -1, 0.50, 1),
    ("apps relaunched per session", lambda s: sum(int(a.get("relaunched") or 0) for a in (s.get("apps") or {}).values()), -1, 0.50, 1),
    ("battery drain, %/h", lambda s: num(dig(s, "battery", "drainPctPerHour")), -1, 0.20, 2),
    ("battery max temperature, C", lambda s: num(dig(s, "battery", "tempMaxC")), -1, 0.05, 1.5),
    ("voice success, %", lambda s: voice_rate(s), +1, 0.10, 10),
    # user experience (schema 2, ADR 0138); older sessions have no "ux" and count as not measured
    ("UX score", lambda s: num(dig(s, "ux", "score")), +1, 0.05, 5),
    ("screen change p50, ms", lambda s: num(dig(s, "ux", "navP50Ms")), -1, 0.20, 50),
    ("open -> first frame p50, ms", lambda s: num(dig(s, "ux", "firstFrameP50Ms")), -1, 0.15, 100),
    ("launcher freezes per session", lambda s: num(dig(s, "ux", "uiFreezes")), -1, 0.50, 1),
    ("launcher jank per 1000 frames", lambda s: per_mille(dig(s, "ux", "uiJank"), dig(s, "ux", "uiFrames")), -1, 0.30, 5),
    ("slow touches, %", lambda s: percent(dig(s, "ux", "touchSlow"), dig(s, "ux", "touchSamples")), -1, 0.30, 2),
    ("crashes and ANRs per session", lambda s: crashes(s), -1, 0.0, 1),
    ("window resize p50, ms", lambda s: num(dig(s, "ux", "resizeP50Ms")), -1, 0.25, 50),
    ("warm opens, %", lambda s: percent(dig(s, "ux", "warmOpens"), total(dig(s, "ux", "warmOpens"), dig(s, "ux", "coldOpens"))), +1, 0.15, 10),
    ("battery current, mA", lambda s: num(dig(s, "ux", "currentAvgMa"), positive=True), -1, 0.15, 80),
]


def dig(d, *keys):
    for k in keys:
        if not isinstance(d, dict):
            return None
        d = d.get(k)
    return d


def num(v, positive=False):
    if isinstance(v, bool) or not isinstance(v, (int, float)):
        return None
    if positive and v < 0:
        return None  # -1 means "not measured"
    return float(v)


def median_or_none(values):
    values = [v for v in values if v is not None]
    return statistics.median(values) if values else None


def per_mille(part, whole):
    part, whole = num(part), num(whole)
    return 1000.0 * part / whole if part is not None and whole else None


def percent(part, whole):
    part, whole = num(part), num(whole)
    return 100.0 * part / whole if part is not None and whole else None


def total(*values):
    nums = [num(v) for v in values]
    return sum(nums) if all(v is not None for v in nums) else None


def crashes(s):
    exits = dig(s, "ux", "exits")
    if not isinstance(exits, dict):
        return None
    return float(sum(int(exits.get(k) or 0) for k in ("crash", "crash-native", "anr")))


def voice_rate(s):
    v = s.get("voice") or {}
    tries = v.get("tries") or 0
    return 100.0 * (v.get("ok") or 0) / tries if tries else None


# --- reading reports ---

SUMMARY_KEYS = {"firstVideoMs": ("firstVideoMs",), "fpsP50": ("video", "fpsP50"), "fpsP5": ("video", "fpsP5"),
                "writeMaxMs": ("video", "writeMaxMs"), "fpsDowns": ("video", "fpsDowns"), "touchP95": ("resources", "touchToFrameP95Ms"),
                "cpuMax": ("resources", "cpuMaxPct"), "heapMaxMb": ("resources", "heapMaxMb"),
                "battTempMax": ("battery", "tempMaxC"), "drainPerH": ("battery", "drainPctPerHour"),
                "ux": ("ux", "score"), "navP50": ("ux", "navP50Ms"), "firstFrameP50": ("ux", "firstFrameP50Ms"),
                "uiFreezes": ("ux", "uiFreezes"), "currentMa": ("ux", "currentAvgMa")}
M_LINE = re.compile(r"^(?:\S+ )?M (\w+) (\w+)((?: [\w.]+=(?:\"[^\"]*\"|\S*))*) t=(-?\d+)\s*$")
KV = re.compile(r"([\w.]+)=(\"[^\"]*\"|\S*)")


def parse_kv(text):
    out = {}
    for k, v in KV.findall(text):
        v = v.strip('"')
        try:
            out[k] = float(v) if "." in v else int(v)
        except ValueError:
            out[k] = v
    return out


def sessions_from_log(lines):
    """Sessions rebuilt from M lines: only what the summary line carries (no per-app table)."""
    out, start = [], None
    for line in lines:
        m = M_LINE.match(line.rstrip("\n"))
        if not m:
            continue
        area, event, kv = m.group(1), m.group(2), parse_kv(m.group(3))
        if area == "session" and event == "start":
            start = kv
        elif area == "session" and event == "summary":
            s = {"app": (start or {}).get("app", "?"), "device": (start or {}).get("device", "?"),
                 "durationS": kv.get("durS"), "headUnit": kv.get("hu"), "transport": kv.get("transport"), "fromLog": True}
            for key, path in SUMMARY_KEYS.items():
                if key in kv and not isinstance(kv[key], str):
                    d = s
                    for p in path[:-1]:
                        d = d.setdefault(p, {})
                    d[path[-1]] = kv[key]
            voice = str(kv.get("voice", "0/0")).split("/")
            if len(voice) == 2 and voice[1].isdigit():
                s["voice"] = {"ok": int(voice[0]), "tries": int(voice[1])}
            s["apps"] = {"*": {"gone": kv.get("appGone", 0), "relaunched": kv.get("appRelaunched", 0),
                               "openP50Ms": kv.get("appOpenP50") if not isinstance(kv.get("appOpenP50"), str) else None}}
            s["key"] = ("log", s["app"], s["device"], kv.get("durS"), kv.get("firstVideoMs"), kv.get("why"))
            out.append(s)
            start = None
    return out


def load(path):
    """All sessions of one report: JSON files first; logs only when the report has no JSON files."""
    jsons, logs = [], []

    def take(name, read):
        base = os.path.basename(name)
        # live-*.json: the session still running when the report was made (endReason "live"); a finished file wins
        if (base.startswith("session-") or base.startswith("live-")) and base.endswith(".json"):
            try:
                jsons.append(json.loads(read()))
            except ValueError:
                pass
        elif base.endswith(".log"):
            logs.append(read().splitlines())

    if os.path.isdir(path):
        for root, _, files in os.walk(path):
            for f in files:
                p = os.path.join(root, f)
                take(p, lambda p=p: open(p, encoding="utf-8", errors="replace").read())
    elif zipfile.is_zipfile(path):
        with zipfile.ZipFile(path) as z:
            for n in z.namelist():
                take(n, lambda n=n: z.read(n).decode("utf-8", "replace"))
    else:
        take(path, lambda: open(path, encoding="utf-8", errors="replace").read())
    for s in jsons:
        s["key"] = ("json", s.get("app"), s.get("device"), s.get("startedAtMs"))
    if jsons:
        return jsons
    return [s for lines in logs for s in sessions_from_log(lines)]


def collect(paths):
    seen, out = set(), []
    loaded = [s for p in paths for s in load(p)]
    # a finished session beats the live snapshot of the same session from an earlier report
    for s in sorted(loaded, key=lambda s: s.get("endReason") == "live"):
        if s["key"] in seen:
            continue
        seen.add(s["key"])
        out.append(s)
    return out


# --- numbers ---

def version_of(s):
    return str(s.get("app") or "?")


def table(sessions):
    by = {}
    for s in sessions:
        by.setdefault(version_of(s), []).append(s)
    rows = {}
    for ver, group in by.items():
        row = {"sessions": len(group)}
        for name, get, *_ in METRICS:
            vals = [v for v in (get(s) for s in group) if v is not None]
            row[name] = {"n": len(vals), "median": statistics.median(vals) if vals else None, "worst": None}
            if vals:
                direction = next(m[2] for m in METRICS if m[0] == name)
                row[name]["worst"] = min(vals) if direction > 0 else max(vals)
        rows[ver] = row
    return rows


def verdict(direction, rel, absolute, base, cand):
    if base is None or cand is None:
        return "not enough data"
    delta = (cand - base) * direction  # > 0: better
    big = abs(cand - base) >= absolute and (base == 0 or abs(cand - base) / abs(base) >= rel)
    if not big:
        return "same"
    return "better" if delta > 0 else "worse"


def compare(sessions, baseline, candidate):
    base = [s for s in sessions if version_of(s) == baseline]
    cand = [s for s in sessions if version_of(s) == candidate]
    out = []
    for name, get, direction, rel, absolute in METRICS:
        b = [v for v in (get(s) for s in base) if v is not None]
        c = [v for v in (get(s) for s in cand) if v is not None]
        bm = statistics.median(b) if len(b) >= MIN_SESSIONS else None
        cm = statistics.median(c) if len(c) >= MIN_SESSIONS else None
        out.append({"metric": name, "baseline": bm, "candidate": cm, "nBaseline": len(b), "nCandidate": len(c),
                    "verdict": verdict(direction, rel, absolute, bm, cm)})
    return out


def fmt(v):
    if v is None:
        return "—"
    return f"{v:.0f}" if abs(v) >= 100 else f"{v:.1f}"


def main(argv):
    args = [a for a in argv if not a.startswith("--")]
    opts = {}
    i = 0
    while i < len(argv):
        if argv[i] in ("--baseline", "--candidate"):
            opts[argv[i][2:]] = argv[i + 1]
            args.remove(argv[i + 1])
            i += 2
        else:
            i += 1
    if not args:
        print(__doc__)
        return 2
    sessions = collect(args)
    if "baseline" in opts and "candidate" in opts:
        rows = compare(sessions, opts["baseline"], opts["candidate"])
        if "--json" in argv:
            print(json.dumps(rows, ensure_ascii=False, indent=2))
        else:
            print(f"**{opts['baseline']} → {opts['candidate']}** (median per session; fewer than {MIN_SESSIONS} sessions = not enough data)\n")
            print("| metric | baseline | candidate | n | verdict |\n|---|---|---|---|---|")
            for r in rows:
                print(f"| {r['metric']} | {fmt(r['baseline'])} | {fmt(r['candidate'])} | {r['nBaseline']}/{r['nCandidate']} | {r['verdict']} |")
        return 1 if any(r["verdict"] == "worse" for r in rows) else 0
    rows = table(sessions)
    if "--json" in argv:
        print(json.dumps(rows, ensure_ascii=False, indent=2))
        return 0
    if not rows:
        print("no sessions with measurements (reports from 6.4.7 and later carry them)")
        return 0
    vers = sorted(rows, key=lambda v: [int(x) if x.isdigit() else 0 for x in re.split(r"[.-]", v)])
    print("| metric | " + " | ".join(vers) + " |\n|---|" + "---|" * len(vers))
    print("| sessions | " + " | ".join(str(rows[v]["sessions"]) for v in vers) + " |")
    for name, *_ in METRICS:
        cells = []
        for v in vers:
            c = rows[v][name]
            cells.append("—" if c["median"] is None else f"{fmt(c['median'])} (worst {fmt(c['worst'])}, n={c['n']})")
        print(f"| {name} | " + " | ".join(cells) + " |")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
