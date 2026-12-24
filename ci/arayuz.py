"""Yayınlanacak APK'yı emülatöre kurup bir kullanıcı gibi gezer, her adımda ekran görüntüsü alır."""
import collections
import re
import subprocess
import sys
import time

APK, OUT = sys.argv[1:3]
PKG = "com.yuererg.videosikistirici"
ACTIVITY = f"{PKG}/com.yuererg.videokucultucu.MainActivity"
step = 0
last_dump = ""


def adb(*a, binary=False):
    r = subprocess.run(["adb", *a], capture_output=True, timeout=120)
    return r.stdout if binary else r.stdout.decode(errors="replace")


def nodes():
    global last_dump
    for _ in range(4):
        last_dump = adb("shell", "CLASSPATH=/system/framework/uiautomator.jar:/data/local/tmp/oku.jar app_process / Oku 2>&1")
        lines = last_dump.replace("\r", "").splitlines()
        if "EKRAN" in lines:
            rows = [l.split("\t") for l in lines[lines.index("EKRAN") + 1:]]
            return [{"text": x[0], "content-desc": x[1], "bounds": x[2]} for x in rows if len(x) == 3]
        time.sleep(1)
    return []

def dur(message):
    """Testi bitirir; ekran okunamadıysa uygulamanın o sırada ne yaptığını da yazar."""
    shot("hata")
    seen = nodes()
    print("GÖRÜNENLER:", [n.get("text") for n in seen if n.get("text")])
    if not seen:
        print("OKUMA:", last_dump.strip()[:300])
        events = adb("shell", "timeout 6 uiautomator events 2>&1").splitlines()
        kinds = collections.Counter(
            " ".join(re.findall(r"(?:EventType|ClassName|ContentChangeTypes|PackageName): [^;\]]*", l)) or l[:120] for l in events
        )
        print(f"OLAYLAR ({len(events)}):", *kinds.most_common(6), sep="\n  ")
        adb("root")
        time.sleep(3)
        adb("wait-for-device")
        pid = adb("shell", "pidof", PKG).strip()
        trace = adb("shell", f"debuggerd -j {pid} 2>&1")
        at = trace.find('"main"')
        print("ANA İŞ PARÇACIĞI:", trace[at:at + 1500] if at >= 0 else trace[:500])
        print("İŞLEMCİ:", *adb("shell", "top -b -n 1 -m 6").splitlines()[-6:], sep="\n  ")
    sys.exit(message)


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
        dur(f"Bulunamadı: {pattern}")
    adb("shell", "input", "tap", *map(str, at))
    time.sleep(1.5)
    return True


def hold(pattern):
    at = find(pattern)
    if not at:
        dur(f"Bulunamadı: {pattern}")
    adb("shell", "input", "swipe", *map(str, at + at), "900")
    time.sleep(1.5)


def expect(pattern, seconds=20):
    if not find(pattern, seconds):
        dur(f"Beklenen görünmedi: {pattern}")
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
# Yavaş emülatörde başka uygulamaların "yanıt vermiyor" penceresi ekranı kapatmasın.
adb("shell", "settings", "put", "global", "hide_error_dialogs", "1")
tap(r"^Wait$", 2, optional=True)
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

# Tek video sırayı kendiliğinden başlatır; 720p videoda 1080p düğmesi soluk olmalı.
tap("sessiz_720p")
expect("Paylaşmaya Hazırla")
expect("Sadece sesi çıkar")
tap("En iyi sıkıştırma")
expect("Video zaten 1080p")
shot("secenekler")
tap("^Kaynak$")
tap(r"(?i)^(allow|izin ver)$", 8, optional=True)
expect(r"^%\d+$", 40)
shot("kendi-basladi")
back()

# Çalışan sıraya toplu ekleme
hold("hdr_hlg")
tap("dikey_720p60")
expect("^2 video")
shot("toplu-secim")
tap("^1080p$")
expect(r"Sıra · [23] video", 40)
shot("sira")
expect(r"^%\d+$", 40)
tap("^Duraklat$")
expect("^Devam et$")
time.sleep(2)
state = adb("shell", "ps -A -o S,ARGS | grep libffmpeg.so | grep -v grep").strip()
print("duraklatılmış süreç:", state)
assert all(l.split()[0] == "T" for l in state.splitlines() if "/sh" not in l), state
shot("duraklatildi")
tap("^Devam et$")
back()

# Araya giren paylaşım: sıra bekler, sonra kendiliğinden sürer.
tap("uzun_4dk")
tap("Paylaşmaya Hazırla")
expect("bitince kaldığı yerden", 30)
shot("araya-giren")
expect("Paylaşmaya hazır", 900)
shot("paylasim-bitti")
expect(r"Biten orijinalleri sil \(3 video", 900)
shot("sira-bitti")
tap("Biten orijinalleri sil")
time.sleep(3)
shot("sistem-onayi")
tap(r"(?i)^(allow|delete|move to trash)$")
time.sleep(4)
assert not find("Biten orijinalleri sil", 3), "Orijinaller silinmedi"
shot("silindi")

# Paylaşım ekranında hangi uygulamaların çıktığı emülatöre göre değişir; bulunursa dönüşte silme sorusu denenir.
tap("^Paylaş$")
time.sleep(4)
shot("paylas-ekrani")
if tap(r"(?i)^(messages|gmail|bluetooth|drive|photos)$", 6, optional=True):
    time.sleep(3)
    adb("shell", "am", "start", "-n", ACTIVITY)
    expect("Sıkıştırılmış video silinsin mi", 20)
    shot("silme-sorusu")
    tap("^Hayır$")
    expect("Sıkıştırılmışı sil")
else:
    print("UYARI: paylaşım hedefi bulunamadı, silme sorusu denenmedi")
    back()
back()

tap("yatay_1080p")
tap("Sadece sesi çıkar")
expect("Ses kaydedildi", 60)
back()
time.sleep(2)
shot("liste-son")
names = [n.get("text") for n in nodes()]
assert not any("_paylas" in t or "_eniyi" in t or "sessiz" in t for t in names), names
tap("^Küçültülenler$")
expect("uzun_4dk_paylas")
expect("sessiz_720p_eniyi")
expect("yatay_1080p_ses")
shot("kucultulenler")
adb("shell", "cmd", "uimode", "night", "yes")
time.sleep(3)
shot("kucultulenler-koyu")
back()

# Uygulama öldürülse de sıra kaybolmaz; telefon açılınca izin bildirimi gelir, iş kendiliğinden başlamaz.
tap("yatay_1080p")
tap("En iyi sıkıştırma")
tap("^Kaynak$")
expect("Sıra · 1 video")
adb("shell", "am", "force-stop", PKG)
adb("root")
time.sleep(3)
adb("wait-for-device")
print(adb("shell", "am", "broadcast", "-a", "android.intent.action.BOOT_COMPLETED", "-f", "0x20", "-p", PKG))
time.sleep(5)
notes = adb("shell", "dumpsys", "notification", "--noredact")
assert "Sırada 1 video bekliyor" in notes, "Yeniden başlatma bildirimi yok"
assert "libffmpeg" not in adb("shell", "ps -A -o ARGS | grep -v grep"), "Sıra izinsiz başladı"
adb("shell", "am", "start", "-n", ACTIVITY)
expect("Sırada 1 video", 40)
shot("sira-korundu")
print(adb("shell", "ls", "-l", "/sdcard/Movies/VideoKucultucu", "/sdcard/Music/VideoKucultucu", "/sdcard/DCIM/Camera"))
anr = [l for l in adb("logcat", "-d", "-b", "events").splitlines() if "am_anr" in l and PKG in l]
if anr:
    sys.exit("UYGULAMA DONDU:\n" + "\n".join(anr))
crash = [l for l in adb("logcat", "-d", "-b", "crash").splitlines() if PKG in l]
if crash:
    sys.exit("ÇÖKME:\n" + "\n".join(crash))
print("ARAYÜZ TAMAM")
