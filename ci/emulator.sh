#!/usr/bin/env bash
# Emülatör açıkken çalışır: motor testleri (debug) + gerçek APK ile arayüz turu.
set -uo pipefail
mkdir -p sonuc
adb logcat -G 16M; adb logcat -c
# Emülatör "açıldı" dedikten sonra ortak depolama hâlâ bağlanmamış olabiliyor; o sırada
# kopyalanan dosyalar galeriye hiç eklenmiyor.
say() { adb shell content query --uri content://media/external/video/media --projection _display_name 2>/dev/null | grep -c '^Row'; }
beklenen=$(ls videolar | wc -l)
for i in $(seq 1 30); do adb shell content query --uri content://media/external/video/media 2>&1 | grep -qiE '^Row|No result' && break; sleep 3; done
adb shell mkdir -p /sdcard/DCIM/Camera
for f in videolar/*; do
  adb push -q "$f" /sdcard/DCIM/Camera/
done
for i in $(seq 1 10); do
  for f in videolar/*; do
    adb shell am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d "file:///sdcard/DCIM/Camera/$(basename "$f")" >/dev/null
    adb shell "mv /sdcard/DCIM/Camera/$(basename "$f") /sdcard/DCIM/Camera/x_$(basename "$f") && mv /sdcard/DCIM/Camera/x_$(basename "$f") /sdcard/DCIM/Camera/$(basename "$f")"
  done
  sleep 4
  echo "galeride $(say) / $beklenen"; [ "$(say)" -ge "$beklenen" ] && break
done | tee sonuc/galeri.txt
# Gönderim başlığında [arayuz] varsa uzun kodlama testleri atlanır.
if [[ "${BASLIK:-}" == *"[arayuz]"* ]]; then echo atlandı > sonuc/test.txt; T=0
else gradle connectedDebugAndroidTest > sonuc/test.txt 2>&1; T=$?; fi
grep -E "FAILED|Error|Exception:|Tests " sonuc/test.txt | cut -c1-400 | head -40
adb logcat -d -s SONUC X265:E Compressor:E Ffmpeg:E ShareMaker:I | cut -c1-600 | tee sonuc/gunluk.txt
# Ekran okuyucu (ci/Oku.java)
mkdir -p oku
javac --release 11 -cp "$(ls -d "$ANDROID_HOME"/platforms/android-3* | sort -V | tail -1)/android.jar" -d oku ci/Oku.java \
  && "$(ls -d "$ANDROID_HOME"/build-tools/* | sort -V | tail -1)/d8" --min-api 26 --output oku/oku.jar oku/Oku.class \
  && adb push -q oku/oku.jar /data/local/tmp/oku.jar || echo "Ekran okuyucu hazırlanamadı"
adb uninstall com.yuererg.videosikistirici >/dev/null 2>&1
adb logcat -c
timeout 2400 python3 -u ci/arayuz.py app/build/outputs/apk/release/app-release.apk sonuc 2>&1 | tee sonuc/arayuz.txt; U=${PIPESTATUS[0]}
[ $U = 0 ] || adb logcat -d -v time '*:W' | grep -iE "videosikistirici|AndroidRuntime|MediaProvider" | tail -60 | cut -c1-300 | tee sonuc/arayuz-gunluk.txt
# Ekran görüntüleri günlüğe küçük JPEG olarak yazılır.
for f in sonuc/*.png; do echo "@@$(basename "$f" .png) $(ffmpeg -v error -i "$f" -vf scale=400:-1 -q:v 7 -f mjpeg - | base64 -w0)"; done
python3 ci/bildir.py
echo "motor=$T arayuz=$U"
exit $((T + U))
