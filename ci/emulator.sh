#!/usr/bin/env bash
# Emülatör açıkken çalışır: motor testleri (debug) + gerçek APK ile arayüz turu.
set -uo pipefail
mkdir -p sonuc
adb logcat -G 16M; adb logcat -c
adb shell mkdir -p /sdcard/DCIM/Camera
for f in videolar/*; do adb push -q "$f" /sdcard/DCIM/Camera/; done
API=$(adb shell getprop ro.build.version.sdk | tr -d '\r')
for f in videolar/*; do
  adb shell am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d "file:///sdcard/DCIM/Camera/$(basename "$f")" >/dev/null
done
adb shell content call --method scan_volume --uri content://media --arg external_primary >/dev/null 2>&1
sleep 8
gradle connectedDebugAndroidTest --stacktrace > sonuc/test.txt 2>&1; T=$?
adb logcat -d -s SONUC > sonuc/sonuclar.txt
adb logcat -d -v time '*:W' Compressor:V Probe:V > sonuc/logcat-test.txt
cp -r app/build/outputs/androidTest-results/connected sonuc/junit 2>/dev/null
adb uninstall com.yuererg.videosikistirici >/dev/null 2>&1
adb logcat -c
timeout 900 python3 ci/arayuz.py app/build/outputs/apk/release/app-release.apk sonuc > sonuc/arayuz.txt 2>&1; U=$?
adb logcat -d -v time > sonuc/logcat-arayuz.txt
tail -40 sonuc/test.txt; cat sonuc/sonuclar.txt sonuc/arayuz.txt
echo "motor=$T arayuz=$U" | tee sonuc/durum.txt
exit $((T + U))
