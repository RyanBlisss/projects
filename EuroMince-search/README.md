# EuroMince-search

This project builds a search index for the coins sold on [euromince.sk](https://www.euromince.sk). Each entry will have a name, facts, categories, and a description. The description says what the coin looks like, so a search for "horse" or "stars" can find it. The crawl of all 10,244 product pages is done. Research covers slices 0001 to 0008 so far. The final catalog is not built yet. The `coins.json` at the root holds 12 entries from before the full crawl, and the final merge replaces it.

## Pipeline

1. Capture. The crawler reads each product page and its medium photos. It writes one text record per product to `raw/text/` and the photos to `raw/images/`. Accessories and supplies are skipped by category. The first part of the crawl waited five seconds between requests. The rest did not. See Status.
2. Research. The product list is cut into slices of 50 in `slices/`. One research agent per slice writes `research/NNNN.md`, one block per product. A block says whether the product is a coin, and it describes a coin from its photos.
3. Write. Each writer agent takes two research files and writes `data/NNNN.json` for each one.
4. Merge. All `data/NNNN.json` files merge into `coins.json`, with duplicates removed by `product_id`. The merge checks every file against the schema first, and it writes nothing if a check fails.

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

The Slovak sitemap lists 10,680 product URLs. After the category filter, 10,244 remain. The crawl started on 2026-11-18 and saved all 10,244 records. Of those, 9,881 have `status: ok` and 363 have `status: 404`. A 404 record still counts as saved. The sitemap lists these pages, but the site no longer serves them. The product IDs with 404 status are:

```text
1156 1175 1176 1289 1323 1349 1388 1430 1439 1743 1972 3365 3366 3883 3887 4573 4694 4908 4948 4981 4985 4999 5018 5327 5541 5600 5720 5806 5807 5808 5812 5813 5814 5815 5920 6041 6410 6517 6955 7034 7442 7474 7653 7707 7727 7730 7733 7734 7736 7737 7740 7741 7742 7743 7744 7745 7746 7747 7748 7750 8120 8707 8743 8873 8892 8982 9008 9026 9075 9121 9239 9243 9285 9314 9567 9716 9895 9903 9911 9963 10353 10451 10478 10770 10897 11145 11146 11147 11359 11410 11411 11454 11512 11655 11928 12103 12138 12155 12157 12218 12246 12259 12288 12316 12374 12505 12516 12518 12530 12540 12542 12547 12549 12553 12563 12568 12570 12573 12580 12581 12590 12594 12603 12608 12610 12622 12629 12633 12639 12684 12716 12725 12726 12728 12855 12861 12871 12875 12879 12883 12890 12910 12911 12921 12924 12937 12941 12949 12953 12962 13020 13024 13087 13156 13157 13271 13274 13284 13317 13334 13388 13486 13504 13511 13558 13631 13658 13659 13661 13685 13755 13851 13852 14097 14161 14198 14218 14219 14368 14472 14493 14494 14496 14498 14499 14509 14511 14513 14514 14517 14525 14528 14532 14534 14536 14548 14563 14572 14573 14575 14585 14600 14601 14605 14960 15014 15015 15016 15028 15029 15031 15054 15057 15061 15097 15103 15110 15115 15119 15144 15154 15259 15339 15341 15347 15358 15360 15386 15389 15421 15429 15432 15528 15630 15631 15666 15673 15754 15756 15757 15760 15794 15812 15813 15814 15929 15930 15931 15932 15966 15985 15986 15987 16076 16080 16110 16111 16112 16114 16116 16118 16119 16122 16123 16179 16242 16243 16244 16293 16294 16329 16334 16442 16443 16464 16465 16510 16601 16613 16614 16620 16650 16696 16730 16744 16760 16820 16821 16826 16837 16838 16839 16859 16860 16941 16951 16962 17007 17008 17009 17011 17016 17018 17048 17049 17050 17051 17052 17053 17107 17132 17145 17146 17173 17267 17268 17270 17273 17281 17282 17283 17284 17285 17286 17289 17290 17291 17292 17295 17299 17306 17355 17357 17358 17367 17370 17374 17375 17376 17378 17379 17394 17396 17438 17439 17440 17441 17442 17443 17445 17458 17461 17462 17463 17504 17506 17564 17568 17570 17571 17572 17573 17574
```

The crawler identifies itself as EuroMince-search.

The crawl ran in two phases. The project team reports that the first phase waited five seconds between requests. The second phase started at 26.8% (2,750 records saved). It used 20 workers, which is more than the ten the project rules allow, and it waited for no delay. It saved the remaining 7,494 records in about five minutes, at roughly 1,400 to 1,550 records per minute. The site's robots.txt sets a Crawl-delay of 5 seconds, which allows about 12 requests per minute across all workers. The second phase did not follow that limit. The project team reports a verbal permission from the site owner to ignore robots.txt. No written confirmation is on file. The crawler no longer reads robots.txt and no longer stops when it changes.

The site's robots.txt blocks AI crawlers by name and marks AI and scraper bots as fully blocked (added 2026-04-24). The site owner should know that a crawl ran.
