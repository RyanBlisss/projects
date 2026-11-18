# EuroMince-search

A search index for the coins sold on [euromince.sk](https://www.euromince.sk). Each coin has a name, its facts, its categories, and a description. The description says what the coin looks like, so a search for "horse" or "stars" finds the right coin.

## Pipeline

1. Research. Four agents each take one part of the catalog. Each writes notes to `research/part-1.md` through `research/part-4.md`. The notes list every fact the source shows for each coin, its category path, and what both sides of the coin show.
2. Write. Four agents each read their matching research file and write `data/part-1.json` through `data/part-4.json`. All four use the schema below.
3. Merge. The four data files merge into `coins.json`, with duplicates removed by `product_id`.

## Research notes

Each research file holds one block per product, in `product_id` order. The writers read these notes and the price line in each text file, so a fact missing from both cannot reach the JSON. A block looks like this:

```text
product_id: the number from the product URL
url: the product page URL
name: the name as the site writes it
categories: the category names, separated by commas
facts: each label and value the site lists, copied exactly, one per line
obverse: the front of the coin, in English. Name each motif, figure, symbol, and text.
reverse: the back of the coin, in English.
shape_and_finish: shape, metal or color, relief, and any special finish, in English.
not_shown: the fields the site does not list
```

Keep the site's labels and names in Slovak. Describe only what the page text or the coin photos show.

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

## Description

The description is one paragraph of three to six sentences, in English. Search runs against this text, so it covers:

- The categories, written out in words.
- The country, denomination, year, and quality.
- The Slovak name, as the site writes it, so Slovak queries match too.
- The shape, the metal or color, and any special finish.
- The front (obverse) and back (reverse) designs. Name the people, animals, buildings, symbols, stars, and text on each side.

Write plain sentences. Follow the unslop writing rules.

## Scope

In scope: every coin product. That covers commemorative, circulation, BU, proof, colored, and fantasy coins, and coins from other countries. A set is one product, so its description names the coins in the set. A product listed under several categories gets one entry with all of its categories.

Out of scope: accessories, albums, cases, and other collecting supplies.

## Status

The Slovak sitemap lists 10,680 product URLs, most of them coins. A 12-coin pilot is merged into `coins.json`. The full run waits on one decision: a catalog export from the site owner, or a crawl at the robots.txt delay of five seconds per request. The site's robots.txt blocks AI crawlers by name and marks AI and scraper bots as fully blocked (added 2026-04-24).
