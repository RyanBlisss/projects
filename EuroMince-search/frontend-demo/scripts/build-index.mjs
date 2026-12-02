// Builds public/coins.json from the catalog in ../data. One coin per product ID, first copy wins,
// the same rule make_pairs.py uses.
import { existsSync, mkdirSync, readFileSync, readdirSync, symlinkSync, writeFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

const here = dirname(fileURLToPath(import.meta.url));
const dataDir = join(here, "..", "..", "data");
const outFile = join(here, "..", "public", "coins.json");

const seen = new Set();
const coins = [];
for (const file of readdirSync(dataDir).filter((f) => f.endsWith(".json")).sort()) {
  for (const coin of JSON.parse(readFileSync(join(dataDir, file), "utf8"))) {
    if (seen.has(coin.product_id)) continue;
    seen.add(coin.product_id);
    coins.push({
      id: coin.product_id,
      name: coin.name,
      url: coin.url,
      description: coin.description ?? "",
    });
  }
}

mkdirSync(dirname(outFile), { recursive: true });
writeFileSync(outFile, JSON.stringify(coins));
console.log(`wrote ${coins.length} coins to ${outFile}`);

// Coin photos from the crawl, served as /images/<product id>-1.jpg. A symlink, so the 686 MB
// of photos are not copied.
const imagesLink = join(here, "..", "public", "images");
if (!existsSync(imagesLink)) {
  symlinkSync(join(here, "..", "..", "raw", "images"), imagesLink, "dir");
  console.log(`linked ${imagesLink} to raw/images`);
}
