#!/usr/bin/env bash
# Derlenen programı yayınlamadan önce çalıştırıp 8 ve 10 bit birer kısa video kodlatır.
set -euo pipefail
ABI=$1; BIN=app/src/main/jniLibs/$ABI/libffmpeg.so; RUN=()
[ "$ABI" = arm64-v8a ] && RUN=(qemu-aarch64-static -cpu max)
T=$(mktemp -d)
for b in yuv420p yuv420p10le; do
  ffmpeg -v error -y -f lavfi -i testsrc2=size=320x180:rate=30:duration=1 -f lavfi -i sine=440:duration=1 -pix_fmt $b -c:v libx264 -c:a aac "$T/$b.mp4"
  "${RUN[@]}" "$BIN" -hide_banner -nostdin -v error -i "$T/$b.mp4" -map 0:V:0 -map 0:a:0 -vf 'format=pix_fmts=yuv420p|yuv420p10le' \
    -c:v libx265 -preset slow -crf 22 -tag:v hvc1 -c:a copy -f mp4 "$T/o-$b.mp4"
  ffprobe -v error -count_frames -show_entries stream=codec_name,pix_fmt,nb_read_frames -of csv=p=0 "$T/o-$b.mp4"
  ffprobe -v error -select_streams v -count_frames -show_entries stream=codec_name,pix_fmt,nb_read_frames -of csv=p=0 "$T/o-$b.mp4" | grep -q "^hevc,$b,30"
  ffmpeg -v error -i "$T/$b.mp4" -i "$T/o-$b.mp4" -lavfi '[0:v][1:v]ssim=stats_file=-' -f null - | awk '{split($6,a,":"); s+=a[2]; n++} END {print "SSIM", s/n; exit !(s/n > 0.97)}'
done
echo "$ABI programı çalışıyor"
