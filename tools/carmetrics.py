#!/usr/bin/env python3
"""Car metrics from testers' logs: what a root/firmware project claims, measured in real cars (ADR 0126, phase 5).

    python -X utf8 tools/carmetrics.py <zip | folder | file.log> [more ...] [--json]

Every argument is one tester's report (a zip from the app, a folder or a single log); the numbers are pooled.
Three metrics, each read from log lines that already exist (the log format is a contract, ADR 0016):

- car on -> picture: from the first sign of the car (WL `trigger acl-connected` / `presence-connected`,
  or `== USB_ACCESSORY_ATTACHED`) to the first frame the car shows (`BRIDGE источник -> … (первый IDR`).
  An attempt with no picture within PICTURE_MAX_S counts as "no picture".
- recovery: from a session drop (`сессия: закрытие, причина: …`, not a user stop or the car leaving) to the
  next `сессия: старт`. No restart within RECOVERY_MAX_S counts as "not recovered".
- cable: the verdicts of `USB КАБЕЛЬ: … вывод=<VERDICT>` lines (link/UsbCable.kt).
- new size: `== ГУ ПРОСИТ НОВЫЙ РАЗМЕР: WxH …, было AxB` (a repeated VIDEO_ENCODER_INIT with another size, e.g. a
  head unit switching CarLife to full screen); counted as "AxB->WxH".
- app open: `EMBED <slot>: приложение на экране через N мс` (a cold start in a car-screen window until it is on top).

Only numbers leave this tool: no device names, addresses or log text. Python 3 stdlib only.
"""
import json
import os
import re
import statistics
import sys
from collections import Counter

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from logdigest import TS_RE, Clock, load_sources, stamp_of  # noqa: E402

PICTURE_MAX_S = 300
RECOVERY_MAX_S = 120

CAR_SIGNS = (
    ("WL trigger acl-connected", "bluetooth"),
    ("WL trigger presence-connected", "presence"),
    ("== USB_ACCESSORY_ATTACHED", "usb"),
)
FIRST_PICTURE = "BRIDGE источник -> "
FIRST_PICTURE_TAG = "(первый IDR"
SESSION_START = "сессия: старт"
SESSION_CLOSE = "сессия: закрытие, причина: "
# A session closed on purpose: not a drop, nothing to recover from.
DELIBERATE = ("остановлено пользователем", "сервис уничтожен", "машина ушла", "стоп")
CABLE = "USB КАБЕЛЬ: "
CABLE_VERDICT = "вывод="
APP_OPEN_RE = re.compile(r"^EMBED (\w+): приложение на экране через (\d+) мс")
NEW_SIZE_RE = re.compile(r"^== ГУ ПРОСИТ НОВЫЙ РАЗМЕР: (\d+x\d+) .*было (\d+x\d+)")


def events(text, stamp):
    """-> [(datetime, body)] of timestamped lines, midnight handled by logdigest.Clock."""
    clock = Clock(stamp)
    out = []
    for line in text.splitlines():
        m = TS_RE.match(line)
        if m:
            h, mi, s, ms, body = m.groups()
            out.append((clock.at(int(h), int(mi), int(s), int(ms)), body))
    return out


class Metrics:
    def __init__(self):
        self.picture = []           # seconds
        self.picture_src = Counter()
        self.no_picture = 0
        self.recovery = []          # seconds
        self.not_recovered = 0
        self.drop_reasons = Counter()
        self.cable = Counter()
        self.new_size = Counter()
        self.app_open = []          # seconds
        self.reports = 0

    def feed(self, evs):
        """One tester's report: events in time order."""
        self.reports += 1
        pending = None              # (t, source) of a car sign waiting for its first picture
        showing = False             # the car shows a picture since the last session close
        drop = None                 # t of a drop waiting for the next session start
        for t, body in evs:
            if pending and (t - pending[0]).total_seconds() > PICTURE_MAX_S:
                self.no_picture += 1
                pending = None
            if drop is not None and (t - drop).total_seconds() > RECOVERY_MAX_S:
                self.not_recovered += 1
                drop = None

            src = next((s for p, s in CAR_SIGNS if body.startswith(p)), None)
            if src:
                if pending is None and not showing:
                    pending = (t, src)
                continue
            if body.startswith(FIRST_PICTURE) and FIRST_PICTURE_TAG in body:
                if pending:
                    self.picture.append(round((t - pending[0]).total_seconds(), 1))
                    self.picture_src[pending[1]] += 1
                    pending = None
                showing = True
                continue
            if body == SESSION_START:
                if drop is not None:
                    self.recovery.append(round((t - drop).total_seconds(), 1))
                    drop = None
                continue
            if body.startswith(SESSION_CLOSE):
                showing = False
                reason = body[len(SESSION_CLOSE):].strip()
                if not any(reason.startswith(d) for d in DELIBERATE):
                    self.drop_reasons[reason] += 1
                    drop = t
                continue
            ao = APP_OPEN_RE.match(body)
            if ao:
                self.app_open.append(round(int(ao.group(2)) / 1000, 1))
                continue
            ns = NEW_SIZE_RE.match(body)
            if ns:
                self.new_size[f"{ns.group(2)}->{ns.group(1)}"] += 1
                continue
            if body.startswith(CABLE) and CABLE_VERDICT in body:
                self.cable[body.rsplit(CABLE_VERDICT, 1)[1].split()[0]] += 1
        if pending:
            self.no_picture += 1
        if drop is not None:
            self.not_recovered += 1

    def result(self):
        return {
            "reports": self.reports,
            "car_on_to_picture_s": stats(self.picture),
            "picture_by_trigger": dict(self.picture_src),
            "no_picture": self.no_picture,
            "recovery_s": stats(self.recovery),
            "not_recovered": self.not_recovered,
            "drops": sum(self.drop_reasons.values()),
            "cable_verdicts": dict(self.cable),
            "new_size_requests": dict(self.new_size),
            "app_open_s": stats(self.app_open),
        }


def stats(xs):
    if not xs:
        return None
    s = sorted(xs)
    p95 = s[min(len(s) - 1, int(round(0.95 * (len(s) - 1))))]
    return {"n": len(s), "median": round(statistics.median(s), 1), "p95": p95, "max": s[-1]}


def measure(paths):
    m = Metrics()
    for path in paths:
        _, logs, _ = load_sources(path)
        evs = []
        for name, text in logs:
            evs += events(text, stamp_of(name))
        evs.sort(key=lambda e: e[0])
        m.feed(evs)
    return m.result()


def fmt(st):
    return f"median {st['median']} s, p95 {st['p95']} s, max {st['max']} s (n={st['n']})" if st else "no data"


def render(r):
    trig = ", ".join(f"{k} {v}" for k, v in sorted(r["picture_by_trigger"].items())) or "—"
    cable = ", ".join(f"{k} {v}" for k, v in sorted(r["cable_verdicts"].items())) or "no data"
    sizes = ", ".join(f"{k} x{v}" for k, v in sorted(r["new_size_requests"].items())) or "none"
    return "\n".join([
        f"**Testers' cars ({r['reports']} reports):**",
        "",
        f"- car on -> picture: {fmt(r['car_on_to_picture_s'])}; by trigger: {trig}; no picture: {r['no_picture']}",
        f"- recovery after a drop: {fmt(r['recovery_s'])}; drops {r['drops']}, not recovered: {r['not_recovered']}",
        f"- app open in a car-screen window (cold): {fmt(r['app_open_s'])}",
        f"- cable checks: {cable}",
        f"- head unit asked for a new video size mid-session: {sizes}",
    ])


def main(argv):
    paths = [a for a in argv if not a.startswith("--")]
    if not paths:
        print(__doc__.strip(), file=sys.stderr)
        return 2
    r = measure(paths)
    print(json.dumps(r, indent=1) if "--json" in argv else render(r))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
