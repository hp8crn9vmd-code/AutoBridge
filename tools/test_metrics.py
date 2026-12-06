import io
import json
import os
import sys
import tempfile
import unittest
import zipfile
from contextlib import redirect_stdout

sys.path.insert(0, os.path.dirname(__file__))
import metrics  # noqa: E402


def session(app, started, first=300, fps=28.0, open_ms=500, gone=0, drain=8.0, ok=1, tries=1):
    return {"schema": 1, "app": app, "device": "Phone", "startedAtMs": started, "firstVideoMs": first,
            "video": {"fpsP50": fps, "fpsP5": fps - 6, "writeMaxMs": 20},
            "resources": {"cpuMaxPct": 40, "heapMaxMb": 100, "touchToFrameP95Ms": 80},
            "apps": {"com.a": {"opens": 2, "openP50Ms": open_ms, "openMaxMs": open_ms, "gone": gone, "relaunched": 0}},
            "battery": {"tempMaxC": 35.0, "drainPctPerHour": drain}, "voice": {"tries": tries, "ok": ok}}


def zip_of(dirname, name, sessions, log=None):
    p = os.path.join(dirname, name)
    with zipfile.ZipFile(p, "w") as z:
        for s in sessions:
            z.writestr(f"sessions/session-{s['startedAtMs']}.json", json.dumps(s))
        if log is not None:
            z.writestr("logs/headswap-1.log", log)
    return p


LOG = """13:28:10.765 лог: start
13:28:13.608 M session start transport=usb-aoa app=6.4.7 device="Xiaomi 2508" sdk=35 t=0
13:28:13.850 M link first-video ms=259 bytes=6589 t=259
13:30:00.000 M session summary durS=107 why=unplugged transport=usb-aoa hu="STREAM emu" size=800x1168 firstVideoMs=259 fpsP50=28.1 fpsP5=18.2 kbpsP50=2000.0 dropped=1 backlogMaxMs=0 writeMaxMs=22 touchP50=47 touchP95=90 cpuMax=50 heapMaxMb=110 thermalMax=LIGHT appOpens=3 appOpenP50=400.0 appGone=1 appRelaunched=0 resumes=1 voice=1/2 battStart=80 battEnd=78 battTempMax=36.5 drainPerH=6.0 t=107000
"""


class MetricsToolTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.mkdtemp()

    def test_same_session_in_two_zips_counts_once(self):
        a = zip_of(self.tmp, "a.zip", [session("6.4.7", 1), session("6.4.7", 2)])
        b = zip_of(self.tmp, "b.zip", [session("6.4.7", 2), session("6.4.7", 3)])
        self.assertEqual(3, len(metrics.collect([a, b])))

    def test_live_snapshot_counts_until_the_finished_file_arrives(self):
        live = dict(session("6.4.9", 5, first=999), endReason="live")
        a = os.path.join(self.tmp, "early.zip")
        with zipfile.ZipFile(a, "w") as z:
            z.writestr("sessions/live-5.json", json.dumps(live))
        self.assertEqual([999], [s["firstVideoMs"] for s in metrics.collect([a])])
        b = zip_of(self.tmp, "late.zip", [dict(session("6.4.9", 5, first=300), endReason="unplugged")])
        self.assertEqual([300], [s["firstVideoMs"] for s in metrics.collect([a, b])])

    def test_log_only_report(self):
        p = zip_of(self.tmp, "old.zip", [], log=LOG)
        s = metrics.collect([p])
        self.assertEqual(1, len(s))
        self.assertEqual("6.4.7", s[0]["app"])
        self.assertEqual(259, s[0]["firstVideoMs"])
        self.assertEqual(28.1, s[0]["video"]["fpsP50"])
        self.assertEqual(50.0, metrics.voice_rate(s[0]))

    def test_regression_is_worse_and_fails(self):
        base = [session("6.4.6", i, first=300, fps=28.0) for i in range(4)]
        cand = [session("6.4.7", 10 + i, first=600, fps=28.2) for i in range(4)]
        p = zip_of(self.tmp, "r.zip", base + cand)
        rows = {r["metric"]: r["verdict"] for r in metrics.compare(metrics.collect([p]), "6.4.6", "6.4.7")}
        self.assertEqual("worse", rows["time to picture, ms"])
        self.assertEqual("same", rows["fps median"])
        with redirect_stdout(io.StringIO()):
            self.assertEqual(1, metrics.main([p, "--baseline", "6.4.6", "--candidate", "6.4.7"]))

    def test_improvement_and_small_noise(self):
        base = [session("6.4.6", i, open_ms=900, drain=8.0) for i in range(3)]
        cand = [session("6.4.7", 10 + i, open_ms=500, drain=8.5) for i in range(3)]
        p = zip_of(self.tmp, "i.zip", base + cand)
        rows = {r["metric"]: r["verdict"] for r in metrics.compare(metrics.collect([p]), "6.4.6", "6.4.7")}
        self.assertEqual("better", rows["app open median, ms"])
        self.assertEqual("same", rows["battery drain, %/h"])
        with redirect_stdout(io.StringIO()):
            self.assertEqual(0, metrics.main([p, "--baseline", "6.4.6", "--candidate", "6.4.7"]))

    def test_ux_metrics_compare(self):
        def ux(app, i, score, freezes, crash):
            s = session(app, i)
            s["ux"] = {"score": score, "navP50Ms": 80, "firstFrameP50Ms": 400, "uiFreezes": freezes, "uiJank": 10,
                       "uiFrames": 1000, "touchSlow": 1, "touchSamples": 50, "exits": {"crash": crash},
                       "warmOpens": 3, "coldOpens": 1}
            return s
        base = [ux("6.4.9", i, 95, 0, 0) for i in range(3)]
        cand = [ux("6.4.10", 10 + i, 70, 3, 1) for i in range(3)]
        p = zip_of(self.tmp, "u.zip", base + cand)
        rows = {r["metric"]: r["verdict"] for r in metrics.compare(metrics.collect([p]), "6.4.9", "6.4.10")}
        self.assertEqual("worse", rows["UX score"])
        self.assertEqual("worse", rows["launcher freezes per session"])
        self.assertEqual("worse", rows["crashes and ANRs per session"])
        self.assertEqual("same", rows["screen change p50, ms"])
        self.assertEqual(75.0, metrics.percent(3, 4))

    def test_old_sessions_have_no_ux(self):
        s = session("6.4.7", 1)
        get = {name: g for name, g, *_ in metrics.METRICS}
        self.assertIsNone(get["UX score"](s))
        self.assertIsNone(get["crashes and ANRs per session"](s))

    def test_too_few_sessions(self):
        p = zip_of(self.tmp, "f.zip", [session("6.4.6", 1), session("6.4.7", 2, first=5000)])
        rows = metrics.compare(metrics.collect([p]), "6.4.6", "6.4.7")
        self.assertTrue(all(r["verdict"] == "not enough data" for r in rows))

    def test_not_measured_is_not_zero(self):
        s = session("6.4.7", 1, first=-1)
        self.assertIsNone(metrics.METRICS[0][1](s))

    def test_table_prints(self):
        p = zip_of(self.tmp, "t.zip", [session("6.4.7", 1), session("6.4.10", 2)])
        out = io.StringIO()
        with redirect_stdout(out):
            metrics.main([p])
        head = out.getvalue().splitlines()[0]
        self.assertTrue(head.index("6.4.7") < head.index("6.4.10"), head)


if __name__ == "__main__":
    unittest.main()
