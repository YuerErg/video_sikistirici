#!/usr/bin/env bash
# Derlenen programı yayınlamadan önce çalıştırıp 8 ve 10 bit birer kısa video kodlatır.
set -euo pipefail
ABI=$1; BIN=app/src/main/jniLibs/$ABI/libffmpeg.so; RUN=()
[ "$ABI" = arm64-v8a ] && RUN=(qemu-aarch64 -cpu max)
T=$(mktemp -d)
for b in yuv420p yuv420p10le; do
  ffmpeg -v error -y -f lavfi -i testsrc2=size=320x180:rate=30:duration=1 -f lavfi -i sine=440:duration=1 -pix_fmt $b -c:v libx264 -c:a aac "$T/$b.mp4"
  "${RUN[@]}" "$BIN" -hide_banner -nostdin -v error -i "$T/$b.mp4" -map 0:V:0 -map 0:a:0 -vf 'format=pix_fmts=yuv420p|yuv420p10le' \
    -c:v libx265 -preset slow -crf 22 -tag:v hvc1 -c:a copy -f mp4 "$T/o-$b.mp4"
  ffprobe -v error -count_frames -show_entries stream=codec_name,pix_fmt,nb_read_frames -of csv=p=0 "$T/o-$b.mp4"
  ffprobe -v error -select_streams v -count_frames -show_entries stream=codec_name,pix_fmt,nb_read_frames -of csv=p=0 "$T/o-$b.mp4" | grep -q "^hevc,$b,30"
  ffmpeg -v error -i "$T/$b.mp4" -i "$T/o-$b.mp4" -lavfi '[0:v][1:v]ssim=stats_file=-' -f null - | awk '{split($5,a,":"); s+=a[2]; n++} END {print "SSIM", s/n; exit !(s/n > 0.97)}'
done
# Uygulamanın kullandığı küçültme ve kalite ölçümü bizim programda da çalışmalı.
"${RUN[@]}" "$BIN" -hide_banner -nostdin -v error -i "$T/yuv420p.mp4" -map 0:V:0 \
  -vf "scale=w='if(lt(iw,ih),90,-2)':h='if(lt(iw,ih),-2,90)':flags=lanczos,format=pix_fmts=yuv420p|yuv420p10le" \
  -c:v libx265 -preset slow -crf 22 -f mp4 "$T/kucuk.mp4"
ffprobe -v error -select_streams v -show_entries stream=width,height -of csv=p=0 "$T/kucuk.mp4" | grep -q '^160,90'
AYNI='setpts=PTS-STARTPTS,fps=30.000,scale=320:180,format=yuv420p'
"${RUN[@]}" "$BIN" -hide_banner -nostdin -v error -i "$T/kucuk.mp4" -i "$T/yuv420p.mp4" \
  -lavfi "[0:v]$AYNI[a];[1:v]$AYNI[b];[a][b]ssim=stats_file=-:shortest=1" -an -f null - > "$T/olcum.txt"
[ "$(grep -c ' Y:0\.' "$T/olcum.txt")" -ge 29 ] || { echo "SSIM ölçümü çalışmadı"; cat "$T/olcum.txt"; exit 1; }
echo "$ABI programı çalışıyor"
