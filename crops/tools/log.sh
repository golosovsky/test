#!/usr/bin/env bash
# A log from the phone, readable: the app's own lines and every error, with the time only.
#   tools/log.sh crops.log                  everything of the app
#   tools/log.sh crops.log pause clip       only these topics (README, "Logs")
#   tools/log.sh crops.log ffmpeg           FFmpeg: one line per run, and its own output
set -euo pipefail
f=$1; shift
line='^[0-9-]+ ([0-9:.]+) +[0-9]+ +[0-9]+ ([A-Z]) ([^ :]+) *: ?(.*)$'
if [ $# = 0 ]; then
  sed -nE "/ [EF] [^ ]+ *:/{s/$line/\1 \2 \3: \4/p;d};/ crops *:/s/$line/\1 \2 \4/p" "$f"
else
  topics=$(IFS='|'; echo "$*")
  sed -nE "s/$line/\1 \2 \3 \4/p" "$f" | grep -E "^[^ ]+ [A-Z] (crops ($topics):|($topics) )" | sed -E 's/^([^ ]+ [A-Z]) crops /\1 /'
fi
