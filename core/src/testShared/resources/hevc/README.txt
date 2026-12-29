testsrc.h265: one second of 320x240 at 30 fps, a keyframe every 15 frames, no B-frames,
VPS/SPS/PPS before each keyframe. Made with:
ffmpeg -f lavfi -i testsrc2=size=320x240:rate=30 -t 1 -pix_fmt yuv420p -c:v libx265 \
  -x265-params "keyint=15:bframes=0:log-level=error:repeat-headers=1" -f hevc testsrc.h265
