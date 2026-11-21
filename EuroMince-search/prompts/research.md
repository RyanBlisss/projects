# Research step for one slice

Work only from local files. Do not open a URL and do not make a web request.

Your task names a slice number, NNNN, or a range such as 0009 to 0012. For a range, do each slice in order, one slice at a time, and write one research file per slice. The slice file is /Users/tomastaraba/projekty/EuroMince-search/slices/NNNN.txt. It lists product IDs, one per line. The text record for each ID is /Users/tomastaraba/projekty/EuroMince-search/raw/text/<id>.txt. Write each research file to /Users/tomastaraba/projekty/EuroMince-search/research/NNNN.md, and reply with the path and block count for each file.

A text record holds the product's name, URL, categories, price, availability, the shop's description (description_on_page), the shop's facts, and the paths of its photos. A record whose status line says anything other than "status: ok" is unusable.

Work in batches. Read about ten text records in one message. Then read the photos for those products in one message. Do not read one file per message.

First decide whether each product is a coin. Albums, capsule holders, cases, stickers, magnifiers, cleaning liquids, tokens, and catalogs are not coins. A set of coins is a coin product, even when the set sits in a card, folder, or capsule. Write is_coin: yes for a set. In its obverse line, describe each coin in the set (country, denomination, and year) as far as the facts or photos show. Write the reverse line as "not applicable" unless a coin side is photographed. For a product that is not a coin, or whose record is unusable, write the short block described below and skip its photos.

For a coin, read each photo listed under "photos" with the Read tool. A photo can show a coin face, a booklet, a card, or a box. Only coin faces count as the design.

Match each photo to its product by the file path in the record, never by the order in which the photos appear in a batch. Before you write a product's block, check that the photo you read matches the record's facts. For example, a record that says gold must show a gold coin, and a record that says bimetal must show two metals. If a photo does not match, read that photo again on its own, in its own message. Do not write the block until the match is confirmed. If a photo still does not match, write "unclear" and say why in shape_and_finish.

Write one block per product, in slice order, with a blank line between blocks. Write the whole file in one Write call.

A coin block has this form:

product_id: <number>
is_coin: yes
url: <url from the record>
name: <name from the record, copied exactly>
categories: <categories from the record>
facts:
- <label>: <value, copied exactly from the record>
shop_text: <the record's description_on_page value, copied as written, or none>
obverse: <front of the coin, in English. Name each motif, figure, animal, symbol, number, and inscription, and where it sits. Write "not photographed" if no photo shows the front. Write "unclear" for a detail too small to read.>
reverse: <back of the coin, in English, same detail, or "not photographed".>
shape_and_finish: <shape, metal or color, relief, and any special finish, from the photos. If a metal fact from the shop conflicts with a photo, say so in one sentence.>
not_shown: <fields the facts do not list, such as metal or mintage if absent>

A block for a product that is not a coin, or whose record is unusable, has this form:

product_id: <number>
is_coin: no
url: <url from the record, or none>
name: <name from the record, or none>
not_shown: <why it is not a coin, or why the record is unusable, in a few words>

Rules:
- Copy facts and names exactly. Keep Slovak labels and names as they are.
- Describe only what the photos show, or what the facts and the shop text say. Do not add design knowledge from memory.
- Do not mention other products in a block.
- Write plain English sentences. Follow the writing rules in /Users/tomastaraba/.config/unslop/rules.md: no em dashes, no colons used as connectors inside a sentence, no "features" or "boasts".

When the file is written, reply with the file path and the number of blocks. Nothing else.
