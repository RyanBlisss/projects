#!/usr/bin/env python3
"""
Concurrent product crawler for the authorized website rebuild.

Designed to run with pipeline/crawl_all.py.

- No robots.txt crawl delay.
- No artificial delay between successful requests.
- Supports 10–20 independent workers.
- Preserves existing records and downloads.
- Stops on HTTP 429/503.
"""

import html
import json
import os
import re
import sys
import time
import urllib.error
import urllib.request
from html.parser import HTMLParser

ROOT = "/Users/tomastaraba/projekty/EuroMince-search/raw"

UA = "EuroMince-search/0.2 (authorized catalog capture for site rebuild)"

WORKERS = int(sys.argv[1]) if len(sys.argv) > 1 else 1
WORKER = int(sys.argv[2]) if len(sys.argv) > 2 else 0

STOP_FILE = os.path.join(ROOT, "STOP")
PHOTO_SIZE = "medium_default"

PRODUCT_RE = re.compile(r"^https://www\.euromince\.sk/sk/[^/]+/(\d+)-[^/]+\.html$")


class RateLimited(Exception):
    """Server returned HTTP 429 or 503."""


def log(line):
    with open(os.path.join(ROOT, "crawl.log"), "a", encoding="utf-8") as f:
        f.write(f"{time.strftime('%H:%M:%S')} [worker {WORKER}] {line}\n")


def get(url, attempts=4):
    """
    Fetch a URL without an artificial delay.

    Keeps retry backoff for network failures.
    Stops immediately if the server returns 429 or 503.
    """

    for attempt in range(1, attempts + 1):
        if os.path.exists(STOP_FILE):
            raise InterruptedError("Crawler stopped")

        request = urllib.request.Request(url, headers={"User-Agent": UA})

        try:
            with urllib.request.urlopen(request, timeout=60) as response:
                return response.read()

        except urllib.error.HTTPError as error:
            if error.code == 404:
                return None

            if error.code in (429, 503):
                raise RateLimited(f"HTTP {error.code} for {url}")

            log(f"HTTP {error.code} for {url}, attempt {attempt}")

            wait = 60 * attempt

        except OSError as error:
            log(f"{type(error).__name__} for {url}, attempt {attempt}")

            wait = 60 * attempt

        if attempt < attempts:
            time.sleep(wait)

    raise RuntimeError(f"No usable response for {url}")


class ProductParser(HTMLParser):
    """Extract product JSON and breadcrumb categories."""

    def __init__(self):
        super().__init__()

        self.product_json = None
        self.trail = []

        self._nav_depth = 0
        self._in_span = False

    def handle_starttag(self, tag, attrs):
        attributes = dict(attrs)

        if tag == "div" and attributes.get("id") == "product-details":
            self.product_json = attributes.get("data-product")

        if tag == "nav" and "breadcrumb" in (attributes.get("class") or "").split():
            self._nav_depth = 1

        elif tag == "nav" and self._nav_depth:
            self._nav_depth += 1

        if tag == "span" and self._nav_depth:
            self._in_span = True
            self.trail.append("")

    def handle_endtag(self, tag):
        if tag == "span":
            self._in_span = False

        if tag == "nav" and self._nav_depth:
            self._nav_depth -= 1

    def handle_data(self, data):
        if self._in_span:
            self.trail[-1] += data


def parse_product(body):
    parser = ProductParser()
    parser.feed(body.decode("utf-8"))

    product = json.loads(parser.product_json)

    trail = [text.strip() for text in parser.trail if text.strip()]

    return product, trail[1:-1]


def clean_text(markup):
    text = re.sub(r"<[^>]+>", " ", markup or "")

    return " ".join(html.unescape(text).split()) or "none"


def text_record(pid, product, categories, photos):
    lines = [
        f"product_id: {pid}",
        f"url: {product['link']}",
        "status: ok",
        f"name: {product['name']}",
        f"reference: {product.get('reference') or 'none'}",
        f"categories: {', '.join(categories) or 'none'}",
        f"price_eur: {product.get('price_amount')}",
        f"availability: {product.get('availability_message') or 'none'}",
        f"description_on_page: {clean_text(product.get('description'))}",
        "facts:",
    ]

    lines += [
        f"- {feature['name']}: {feature['value']}"
        for feature in product.get("features", [])
    ]

    lines.append("photos:")

    lines += [f"- {path}" for path in photos]

    return lines


def write_text(pid, lines):
    path = os.path.join(ROOT, "text", f"{pid}.txt")

    with open(path + ".tmp", "w", encoding="utf-8") as f:
        f.write("\n".join(lines) + "\n")

    os.replace(path + ".tmp", path)


def crawl_product(url):
    match = PRODUCT_RE.match(url)

    if not match:
        raise ValueError(f"Invalid product URL: {url}")

    pid = int(match.group(1))

    text_path = os.path.join(ROOT, "text", f"{pid}.txt")

    # Already captured: skip.
    if os.path.exists(text_path):
        return "done"

    body = get(url)

    if body is None:
        write_text(
            pid,
            [
                f"product_id: {pid}",
                f"url: {url}",
                "status: 404, the sitemap lists this URL but the page is gone",
            ],
        )

        return "404"

    try:
        product, categories = parse_product(body)

    except (TypeError, ValueError, KeyError, AttributeError) as error:
        write_text(
            pid,
            [
                f"product_id: {pid}",
                f"url: {url}",
                f"status: parse error, {error}",
            ],
        )

        return "parse error"

    photos = []

    for number, image in enumerate(product.get("images", []), start=1):
        if os.path.exists(STOP_FILE):
            raise InterruptedError("Crawler stopped")

        photo_url = image.get("bySize", {}).get(PHOTO_SIZE, {}).get("url")

        if not photo_url:
            continue

        photo = get(photo_url)

        if photo is None:
            continue

        photo_path = os.path.join(ROOT, "images", f"{pid}-{number}.jpg")

        # Atomic image write.
        temp_path = photo_path + f".{WORKER}.tmp"

        with open(temp_path, "wb") as f:
            f.write(photo)

        os.replace(temp_path, photo_path)

        photos.append(photo_path)

    write_text(pid, text_record(pid, product, categories, photos))

    return f"ok, {len(photos)} photos"


def main():
    os.makedirs(os.path.join(ROOT, "text"), exist_ok=True)

    os.makedirs(os.path.join(ROOT, "images"), exist_ok=True)

    crawl_list = os.path.join(ROOT, "sitemap", "crawl-list.txt")

    with open(crawl_list, encoding="utf-8") as f:
        urls = [line.strip() for line in f if line.strip()]

    log(f"# run started, {len(urls)} products listed, {WORKERS} workers")

    failures_in_a_row = 0

    try:
        for index, url in enumerate(urls, start=1):
            # Distribute products between workers.
            if (index - 1) % WORKERS != WORKER:
                continue

            if os.path.exists(STOP_FILE):
                log("# stop file found, worker exiting")

                return

            try:
                status = crawl_product(url)

                failures_in_a_row = 0

            except RateLimited:
                raise

            except InterruptedError:
                return

            except Exception as error:
                status = f"error: {error}"

                failures_in_a_row += 1

                if failures_in_a_row >= 5:
                    log("# stopped after five failed products in a row")

                    return

            if status != "done":
                log(f"{index}\t{url}\t{status}")

            if index % 100 == 0:
                log(f"# {index} of {len(urls)}")

        log("# run finished")

    except RateLimited as error:
        with open(STOP_FILE, "w"):
            pass

        log(f"# stopped: server requested slowdown ({error}). STOP file written.")


if __name__ == "__main__":
    main()
