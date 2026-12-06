import os

import scorecard

REPO = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..")


def test_repo_is_clean():
    f = scorecard.facts(REPO)
    assert f["privileged"] == []
    assert f["outside_allowlist"] == []
    assert f["root_calls"] == []
    assert f["system_identity"] == []
    assert f["acl_trigger"] and f["presence_trigger"]
    assert f["hu_profiles"] >= 18
    assert f["logdiag_rules"] >= 40


def test_guard_lists_are_read_from_the_kotlin_test():
    src = scorecard.read(REPO, scorecard.GUARD_TEST)
    assert "android.permission.WRITE_SECURE_SETTINGS" in scorecard.kotlin_set(src, "FORBIDDEN")
    assert "android.permission.INTERNET" in scorecard.kotlin_set(src, "ALLOWED")


def test_render_flags_a_privileged_permission():
    f = scorecard.facts(REPO)
    f["privileged"] = ["android.permission.WRITE_SECURE_SETTINGS"]
    out = scorecard.render(f)
    assert "❌" in out.splitlines()[4]


def test_e2e_lines_are_listed(tmp_path):
    p = tmp_path / "m.txt"
    p.write_text("cycles: 100, handshake median 1 ms\n", encoding="utf-8")
    out = scorecard.render(scorecard.facts(REPO, e2e=str(p)))
    assert "- cycles: 100, handshake median 1 ms" in out


def test_cars_section_from_reports(tmp_path, capsys):
    log = tmp_path / "headswap-20261201-085900.log"
    log.write_text("09:00:00.000 WL trigger acl-connected dev=- cmd=START t=0\n"
                   "09:00:09.000 BRIDGE источник -> AA (первый IDR 1 Б, nal=5)\n", encoding="utf-8")
    assert scorecard.main(["--repo", REPO, "--cars", str(log)]) == 0
    out = capsys.readouterr().out
    assert "**Testers' cars (1 reports):**" in out
    assert "car on -> picture: median 9.0 s" in out
