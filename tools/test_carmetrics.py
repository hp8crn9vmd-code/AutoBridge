"""Car metrics on synthetic logs (never user logs: the repo is public). python -m pytest -q tools/test_carmetrics.py"""
import os
import sys
import tempfile
import unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import carmetrics  # noqa: E402

# Bluetooth start -> picture in 12.5 s; a cable drop recovered in 4 s; a user stop; a cable check.
DRIVE = """09:00:00.000 WL trigger acl-connected dev=XX:XX:XX:XX:AB:CD cmd=START t=0
09:00:01.000 WL trigger presence-connected dev=XX:XX:XX:XX:AB:CD cmd=- t=1000
09:00:03.000 == USB_ACCESSORY_ATTACHED, в intent: manufacturer="Baidu" model="CarLife"
09:00:04.000 сессия: старт
09:00:12.500 BRIDGE источник -> AA (первый IDR 51234 Б, nal=7,8,5)
09:05:00.000 сессия: закрытие, причина: физически отключён USB
09:05:01.000 USB КАБЕЛЬ: питание=usb данные=да настроен=да аксессуар=нет разрешение=нет вывод=DATA_NO_ACCESSORY
09:05:02.000 == USB_ACCESSORY_ATTACHED, в intent: manufacturer="Baidu" model="CarLife"
09:05:04.000 сессия: старт
09:05:07.000 BRIDGE источник -> AA (первый IDR 50000 Б, nal=7,8,5)
09:05:30.000 EMBED app: приложение на экране через 1240 мс (com.example.music/.Main)
09:06:00.000 == ГУ ПРОСИТ НОВЫЙ РАЗМЕР: 1080x1920 fps=30, было 1080x1080, отвечаю прежним 1080x1080
09:30:00.000 сессия: закрытие, причина: остановлено пользователем
"""

# USB start that never reaches a picture; a drop with no restart; a charge-only cable.
BAD = """23:59:58.000 USB КАБЕЛЬ: питание=usb данные=нет настроен=нет аксессуар=нет разрешение=нет вывод=NO_DATA
23:59:59.000 == USB_ACCESSORY_ATTACHED, в intent: manufacturer="Baidu" model="CarLife"
00:00:01.000 сессия: старт
00:00:30.000 сессия: закрытие, причина: аксессуар отключён (broadcast)
"""


class CarMetricsTest(unittest.TestCase):
    def write(self, d, name, text):
        p = os.path.join(d, name)
        with open(p, "w", encoding="utf-8") as f:
            f.write(text)
        return p

    def test_good_drive(self):
        with tempfile.TemporaryDirectory() as d:
            r = carmetrics.measure([self.write(d, "headswap-20261201-085900.log", DRIVE)])
        self.assertEqual(r["car_on_to_picture_s"]["n"], 2)
        self.assertEqual(r["car_on_to_picture_s"]["max"], 12.5)      # from the ACL trigger, not the later signs
        self.assertEqual(r["car_on_to_picture_s"]["median"], 8.8)   # 12.5 and 5.0 (re-attach -> picture)
        self.assertEqual(r["picture_by_trigger"], {"bluetooth": 1, "usb": 1})
        self.assertEqual(r["no_picture"], 0)
        self.assertEqual(r["recovery_s"], {"n": 1, "median": 4.0, "p95": 4.0, "max": 4.0})
        self.assertEqual(r["drops"], 1)                               # the user stop is not a drop
        self.assertEqual(r["not_recovered"], 0)
        self.assertEqual(r["cable_verdicts"], {"DATA_NO_ACCESSORY": 1})
        self.assertEqual(r["app_open_s"], {"n": 1, "median": 1.2, "p95": 1.2, "max": 1.2})
        self.assertEqual(r["new_size_requests"], {"1080x1080->1080x1920": 1})

    def test_bad_drive_across_midnight_and_pooling(self):
        with tempfile.TemporaryDirectory() as d:
            a = self.write(d, "a-headswap-20261201-235900.log", BAD)
            os.mkdir(os.path.join(d, "b"))
            b = self.write(os.path.join(d, "b"), "headswap-20261201-085900.log", DRIVE)
            bad = carmetrics.measure([a])
            both = carmetrics.measure([a, b])
        self.assertIsNone(bad["car_on_to_picture_s"])
        self.assertEqual(bad["no_picture"], 1)
        self.assertEqual(bad["drops"], 1)
        self.assertEqual(bad["not_recovered"], 1)
        self.assertEqual(bad["cable_verdicts"], {"NO_DATA": 1})
        self.assertEqual(both["reports"], 2)
        self.assertEqual(both["car_on_to_picture_s"]["n"], 2)
        self.assertEqual(both["cable_verdicts"], {"NO_DATA": 1, "DATA_NO_ACCESSORY": 1})

    def test_picture_too_late_is_no_picture(self):
        late = ("10:00:00.000 WL trigger acl-connected dev=- cmd=START t=0\n"
                "10:06:00.000 BRIDGE источник -> AA (первый IDR 1 Б, nal=5)\n")
        with tempfile.TemporaryDirectory() as d:
            r = carmetrics.measure([self.write(d, "x.log", late)])
        self.assertEqual(r["no_picture"], 1)
        self.assertIsNone(r["car_on_to_picture_s"])

    def test_render_has_no_log_text(self):
        with tempfile.TemporaryDirectory() as d:
            out = carmetrics.render(carmetrics.measure([self.write(d, "x.log", DRIVE)]))
        self.assertIn("car on -> picture: median 8.8 s", out)
        self.assertIn("new video size mid-session: 1080x1080->1080x1920 x1", out)
        self.assertNotIn("AB:CD", out)
        self.assertNotIn("Baidu", out)
        self.assertNotIn("com.example", out)

    def test_empty(self):
        with tempfile.TemporaryDirectory() as d:
            out = carmetrics.render(carmetrics.measure([self.write(d, "x.log", "nothing\n")]))
        self.assertIn("no data", out)


if __name__ == "__main__":
    unittest.main()
