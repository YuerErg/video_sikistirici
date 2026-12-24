#!/usr/bin/env bash
# Emülatör testleri için örnek videolar üretir.
set -euo pipefail
mkdir -p videolar && cd videolar
F="ffmpeg -hide_banner -loglevel error -y"
SRC() { echo "testsrc2=size=$1:rate=$2:duration=$3,noise=alls=12:allf=t"; }
$F -f lavfi -i "$(SRC 1920x1080 30 6)" -f lavfi -i "sine=440:duration=6" -pix_fmt yuv420p -c:v libx264 -preset veryfast -b:v 18M -c:a aac -b:a 192k yatay_1080p.mp4
$F -f lavfi -i "$(SRC 1280x720 60 3)" -f lavfi -i "sine=300:duration=3" -pix_fmt yuv420p -c:v libx264 -preset veryfast -b:v 12M -c:a aac tmp.mp4
$F -display_rotation 90 -i tmp.mp4 -c copy dikey_720p60.mp4; rm tmp.mp4
$F -f lavfi -i "$(SRC 1280x720 30 3)" -pix_fmt yuv420p -c:v libx264 -preset veryfast -b:v 8M sessiz_720p.mp4
$F -f lavfi -i "$(SRC 1280x720 30 3)" -f lavfi -i "sine=500:duration=3" -pix_fmt yuv420p10le -c:v libx265 -preset veryfast -b:v 10M -tag:v hvc1 \
  -x265-params "log-level=error:colorprim=bt2020:transfer=arib-std-b67:colormatrix=bt2020nc" -color_primaries bt2020 -color_trc arib-std-b67 -colorspace bt2020nc -c:a aac hdr_hlg.mp4
$F -f lavfi -i "testsrc2=size=640x360:rate=30:duration=6" -f lavfi -i "sine=600:duration=6" -pix_fmt yuv420p -c:v libx264 -b:v 300k -c:a libopus kucuk_360p.mkv
$F -f lavfi -i "$(SRC 1280x720 30 240)" -f lavfi -i "sine=440:duration=240" -pix_fmt yuv420p -c:v libx264 -preset ultrafast -b:v 4500k -c:a aac uzun_4dk.mp4
$F -f lavfi -i "$(SRC 3840x2160 30 2)" -f lavfi -i "sine=440:duration=2" -pix_fmt yuv420p -c:v libx264 -preset ultrafast -b:v 40M -c:a aac dortk_2sn.mp4
ls -l
