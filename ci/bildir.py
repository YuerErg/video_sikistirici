"""Test sonucunun özetini GitHub uyarısı olarak yazar; böylece günlüğü açmadan da okunur."""
import glob
import os
import re
import xml.etree.ElementTree as ET


def read(path):
    return open(path, encoding="utf-8", errors="replace").read() if os.path.exists(path) else ""


def note(level, title, text):
    text = text.strip()[:3500]
    if text:
        safe = text.replace("%", "%25").replace("\r", "").replace("\n", "%0A")
        print(f"::{level} title={title}::{safe}")


failures, passed = [], []
for path in glob.glob("app/build/outputs/androidTest-results/connected/**/*.xml", recursive=True):
    for case in ET.parse(path).getroot().iter("testcase"):
        bad = case.find("failure") if case.find("failure") is not None else case.find("error")
        if case.find("skipped") is not None:
            passed.append(f"{case.get('name')} ATLANDI")
        elif bad is None:
            passed.append(f"{case.get('name')} {case.get('time')}s")
        else:
            lines = (bad.text or bad.get("message") or "").strip().splitlines()
            own = [l.strip() for l in lines if "videokucultucu" in l and l.strip().startswith("at ")]
            cause = [l.strip() for l in lines if l.startswith("Caused by")]
            failures.append("\n".join([f"[{case.get('name')}] {' '.join(lines[:2])[:500]}"] + cause[:2] + own[:4]))
note("notice", "Motor: geçenler", ", ".join(passed) or "yok")
for i in range(0, len(failures), 4):
    note("error", f"Motor: kalanlar {i // 4 + 1}", "\n\n".join(failures[i:i + 4]))
if not passed and not failures:
    note("error", "Motor: hiç çalışmadı", read("sonuc/test.txt")[-3000:])

note("notice", "Ölçümler", re.sub(r"(?m)^\S+ \S+ +\d+ +\d+ ", "", read("sonuc/gunluk.txt"))[-3500:])
ui = read("sonuc/arayuz.txt")
note("error" if "ARAYÜZ TAMAM" not in ui else "notice", "Arayüz", ui[-3500:])
note("warning", "Arayüz günlüğü", read("sonuc/arayuz-gunluk.txt")[-3500:])
