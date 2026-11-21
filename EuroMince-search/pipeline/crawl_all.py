#!/usr/bin/env python3
"""Launch 10–20 concurrent crawl workers for the authorized site rebuild.

No robots.txt delay or artificial startup staggering.
The actual crawler (crawl_full_v2.py) handles requests and saving.

Run from the project folder:

    caffeinate -i python3 pipeline/crawl_all.py

Or choose the worker count:

    caffeinate -i python3 pipeline/crawl_all.py 10
    caffeinate -i python3 pipeline/crawl_all.py 15
    caffeinate -i python3 pipeline/crawl_all.py 20

Stop with Ctrl-C. Existing downloaded products are preserved.
Run again later to resume.
"""

import os
import signal
import subprocess
import sys
import time

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))

SCRIPT = os.path.join(ROOT, "pipeline", "crawl_full_v2.py")
STOP_FILE = os.path.join(ROOT, "raw", "STOP")
TEXT_DIR = os.path.join(ROOT, "raw", "text")
CRAWL_LIST = os.path.join(ROOT, "raw", "sitemap", "crawl-list.txt")

DEFAULT_WORKERS = 20
MAX_WORKERS = 20
REPORT_SECONDS = 30


def running_workers():
    """Check whether another crawler is already running."""
    result = subprocess.run(
        ["pgrep", "-f", "[c]rawl_full_v2.py"],
        capture_output=True,
        text=True,
    )
    return result.stdout.split()


def saved_records():
    """Count completed product text files."""
    if not os.path.isdir(TEXT_DIR):
        return 0

    return sum(
        1
        for entry in os.scandir(TEXT_DIR)
        if entry.is_file() and entry.name.endswith(".txt")
    )


def get_worker_count():
    """Allow 10–20 workers, defaulting to 20."""
    if len(sys.argv) == 1:
        return DEFAULT_WORKERS

    if len(sys.argv) != 2:
        sys.exit("Usage: python3 pipeline/crawl_all.py [10-20]")

    try:
        workers = int(sys.argv[1])
    except ValueError:
        sys.exit("Worker count must be a number between 10 and 20.")

    if not 10 <= workers <= MAX_WORKERS:
        sys.exit("Worker count must be between 10 and 20.")

    return workers


def main():
    workers = get_worker_count()

    if not os.path.isfile(SCRIPT):
        sys.exit(f"Crawler script missing: {SCRIPT}")

    if not os.path.isfile(CRAWL_LIST):
        sys.exit(f"Crawl list missing: {CRAWL_LIST}")

    busy = running_workers()
    if busy:
        sys.exit(
            "Refusing to start, crawler workers already running: " + " ".join(busy)
        )

    os.makedirs(os.path.join(ROOT, "raw"), exist_ok=True)
    os.makedirs(TEXT_DIR, exist_ok=True)

    if os.path.exists(STOP_FILE):
        os.remove(STOP_FILE)

    with open(CRAWL_LIST, encoding="utf-8") as f:
        total = sum(1 for line in f if line.strip())

    if total == 0:
        sys.exit("Crawl list is empty.")

    saved = saved_records()

    print("=" * 65)
    print("EUROMINCE HIGH-SPEED CRAWLER")
    print("=" * 65)
    print(f"Workers:          {workers}")
    print("Startup delay:    0 seconds")
    print("Request delay:    Controlled by crawl_full_v2.py")
    print(f"Products listed:  {total:,}")
    print(f"Already saved:    {saved:,}")
    print(f"Progress:         {100 * saved / total:.1f}%")
    print("=" * 65, flush=True)

    children = []
    stopping = False

    def stop(*_):
        nonlocal stopping

        if stopping:
            return

        stopping = True

        # Tell every worker to stop.
        with open(STOP_FILE, "w"):
            pass

        print("\nStopping all workers...", flush=True)

        for child in children:
            if child.poll() is None:
                child.terminate()

        print("Stop requested. Saved products preserved.", flush=True)

    signal.signal(signal.SIGINT, stop)
    signal.signal(signal.SIGTERM, stop)

    # Start all workers immediately, without staggering.
    for worker in range(workers):
        if stopping or os.path.exists(STOP_FILE):
            break

        log_path = os.path.join(ROOT, "raw", f"worker-{worker}.out")

        with open(log_path, "a", encoding="utf-8") as log:
            child = subprocess.Popen(
                [
                    sys.executable,
                    "-I",
                    SCRIPT,
                    str(workers),
                    str(worker),
                ],
                stdin=subprocess.DEVNULL,
                stdout=log,
                stderr=subprocess.STDOUT,
            )

        children.append(child)

        print(
            f"Worker {worker + 1}/{workers} started (PID {child.pid})",
            flush=True,
        )

    last_time = time.monotonic()
    last_saved = saved

    try:
        while any(child.poll() is None for child in children):
            time.sleep(1)

            now = time.monotonic()

            if now - last_time >= REPORT_SECONDS:
                saved = saved_records()

                alive = sum(child.poll() is None for child in children)

                elapsed_minutes = (now - last_time) / 60
                per_minute = (
                    (saved - last_saved) / elapsed_minutes if elapsed_minutes > 0 else 0
                )

                percent = 100 * saved / total

                print(
                    f"{time.strftime('%H:%M:%S')} | "
                    f"{saved:,}/{total:,} saved "
                    f"({percent:.1f}%) | "
                    f"{per_minute:.0f} new/min | "
                    f"{alive}/{workers} workers alive",
                    flush=True,
                )

                last_time = now
                last_saved = saved

    except KeyboardInterrupt:
        stop()

    finally:
        if stopping:
            for child in children:
                if child.poll() is None:
                    child.terminate()

        for child in children:
            try:
                child.wait(timeout=10)
            except subprocess.TimeoutExpired:
                child.kill()
                child.wait()

    final_saved = saved_records()

    print("\n" + "=" * 65)
    print("CRAWL FINISHED")
    print("=" * 65)
    print(f"Products listed: {total:,}")
    print(f"Products saved:  {final_saved:,}")
    print(f"Completion:      {100 * final_saved / total:.1f}%")

    failed = [
        (index, child.returncode)
        for index, child in enumerate(children)
        if child.returncode != 0
    ]

    if failed and not stopping:
        print(f"\nWARNING: {len(failed)} workers exited abnormally.")

        for worker, code in failed:
            print(f"Worker {worker}: exit code {code}")

    print("All workers exited.", flush=True)


if __name__ == "__main__":
    main()
