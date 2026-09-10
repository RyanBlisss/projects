# THE ARCHIVIST — Master Design Document

> Keep this file private. Everything the participant should not know is here.

---

## Story

A sound engineer named **Elias** picked up an anomalous signal. He spent 117 days following it,
leaving breadcrumbs across the web and inside a game world. Then he disappeared.
The participant is following his trail.

**The Archivist** is never described — only referenced as "it" and "the collector."
The phone number at the end is the only way left to reach Elias.

**Tone arc:** Journal entries start clinical and curious → fearful → then resigned.
By entry 8 Elias has stopped being afraid. That's worse than the fear.

---

## URL Structure

Base: `https://www.icontrol.sk/bbb/[answer]`

| Step | URL | Unlocks via |
|------|-----|-------------|
| Entry | `/bbb/begin` | Share this link |
| C1 → C2 | `/bbb/anchor` | LSB steg → base64 decode |
| C2 → C3 | `/bbb/marrow` | Morse audio decode |
| C3 → C4 | `/bbb/nightfall` | Vigenère decrypt (key: MARROW) |
| C4 → C5 | Minecraft server | steghide extract from photograph_031.jpg |
| C5 → C6 | `/bbb/[BLOCK_IDS_ROUTE]` | **⚠ PENDING block IDs** |
| C6 → C7 | YouTube URL #2 | Hex decode |
| C7 → C8 | `/bbb/frequency` | QR code at 1:47 in video |
| C8 → C9 | `/bbb/remains` | AES decrypt (key: NIGHTFALLanchor) |
| C9 → C10 | `/bbb/archivist` | LSB steg + Vigenère decrypt (key: VESSEL) |

---

## ⚠ Pending Items

- [ ] Block IDs — look up legacy numeric IDs for: Soul Sand, Crying Obsidian, Sculk, Basalt, Ancient Debris
- [ ] YouTube URL for Challenge 2 video (anchor page iframe)
- [ ] YouTube URL for Challenge 7 video (hex wall decode target)
- [ ] YouTube URL for Challenge 10 oscilloscope video (archivist page iframe)
- [ ] Minecraft server IP (goes into extracted .txt from photograph_031.jpg)
- [ ] After getting block IDs: run `tools/gen_ciphers.py` with `BLOCK_IDS_CONCATENATED` filled in
- [ ] After getting YouTube URL #2: run `tools/gen_ciphers.py` with `YOUTUBE_URL_C7` filled in
- [ ] Update `CHALLENGE_6_ROUTE` in `web/src/App.jsx` with block-ID-derived route
- [ ] Update `LAYER_B_CIPHERTEXT` in `web/src/pages/Archivist.jsx` with gen_ciphers.py output
- [ ] Update `AES_CIPHERTEXT` in `web/src/pages/Frequency.jsx` with gen_ciphers.py output
- [ ] Update `HEX_CONTENT` in `web/src/pages/Challenge6.jsx` with gen_ciphers.py output
- [ ] Update `CIPHERTEXT` in `web/src/pages/Marrow.jsx` with gen_ciphers.py output

---

## Challenge 1 — THE DOOR

**URL:** `/bbb/begin`
**Technique:** LSB Steganography + Base64
**Minecraft:** Screenshot only (corridor room)

### Page
- Black background, monospace font
- One image: `corridor.png` (Minecraft screenshot)
- Journal entry below it

### Journal Entry #1
```
I found it by accident.

A signal, embedded in a broadcast that shouldn't exist. I've been trying to
reach the source for three weeks.

This page is the first breadcrumb I left for myself. If you're reading this,
you found the door.

Now open it.
```

### The Puzzle
Image `corridor.png` has `YW5jaG9y` hidden via LSB steganography.
`YW5jaG9y` base64-decodes to: **anchor**

Participant needs to: find hidden data in image → recognize base64 → decode → visit `/bbb/anchor`
No hints given on the page. The image is the only element besides the journal entry.

### What to Build
A long narrow dark corridor. Stone bricks or deepslate. At the far end: a door
slightly ajar with warm light (one torch or glowstone block behind it). No other
light source. Screenshot from player eye level at the corridor entrance.

**File:** `web/public/images/corridor.png`
**Steg command:** `python3 tools/gen_ciphers.py --encode-c1 corridor.png` (outputs `corridor_encoded.png`)

---

## Challenge 2 — THE FREQUENCY

**URL:** `/bbb/anchor`
**Technique:** Amplitude-modulation Morse in audio
**Minecraft:** Recorded in-game | **Unique block entity: Brewing Stand**

### Page
- Dim text above video: *"He recorded everything."*
- Embedded unlisted YouTube video
- Journal entry below

### Journal Entry #2
```
Day 23.

The signal has a rhythm. I've been transcribing it. It doesn't repeat.
It's searching for something.

I've started to think it might be searching for me.

I left a copy of what I heard.
```

### The Puzzle
Amplitude-modulated morse in the video audio. Short swell = dot, long swell = dash.
Morse decodes to: **MARROW**
- M = `— —`
- A = `. —`
- R = `. — .`
- R = `. — .`
- O = `— — —`
- W = `. — —`

MARROW is both the Vigenère key for Challenge 3 and the next URL path.
No hint given that the audio contains anything.

### Video Direction
- Record: Slow uncut pan through the Brewing Stand room (Ancient City / deep dark preferred). ~2 minutes.
- Audio: Low drone (40–60Hz sub, slow harmonic movement). Volume swells as morse pattern over it.
- Brew Stand is the only block entity in this room anywhere on the map.

### Pie Chart Hint
Nowhere on the page. Participants who join the server early will find this room
via exploration. The brewing stand being the only one on the server makes it
uniquely identifiable.

---

## Challenge 3 — THE CIPHER

**URL:** `/bbb/marrow`
**Technique:** Vigenère cipher (key: MARROW)
**Minecraft:** Visual only

### Page
- Only a dense block of ciphertext. Nothing else visible.
- Journal entry hidden as a DOM comment (visible in browser DevTools → Elements panel, not view-source)

### Hidden Journal Entry #3 (DOM comment)
```
Day 31.

It speaks in patterns I can almost understand.
I encoded this before I understood what I was decoding.

Do not trust what you can see.
```

### The Puzzle
Vigenère cipher, key: MARROW
Plaintext: `THE SIGNAL COMES FROM THE ARCHIVE HE LEFT A PHOTOGRAPH LOOK INSIDE THE FRAME THE DOOR IS NIGHTFALL`

Run `gen_ciphers.py` → copy output into `Marrow.jsx` `CIPHERTEXT` constant.

No hint about the key on the page. Participants must deduce the key is MARROW
from challenge 2's morse output.

---

## Challenge 4 — THE PHOTOGRAPH

**URL:** `/bbb/nightfall`
**Technique:** steghide (password in EXIF) + EXIF metadata
**Minecraft:** Screenshot only (abandoned study room)

### Page
- Journal entry
- Download link: `photograph_031.jpg`

### Journal Entry #4
```
Day 44.

Cameras record more than light. They record the moment.

The moment always leaves a residue. It's not in the image.
It's in what the image carries.

He left everything behind.
```

### The Puzzle
1. Download `photograph_031.jpg`
2. Check EXIF metadata (ExifTool or online) → "Artist" field contains `1847`
3. Use steghide with password `1847` to extract hidden file
4. Extracted file: `signal.txt`

### signal.txt Contents
```
You've come far enough.

He went further.

[MINECRAFT_SERVER_IP]
Version: 1.21.1

Find the room at the end.
Don't read the walls.
```

### What to Build
A dark Minecraft room styled as an abandoned study. Bookshelves, a desk
(slabs + stairs), one candle or lantern. Slightly desaturated in editing — add
subtle grain. This is the "photograph."

**File:** `web/public/files/photograph_031.jpg`
**EXIF command:** `exiftool -Artist="1847" photograph_031.jpg`
**steghide command:** `steghide embed -cf photograph_031.jpg -sf signal.txt -p 1847`

---

## Challenge 5 — THE ROOM

**Platform:** Minecraft server (1.21.1 superflat)
**Technique:** Pie chart hunting + escape room + block ID extraction
**Unique block entity:** Conduit

### Flow
1. Participant joins server, searches the flat world using pie chart
2. Conduit is the only one on the map — locating it finds the escape room entrance
3. They complete the escape room
4. At the end: 5 blocks in order

### The 5 Final Blocks (in order)
1. Soul Sand
2. Crying Obsidian
3. Sculk
4. Basalt
5. Ancient Debris

> **⚠ Look up legacy numeric IDs for each of these 5 blocks.**
> Tell me the IDs. I will derive the route for Challenge 6 and the AES key for C10 Layer B.

### Signs to Place

*Near entrance:*
```
ELIAS WAS HERE
HE DID NOT LEAVE
```

*Mid-room:*
```
THE ARCHIVIST DOES NOT TAKE
IT RECEIVES
```

*Near a difficult section:*
```
COUNT WHAT REMAINS
NOT WHAT WAS LOST
```

*Next to the 5 final blocks:*
```
WHAT STANDS AT THE END
KNOWS ITS OWN NAME.
```

### The Locked Chest
Place one chest near the 5 blocks. Inside: a Book and Quill containing the following
text, which is Vigenère-encrypted with key `NIGHTFALLanchor`:

```
[GENERATE THIS WITH gen_ciphers.py once C8 key is finalized]
```

The book decrypts to assembly instructions for Challenge 10. Participants who
come back after solving C8 will understand it. Others will note it down and revisit.

---

## Challenge 6 — THE HEX WALL

**URL:** `/bbb/[BLOCK_IDS_ROUTE]` ⚠ pending block IDs
**Technique:** Hex decoding
**Minecraft:** Visual only

### Page
- Journal entry
- Full hex dump below it — looks like noise

### Journal Entry #6
```
Day 67.

I stopped sleeping.

Not because I couldn't. Because sleep is when it comes closest.

I hear it in the space between frames. Between the seconds
the camera doesn't record.

Between what you see and what sees you.
```

### The Puzzle
The hex encodes: `HE LEFT ONE MORE RECORDING. FIND IT AT [YOUTUBE_URL_C7]. THE CAMERA SAW WHAT HE COULDN'T.`

Run `gen_ciphers.py` with `YOUTUBE_URL_C7` filled in → copy output to `Challenge6.jsx`

No label on the hex dump. No hint it's hex. Participants must recognize the
format from the `0-9 a-f` character set and spacing pattern.

---

## Challenge 7 — THE SECOND RECORDING

**Platform:** YouTube (unlisted #2)
**Technique:** Reversed audio + single hidden frame QR code
**Minecraft:** Recorded in-game | **Unique block entity: Jukebox (with disc)**

### The YouTube Video
- Record: Player standing completely still at edge of lava lake or in the Jukebox room. ~3 minutes. Slow zoom. Hard cut to static at the end.
- Jukebox is the only one on the server with a disc inside.

### Audio Direction
Played forwards: crackling static, low featureless hum.
Played **backwards**: your voice, processed:
- Pitch: **−6 semitones**
- Reverb: large cathedral, **5s tail**
- Bitcrusher: moderate depth
- Low-pass filter: cut above **3.5kHz**
- Optional: slight chorus

**What the reversed voice says:**
```
You shouldn't be here.
He tried to warn you.
The archive is not a place.
It is a hunger.
Remember the first word you found.
That is what was taken first.
```

"The first word you found" = **anchor** (Challenge 1 output). This becomes half the AES key in Challenge 8. No explanation given anywhere.

### Hidden Frame
At exactly **1:47** into the video: one single frame overlaid with a faint white QR code
on dark background. Only visible when frame-scrubbing. QR encodes:
`https://www.icontrol.sk/bbb/frequency`

---

## Challenge 8 — THE ENCRYPTION

**URL:** `/bbb/frequency`
**Technique:** AES-256-CBC decryption
**Minecraft:** Visual only

### Page
- Journal entry
- AES ciphertext in base64 below it

### Journal Entry #8
```
Day 89.

I understand now what it collects.

Not people. Not souls. Attention.

Every mind that finds it feeds it. You are feeding it now.
I was feeding it for 89 days.

I'm not afraid anymore.

I'm just very, very tired.
```

### The Puzzle
AES-256-CBC. Key derived from: SHA-256 of `NIGHTFALLanchor`
IV: first 16 bytes of MD5 of key string (deterministic, included in ciphertext output)

Plaintext: `HE BURIED THE LAST PIECE. THE PHOTOGRAPH REMEMBERS. THE WORD IS: VESSEL PATH: /bbb/remains`

Run `gen_ciphers.py` → copy `AES_CIPHERTEXT` output to `Frequency.jsx`

No hint about the key. Participants must piece together: NIGHTFALL (C3 URL path they
noted) + anchor (C1 steg output they noted). Both were "answers" they used earlier.

---

## Challenge 9 — THE COMPOSITE

**URL:** `/bbb/remains`
**Technique:** LSB Steganography + Vigenère cipher (key: VESSEL)
**Minecraft:** Screenshot only (collapsed room)

### Page
- One line above image: *"What you see is what remains. What remains is not what matters."*
- Journal entry
- Download link: `remnant_009.png`

### Journal Entry #9
```
I've left this in pieces because it cannot be whole.

If it were whole, it would know exactly where to find you.

Fragments confuse it.

Barely.
```

### The Puzzle
1. Download `remnant_009.png`
2. LSB steg extracts Vigenère ciphertext
3. Vigenère decrypt with key: **VESSEL** (from C8 AES output)
4. Decodes to: `THIS IS THE LAST DOOR FIND WHAT STILL BREATHES AT THE END THE PATH IS ARCHIVIST`

Run `gen_ciphers.py` → get C9 Vigenère ciphertext → use `gen_ciphers.py --encode-c9` to embed it in the image.

### What to Build
A Minecraft room that looks partially collapsed. Cracked stone bricks, cobwebs,
one empty open chest. Dim lighting. Screenshot at an angle that emphasizes the
emptiness. Desaturate slightly in editing.

**File:** `web/public/files/remnant_009.png`

---

## Challenge 10 — THE ARCHIVIST (Finale)

**URL:** `/bbb/archivist`
**Technique:** All of them
**Minecraft:** Finale room | **Unique block entity: Beacon**

### Page
- Final journal entry
- Image: `archive_final.png` (Layer A — steg)
- AES ciphertext block (Layer B)
- Embedded YouTube video (Layer C — oscilloscope)
- One dim line at the bottom (Layer D — Minecraft hint)

No assembly instructions anywhere. Participants derive the structure from the layers.

### Final Journal Entry
```
Day 117.

I understand it now.

The Archivist doesn't keep you. It just makes sure you can't leave
without leaving something behind.

I left everything I had.

All that's left is a way to reach me.

If you're reading this, you found it.

Don't wait too long to call.
```

### Layer A — LSB Steganography
Image `archive_final.png` has `CALL` hidden via LSB.

### Layer B — AES
Key: SHA-256 of the 5 block IDs concatenated as string (e.g. `488712167`)
Plaintext: `09105`
Run `gen_ciphers.py` with `BLOCK_IDS_CONCATENATED` filled in → copy to `Archivist.jsx`

### Layer C — Oscilloscope Video
Unlisted YouTube video #3. Looks like abstract waveforms normally.
On an XY oscilloscope it draws: **3 2 4 8 0** (one digit at a time, 3s each)

**Production direction:**
- 10s intro: Lissajous figure loops (eerie, dreamlike)
- Then digits 3, 2, 4, 8, 0 appear sequentially — clean, clinical line-drawings
- Audio heard normally: shifting sine tones, slight dissonance, like a signal
- This is the hardest to produce — plan it first

### Layer D — Minecraft
Dim text at page bottom: `find the light that shouldn't exist underground.`
Beacon is the only one on the server. Participants find the finale room.
Inside: the book from the locked chest (now they have key `NIGHTFALLanchor` from C8)
Book decrypts to: `CALL [LAYER B] [LAYER C]` → `CALL 09105 32480`

### Final Answer
`CALL 09105 32480` → **0910532480**

---

## What to Build in Minecraft

| Room | What to build | Block entity |
|------|---------------|--------------|
| C1 | Long dark corridor, door ajar at far end | none |
| C2 | Dark stone chamber, one Brewing Stand | Brewing Stand |
| C4 | Abandoned study — bookshelves, desk, candle | none |
| C5 | Full escape room + 5 final blocks | Conduit |
| C7 | Nether/dark room, player at lava edge | Jukebox (with disc) |
| C9 | Collapsed room, one empty open chest | none |
| C10 | Finale room | Beacon |

**Rule:** Each unique block entity appears **exactly once** on the entire map. Nothing else.

---

## Deployment Checklist

### Before building
- [ ] Get block IDs from Minecraft wiki
- [ ] Fill in `BLOCK_IDS_CONCATENATED` in `gen_ciphers.py`
- [ ] Set up Minecraft server, get IP

### Build order
1. Run `cd web && npm install`
2. Fill all TODO values in `gen_ciphers.py`
3. Run `python3 tools/gen_ciphers.py` — copy all outputs into React pages
4. Take all Minecraft screenshots, place in `web/public/images/`
5. Set EXIF on `photograph_031.jpg`: `exiftool -Artist="1847" photograph_031.jpg`
6. Embed steghide: `steghide embed -cf photograph_031.jpg -sf signal.txt -p 1847`
7. Run LSB encoding: `python3 tools/gen_ciphers.py --encode-c1 corridor.png`
8. Run LSB encoding: `python3 tools/gen_ciphers.py --encode-c9 remnant_009.png`
9. Run LSB encoding: `python3 tools/gen_ciphers.py --encode-c10 archive_final.png`
10. Move encoded images to `web/public/images/`
11. Move `photograph_031.jpg` and `remnant_009.png` to `web/public/files/`
12. Upload YouTube videos, fill in iframe URLs in React pages
13. `cd web && npm run build`
14. Upload `web/dist/` contents to server at `/bbb/`
15. Configure nginx (see below)

### Nginx config
```nginx
location /bbb/ {
    root /var/www/icontrol;
    try_files $uri $uri/ /bbb/index.html;
}
```

### signal.txt
Create this file before running steghide:
```
You've come far enough.

He went further.

[YOUR_SERVER_IP]
Version: 1.21.1

Find the room at the end.
Don't read the walls.
```
