# EuroMince-search

A search index for the coins sold on [euromince.sk](https://www.euromince.sk). Each coin has a name, its facts, its categories, and a description. The description says what the coin looks like, so a search for "horse" or "stars" finds the right coin.

## Pipeline

1. Capture. The crawler reads each product page and its medium photos, one request every five seconds, as robots.txt asks. It writes one text record per product to `raw/text/` and the photos to `raw/images/`. Accessories and supplies are skipped by category.
2. Research. The product list is cut into slices of 50 in `slices/`. One research agent per slice writes `research/NNNN.md`, one block per product. A block says whether the product is a coin, and it describes a coin from its photos.
3. Write. Each writer agent takes two research files and writes `data/NNNN.json` for each one.
4. Merge. All `data/NNNN.json` files merge into `coins.json`, with duplicates removed by `product_id`. The merge script checks every file against the schema first, and it writes nothing if a check fails.

The instructions for the research and writer agents live in `prompts/`.

## Schema

Each data file holds a JSON array of coin objects. Every object has these keys. A value the source does not show is `null`. Do not guess a value.

```json
{
  "product_id": "number, the number at the start of the product URL",
  "name": "string, the product name as the site writes it",
  "url": "string, the product page URL",
  "categories": ["string, each category the product is listed under"],
  "info": {
    "country": "string or null",
    "denomination": "string or null, for example 1 euro",
    "year": "number or null, the issue year",
    "metal": "string or null, as the source lists it",
    "quality": "string or null, for example UNC, BU or proof",
    "mintage": "number or null, the number of pieces minted",
    "price_eur": "number or null, the price on the day of research"
  },
  "description": "string, see Description below"
}
```

Product URLs look like `https://www.euromince.sk/sk/{category}/{product_id}-{name-slug}.html`. The product ID is the number that starts the last part of the URL.

## Research notes

Each research file holds one block per product, in slice order. A coin block looks like this:

```text
product_id: the number from the product URL
is_coin: yes
url: the product page URL
name: the name as the site writes it
categories: the category names, separated by commas
facts: each label and value the site lists, copied exactly, one per line
shop_text: the shop's own description, or none
obverse: the front of the coin, in English
reverse: the back of the coin, in English
shape_and_finish: shape, metal or color, relief, and any special finish, in English
not_shown: the fields the site does not list
```

A product that is not a coin gets a short block with `is_coin: no` and a reason. The writers skip those. The writers read the notes and the price line of each text record, so a fact missing from both cannot reach the JSON.

Keep the site's labels and names in Slovak. Describe only what the photos show or what the shop's text says.

## Description

The description is one paragraph of three to five sentences, in English. Search runs against this text, so it covers:

- The categories, written out in words.
- The country, denomination, year, and quality.
- The Slovak name, as the site writes it, so Slovak queries match too.
- The shape, the metal or color, and any special finish.
- The front (obverse) and back (reverse) designs. Name the people, animals, buildings, symbols, stars, and text on each side.

Write plain sentences. Do not open with filler, and do not write about the shop's wording or spelling. Follow the unslop writing rules.

## Scope

In scope: every coin product. That covers commemorative, circulation, BU, proof, colored, and fantasy coins, sets, and coins from other countries. A set is one product, so its description names the coins in the set. A product listed under several categories gets one entry with all of its categories.

Out of scope: accessories, albums, cases, capsules, stickers, magnifiers, cleaning liquids, tokens, catalogs, and other collecting supplies. The crawl skips these by category name: album-lindner, album-numis, album-optima, album-vista, album-grande, album-publica, minialbumy, kapsule, plastove-kazety, kozene-kazety, drevene-kazety, nalepky, lupy, cistiace-kvapaliny, prislusenstvo, zbieram-ine, zbieram-2-euro, zbieram-sady, katalogy-minci, and zetony.

## Status

The Slovak sitemap lists 10,680 product URLs. After the category filter, 10,244 remain. The full crawl started on 2026-11-18.

The crawler identifies itself as EuroMince-search and waits five seconds between requests. It stops if robots.txt changes. The site's robots.txt blocks AI crawlers by name and marks AI and scraper bots as fully blocked (added 2026-04-24). The site owner should know that a crawl ran.
