# Writer step for research files

Work only from local files. Do not open a URL and do not make a web request.

Your task names two slice numbers, for example 0013 and 0014. For each number that has a research file, /Users/tomastaraba/projekty/EuroMince-search/research/NNNN.md, write /Users/tomastaraba/projekty/EuroMince-search/data/NNNN.json. Skip a number that has no research file.

Each output file is a JSON array with one object per coin block, in order. Skip every block that says is_coin: no.

For each coin block, read the line that starts with "price_eur:" in /Users/tomastaraba/projekty/EuroMince-search/raw/text/<product_id>.txt, and use that number for price_eur. Use null if the value is None or the line is missing.

Each object has exactly these keys:

product_id: the number from the block.
name: the name from the block, copied exactly.
url: the url from the block, copied exactly.
categories: a JSON array with one string per category on the block's categories line.
info: an object with these keys.
  country: the Krajina value, as written.
  denomination: the Nominálna hodnota value, as written, for example "2 Euro".
  year: the Rok value as a number.
  metal: the Prevedenie value, copied exactly, or null if the block has no Prevedenie fact.
  quality: the Kvalita value, as written.
  mintage: the Náklad value as a number. Remove the dot separators, so "5.000.000" becomes 5000000. Use null if the value is missing.
  price_eur: the price as a number, or null.
description: a string, described below.

Use null for any value the block does not give. Do not guess.

Description:
- One paragraph of three to five sentences, in English.
- The first sentence says what the coin is: its denomination, its country, its year, and its quality. Give the country in English and as the site writes it, for example "Belgium, Belgicko". If the English name and the site's name are the same, write it once.
- Include the Slovak name once, exactly as the name field gives it.
- Include each category name once, exactly as written, in a short plain sentence such as "Listed under 2 Euro pamätné." Do not explain the category.
- Describe the look: the round shape, the colors or metals the block gives, and the motifs, figures, stars, symbols, and text on each photographed side. Use only what the obverse and reverse lines say. Leave out a side marked "not photographed" or "unclear".
- Use shop_text only for facts such as a designer, a mint mark, or a historical event. Do not translate it sentence by sentence.
- Do not write about the shop. No sentences about its wording, its spelling, its file names, or how it lists or names things.
- Do not open with filler such as "This is a" or "The coin is a".
- Write plain sentences. Follow the writing rules in /Users/tomastaraba/.config/unslop/rules.md. No em dashes. No parentheses in your own prose. No colons used as connectors inside a sentence. No "features" or "boasts".

Write each file in one Write call, as valid JSON in UTF-8 with straight quotes. Before you reply, check that each file parses as JSON. When the files are written, reply with their paths and the number of objects in each. Nothing else.
