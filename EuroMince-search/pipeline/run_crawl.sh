#!/bin/bash
# Runs the ten crawl workers in one tracked background task.
#
# The crawler is polite: robots.txt asks for a five second gap between
# requests. Each worker waits fifty seconds between its own requests, so ten
# workers together make one request every five seconds. Startups are staggered
# five seconds apart for the same reason.
#
# Stop the task once, from the background panel. Stopping it writes raw/STOP
# and signals every worker, so nothing restarts on its own.

set -u

cd "$(dirname "$0")/.." || exit 1
ROOT="$PWD"
SCRIPT="$ROOT/pipeline/crawl_full_v2.py"
WORKERS=10
TOTAL=$(grep -c . raw/sitemap/crawl-list.txt)
pids=()

if [ ! -f "$SCRIPT" ]; then
    echo "crawler script missing: $SCRIPT"
    exit 1
fi

running=$(pgrep -f '[c]rawl_full_v2.py' | tr '\n' ' ')
if [ -n "$running" ]; then
    echo "refusing to start, workers are already running: $running"
    exit 1
fi

cleanup() {
    touch raw/STOP
    for pid in "${pids[@]:-}"; do
        kill "$pid" 2>/dev/null
    done
    echo "stopped, raw/STOP written"
}
trap cleanup INT TERM

rm -f raw/STOP
echo "starting $WORKERS workers, $TOTAL products listed"

for i in $(seq 0 $((WORKERS - 1))); do
    /usr/bin/python3 -I "$SCRIPT" "$WORKERS" "$i" </dev/null >>"raw/worker-$i.out" 2>&1 &
    pids+=($!)
    sleep 5
done

echo "workers running: ${pids[*]}"

waiter_pid=""
wait_for_workers() { wait; }
wait_for_workers &
waiter_pid=$!

while kill -0 "$waiter_pid" 2>/dev/null; do
    sleep 300
    echo "$(date +%H:%M) $(ls raw/text | wc -l | tr -d ' ') of $TOTAL records, $(pgrep -f '[c]rawl_full_v2' | wc -l | tr -d ' ') workers alive"
done
wait "$waiter_pid"

echo "all workers exited"
