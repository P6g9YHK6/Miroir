#!/usr/bin/env bash
# Adds one run's marks (a line from ci-marks.py) to ci.jsonl on the perf-history branch, where the
# site reads them; keeps the last 300 lines. Another run may push meanwhile: tries three times.
#   scripts/ci-marks-push.sh marks.json
set -euo pipefail
line=$(tr -d '\n' < "$1")
[ -n "$line" ] || { echo "No marks"; exit 1; }
git config --global user.name P6g9YHK6
git config --global user.email 17877371+P6g9YHK6@users.noreply.github.com
dir="${RUNNER_TEMP:-/tmp}/ci-history"
for try in 1 2 3; do
    rm -rf "$dir"; git worktree prune
    if git fetch -q origin perf-history; then git worktree add -q --detach "$dir" FETCH_HEAD
    else git worktree add -q --orphan -b perf-history "$dir"; fi
    { [ -f "$dir/ci.jsonl" ] && tail -n 299 "$dir/ci.jsonl"; echo "$line"; } > "$dir/ci.new"
    mv "$dir/ci.new" "$dir/ci.jsonl"
    git -C "$dir" add ci.jsonl
    git -C "$dir" commit -q -m "CI marks of $(python3 -c 'import json,sys; d=json.loads(sys.argv[1]); print(d["source"], d["sha"][:7])' "$line")"
    git -C "$dir" push -q origin HEAD:perf-history && exit 0
    sleep $((try * 5))
done
exit 1
