"""Yayınlanacak APK'yı emülatöre kurup bir kullanıcı gibi gezer, her adımda ekran görüntüsü alır."""
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

APK, OUT = sys.argv[1:3]
PKG = "com.yuererg.videosikistirici"
ACTIVITY = f"{PKG}/com.yuererg.videokucultucu.MainActivity"
step = 0


def adb(*a, binary=False):
    r = subprocess.run(["adb", *a], capture_output=True, timeout=120)
    return r.stdout if binary else r.stdout.decode(errors="replace")


def nodes():
    for _ in range(4):
        adb("shell", "rm", "-f", "/sdcard/ui.xml")
        adb("shell", "uiautomator", "dump", "/sdcard/ui.xml")
        text = adb("shell", "cat", "/sdcard/ui.xml")
        if text.startswith("<?xml"):
            return [n.attrib for n in ET.fromstring(text).iter("node")]
        time.sleep(1)
    return []


def find(pattern, seconds=20):
    end = time.time() + seconds
    while time.time() < end:
        for n in nodes():
            if re.search(pattern, n.get("text", "")) or re.search(pattern, n.get("content-desc", "")):
                x0, y0, x1, y1 = map(int, re.findall(r"\d+", n["bounds"]))
                return (x0 + x1) // 2, (y0 + y1) // 2
        time.sleep(1)
    return None


def tap(pattern, seconds=20, optional=False):
    at = find(pattern, seconds)
    if not at:
        if optional:
            return False
        shot("hata")
        print("GÖRÜNENLER:", [n.get("text") for n in nodes() if n.get("text")])
        sys.exit(f"Bulunamadı: {pattern}")
    adb("shell", "input", "tap", *map(str, at))
    time.sleep(1.5)
    return True


def expect(pattern, seconds=20):
    if not find(pattern, seconds):
        shot("hata")
        print("GÖRÜNENLER:", [n.get("text") for n in nodes() if n.get("text")])
        sys.exit(f"Beklenen görünmedi: {pattern}")
    print("tamam:", pattern)


def shot(name):
    global step
    step += 1
    open(f"{OUT}/{step:02d}-{name}.png", "wb").write(adb("exec-out", "screencap", "-p", binary=True))


def back():
    adb("shell", "input", "keyevent", "BACK")
    time.sleep(1.5)


for s in ("window_animation_scale", "transition_animation_scale"):
    adb("shell", "settings", "put", "global", s, "0")
print(adb("install", "-r", APK))
adb("shell", "am", "start", "-n", ACTIVITY)
expect("Videolara izin ver")
shot("izin")
tap("Videolara izin ver")
for _ in range(3):
    if not tap(r"(?i)^(allow all|allow|izin ver)$", 6, optional=True):
        break
expect("uzun_4dk", 40)
time.sleep(4)
shot("liste")

tap("yatay_1080p")
expect("En iyi sıkıştırma")
time.sleep(2)
shot("secenekler")
tap("WhatsApp'a uygun")
tap("64 MB altı")
expect("Paylaş", 180)
expect("Orijinali sil", 20)
shot("bitti")
tap("Orijinali sil")
time.sleep(3)
shot("sistem-onayi")
tap(r"(?i)^(allow|delete|move to trash)$")
expect("Orijinal video artık telefonda yok", 20)
shot("silindi")

back()
tap("sessiz_720p")
tap("En iyi sıkıştırma")
expect(r"^%\d+$", 40)
shot("x265-ilerleme")
expect("daha az", 240)
shot("x265-bitti")
back()
tap("hdr_hlg")
tap("En iyi sıkıştırma")
expect(r"^%\d+$", 40)
tap("İptal")
expect("İptal edildi")
print("kalan süreç:", adb("shell", "ps -A -o NAME,ARGS | grep libffmpeg | grep -v grep").strip() or "yok")
back()
tap("dikey_720p60")
tap("Sadece sesi çıkar")
expect("Ses kaydedildi", 60)
back()
time.sleep(2)
shot("liste-son")
names = [n.get("text") for n in nodes()]
assert not any("whatsapp64" in t or "eniyi" in t or "yatay" in t for t in names), names
tap("^Küçültülenler$")
expect("yatay_1080p_whatsapp64")
expect("dikey_720p60_ses")
shot("kucultulenler")
adb("shell", "cmd", "uimode", "night", "yes")
time.sleep(3)
shot("kucultulenler-koyu")
print(adb("shell", "ls", "-l", "/sdcard/Movies/VideoKucultucu", "/sdcard/Music/VideoKucultucu", "/sdcard/DCIM/Camera"))
crash = [l for l in adb("logcat", "-d", "-b", "crash").splitlines() if PKG in l]
if crash:
    sys.exit("ÇÖKME:\n" + "\n".join(crash))
print("ARAYÜZ TAMAM")
