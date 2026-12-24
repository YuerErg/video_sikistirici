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
expect("Kalite kayıpsız")
time.sleep(2)
shot("secenekler")
tap("WhatsApp'a uygun")
expect("64 MB altı")
shot("whatsapp")
tap(r"^(Play|Oynat)$", 5, optional=True)
time.sleep(3)
shot("oynatma")
tap("(?i)full ?screen|tam ekran", 5, optional=True)
time.sleep(3)
shot("tam-ekran")
back()
time.sleep(2)
tap("64 MB altı")
expect(r"^%\d+$", 30)
shot("ilerleme")
expect("Paylaş", 240)
shot("bitti-whatsapp")

# İkinci ve üçüncü iş: biri kuyrukta beklerken iptal.
back()
tap("uzun_4dk")
expect("Kalite kayıpsız")
tap("Kalite kayıpsız")
expect(r"^%\d+$", 30)
back()
tap("sessiz_720p")
expect("Bu videoda ses yok")
shot("sessiz")
tap("^720p$")
expect("Sırada bekliyor")
time.sleep(5)
shot("kuyruk")
adb("shell", "input", "keyevent", "HOME")
time.sleep(3)
adb("shell", "cmd", "statusbar", "expand-notifications")
time.sleep(2)
shot("bildirim")
adb("shell", "cmd", "statusbar", "collapse")
adb("shell", "am", "start", "-n", ACTIVITY)
time.sleep(2)
# Üstteki kuyruktaki iş; ikinci "İptal" düğmesi çalışan işe ait.
cancels = [n for n in nodes() if n.get("content-desc") == "İptal"]
assert len(cancels) == 2, cancels
x0, y0, x1, y1 = map(int, re.findall(r"\d+", cancels[1]["bounds"]))
adb("shell", "input", "tap", str((x0 + x1) // 2), str((y0 + y1) // 2))
expect("İptal edildi")
time.sleep(20)
shot("iptal-ve-sonraki")
back()

tap("yatay_1080p.mp4")
tap("Sadece sesi çıkar")
expect("Ses kaydedildi", 60)
shot("ses")
tap("^Oynat$")
time.sleep(2)
shot("ses-oynat")
back()
back()
time.sleep(2)
shot("liste-son")
adb("shell", "cmd", "uimode", "night", "yes")
time.sleep(3)
shot("koyu-liste")
tap("dikey_720p60")
expect("Kalite kayıpsız")
time.sleep(2)
shot("koyu-dikey")
print(adb("shell", "ls", "-l", "/sdcard/Movies/VideoKucultucu", "/sdcard/Music/VideoKucultucu", "/sdcard/DCIM/Camera"))
crash = [l for l in adb("logcat", "-d", "-b", "crash").splitlines() if PKG in l]
if crash:
    sys.exit("ÇÖKME:\n" + "\n".join(crash))
print("ARAYÜZ TAMAM")
