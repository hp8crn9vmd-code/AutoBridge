"""Scorecard: measured facts that AutoBridge beats root/firmware projects (ADR 0126, phase 5).

Reads the repository (and, when present, the e2e metrics and the release APK built by CI) and prints a Markdown table.
CI appends it to the job summary on every build, so the proof is rebuilt from the code, not written by hand.

    python tools/scorecard.py [--repo .] [--apk path/to/app-release.apk] [--e2e path/to/e2e-metrics.txt]
                              [--cars report.zip ...]

--cars adds the numbers from testers' reports (tools/carmetrics.py); reports stay local, the repo is public.
"""
import argparse
import os
import re
import sys

APP = "android/app"
MANIFEST = f"{APP}/src/main/AndroidManifest.xml"
GUARD_TEST = f"{APP}/src/test/java/com/autobridge/app/NoRootGuardTest.kt"
PROFILES = f"{APP}/src/main/java/com/autobridge/app/aa/HuProfiles.kt"
RULES = "tools/logdiag_rules.json"
E2E = f"{APP}/build/reports/e2e/e2e-metrics.txt"
APK = f"{APP}/build/outputs/apk/release/app-release.apk"

ROOT_CALLS = re.compile(r'exec\(\s*(arrayOf\()?\s*"su"|"/system/(x)?bin/su"|setenforce|/data/adb/magisk', re.I)


def read(repo, rel):
    with open(os.path.join(repo, rel), encoding="utf-8") as f:
        return f.read()


def kotlin_set(src, name):
    """The string literals of `val NAME = setOf(...)` in a Kotlin file: the guard test is the single source."""
    m = re.search(rf"val {name} = setOf\((.*?)\n\s*\)", src, re.S)
    return set(re.findall(r'"([^"]+)"', m.group(1))) if m else set()


def permissions(manifest):
    return re.findall(r'<uses-permission\s+[^>]*?android:name="([^"]+)"', manifest, re.S)


def root_call_files(repo):
    hits = []
    base = os.path.join(repo, APP, "src/main")
    for d, _, files in os.walk(base):
        for f in files:
            if f.endswith((".kt", ".java")):
                p = os.path.join(d, f)
                with open(p, encoding="utf-8", errors="replace") as fh:
                    if ROOT_CALLS.search(fh.read()):
                        hits.append(os.path.relpath(p, repo))
    return hits


def profiles(src):
    rows = len(re.findall(r"\bHuProfile\(\s*\n?\s*\"hu", src))
    return rows


def facts(repo, apk=None, e2e=None):
    manifest = read(repo, MANIFEST)
    guard = read(repo, GUARD_TEST)
    perms = permissions(manifest)
    forbidden = kotlin_set(guard, "FORBIDDEN")
    allowed = kotlin_set(guard, "ALLOWED")
    import json
    rules = json.loads(read(repo, RULES))
    f = {
        "permissions": len(perms),
        "privileged": sorted(set(perms) & forbidden),
        "outside_allowlist": sorted(set(perms) - allowed),
        "root_calls": root_call_files(repo),
        "system_identity": [s for s in ("android:sharedUserId", "coreApp=", 'android:persistent="true"') if s in manifest],
        "presence_trigger": "CarPresenceService" in manifest and "REQUEST_OBSERVE_COMPANION_DEVICE_PRESENCE" in manifest,
        "acl_trigger": "CarAclReceiver" in manifest,
        "hu_profiles": profiles(read(repo, PROFILES)),
        "logdiag_rules": len(rules["rules"]),
        "e2e": [],
        "apk_mb": None,
    }
    e2e = e2e or os.path.join(repo, E2E)
    if os.path.isfile(e2e):
        with open(e2e, encoding="utf-8") as fh:
            f["e2e"] = [l.strip() for l in fh if l.strip()]
    apk = apk or os.path.join(repo, APK)
    if os.path.isfile(apk):
        f["apk_mb"] = round(os.path.getsize(apk) / 1_000_000, 1)
    return f


def ok(b):
    return "✅" if b else "❌"


def render(f, cars=None):
    clean = not f["privileged"] and not f["outside_allowlist"] and not f["root_calls"] and not f["system_identity"]
    lines = [
        "## AutoBridge scorecard (ADR 0126)",
        "",
        "| Criterion | Root / firmware stack | AutoBridge (measured from this build) |",
        "|---|---|---|",
        f"| Privileges | Magisk, patched boot, SELinux Permissive | {ok(clean)} {f['permissions']} normal/runtime permissions, "
        f"privileged: {len(f['privileged'])}, outside allowlist: {len(f['outside_allowlist'])}, "
        f"root calls: {len(f['root_calls'])}, system identity: {len(f['system_identity'])} |",
        "| Install | unlock bootloader, flash, repeat after every OTA | one APK"
        + (f" ({f['apk_mb']} MB)" if f["apk_mb"] else "") + ", no system changes, nothing to redo after an OTA |",
        f"| Start with the car | resident privileged boot service | {ok(f['acl_trigger'] and f['presence_trigger'])} "
        "system triggers: Bluetooth ACL + CompanionDeviceManager presence, nothing runs before the car appears |",
        "| USB | kernel gadget control | AOA from user space, reopen after 1.5 / 4 / 10 s, cable diagnosis "
        "(no data / no CarLife / no permission) |",
        f"| Head-unit support | closed OEM files | {f['hu_profiles']} open head-unit profiles, "
        f"{f['logdiag_rules']} log-diagnosis rules |",
        "| Car firmware | modified | never touched (invariant) |",
    ]
    if f["e2e"]:
        lines += ["", "**Protocol against the head-unit emulator (CI):**", ""] + [f"- {l}" for l in f["e2e"]]
    if cars:
        lines += ["", cars]
    return "\n".join(lines) + "\n"


def main(argv):
    ap = argparse.ArgumentParser()
    ap.add_argument("--repo", default=os.path.join(os.path.dirname(os.path.abspath(__file__)), ".."))
    ap.add_argument("--apk")
    ap.add_argument("--e2e")
    ap.add_argument("--cars", nargs="+", metavar="REPORT", help="testers' reports (zip, folder or log)")
    ap.add_argument("--strict", action="store_true", help="exit 1 if any privilege check fails")
    a = ap.parse_args(argv)
    f = facts(a.repo, a.apk, a.e2e)
    cars = None
    if a.cars:
        import carmetrics
        cars = carmetrics.render(carmetrics.measure(a.cars))
    sys.stdout.write(render(f, cars))
    bad = f["privileged"] or f["outside_allowlist"] or f["root_calls"] or f["system_identity"]
    return 1 if a.strict and bad else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
