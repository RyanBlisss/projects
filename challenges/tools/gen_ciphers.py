#!/usr/bin/env python3
"""
The Archivist — Cipher & Steganography Generator
================================================
Generates all encrypted/encoded content for the web pages,
and encodes LSB steganography payloads into images.

Requirements:
    pip install pycryptodome pillow

Usage:
    python3 gen_ciphers.py                         # generate all cipher text
    python3 gen_ciphers.py --encode-c1 IMG.png     # embed C1 payload into image
    python3 gen_ciphers.py --encode-c9 IMG.png     # embed C9 payload into image
    python3 gen_ciphers.py --encode-c10 IMG.png    # embed C10 Layer A into image
    python3 gen_ciphers.py --decode IMG.png        # decode LSB from any image
"""

import sys
import base64
import hashlib
import argparse
from pathlib import Path

# ── FILL THESE IN BEFORE RUNNING ──────────────────────────────────────────────

YOUTUBE_URL_C7 = 'TODO'           # unlisted YouTube URL for Challenge 7 video
BLOCK_IDS_CONCATENATED = 'TODO'   # e.g. '488712167' (5 IDs joined, no spaces)

# ──────────────────────────────────────────────────────────────────────────────


def vigenere_encrypt(plaintext: str, key: str) -> str:
    key = key.upper()
    result = []
    ki = 0
    for ch in plaintext.upper():
        if ch.isalpha():
            shift = ord(key[ki % len(key)]) - ord('A')
            result.append(chr((ord(ch) - ord('A') + shift) % 26 + ord('A')))
            ki += 1
        else:
            result.append(ch)
    return ''.join(result)


def vigenere_decrypt(ciphertext: str, key: str) -> str:
    key = key.upper()
    result = []
    ki = 0
    for ch in ciphertext.upper():
        if ch.isalpha():
            shift = ord(key[ki % len(key)]) - ord('A')
            result.append(chr((ord(ch) - ord('A') - shift) % 26 + ord('A')))
            ki += 1
        else:
            result.append(ch)
    return ''.join(result)


def aes_encrypt(plaintext: str, key_str: str) -> str:
    try:
        from Crypto.Cipher import AES
        from Crypto.Util.Padding import pad
    except ImportError:
        print('ERROR: pycryptodome not installed. Run: pip install pycryptodome')
        sys.exit(1)
    key = hashlib.sha256(key_str.encode()).digest()
    iv  = hashlib.md5(key_str.encode()).digest()
    cipher = AES.new(key, AES.MODE_CBC, iv)
    ct = cipher.encrypt(pad(plaintext.encode(), AES.block_size))
    return base64.b64encode(iv + ct).decode()


def aes_decrypt(ciphertext_b64: str, key_str: str) -> str:
    try:
        from Crypto.Cipher import AES
        from Crypto.Util.Padding import unpad
    except ImportError:
        print('ERROR: pycryptodome not installed. Run: pip install pycryptodome')
        sys.exit(1)
    raw    = base64.b64decode(ciphertext_b64)
    iv, ct = raw[:16], raw[16:]
    key    = hashlib.sha256(key_str.encode()).digest()
    cipher = AES.new(key, AES.MODE_CBC, iv)
    return unpad(cipher.decrypt(ct), AES.block_size).decode()


# ── LSB steganography ──────────────────────────────────────────────────────────

def lsb_encode(image_path: str, message: str, output_path: str):
    try:
        from PIL import Image
    except ImportError:
        print('ERROR: Pillow not installed. Run: pip install pillow')
        sys.exit(1)

    img    = Image.open(image_path).convert('RGB')
    pixels = list(img.getdata())
    data   = message.encode('utf-8') + b'\x00'  # null terminator
    bits   = ''.join(f'{byte:08b}' for byte in data)

    if len(bits) > len(pixels) * 3:
        print(f'ERROR: Image too small to hold {len(data)} bytes')
        sys.exit(1)

    new_pixels = []
    bit_idx = 0
    for pixel in pixels:
        r, g, b = pixel
        if bit_idx < len(bits):
            r = (r & ~1) | int(bits[bit_idx]); bit_idx += 1
        if bit_idx < len(bits):
            g = (g & ~1) | int(bits[bit_idx]); bit_idx += 1
        if bit_idx < len(bits):
            b = (b & ~1) | int(bits[bit_idx]); bit_idx += 1
        new_pixels.append((r, g, b))

    out = Image.new('RGB', img.size)
    out.putdata(new_pixels)
    out.save(output_path)
    print(f'Saved encoded image: {output_path}')


def lsb_decode(image_path: str) -> str:
    try:
        from PIL import Image
    except ImportError:
        print('ERROR: Pillow not installed. Run: pip install pillow')
        sys.exit(1)

    img    = Image.open(image_path).convert('RGB')
    pixels = list(img.getdata())
    bits   = ''
    for r, g, b in pixels:
        bits += str(r & 1)
        bits += str(g & 1)
        bits += str(b & 1)

    chars = []
    for i in range(0, len(bits), 8):
        byte = int(bits[i:i+8], 2)
        if byte == 0:
            break
        chars.append(chr(byte))
    return ''.join(chars)


# ── Payloads ───────────────────────────────────────────────────────────────────

C1_PAYLOAD  = 'YW5jaG9y'                   # base64 for "anchor"
C9_PAYLOAD  = None                          # computed below (Vigenère ciphertext)
C10A_PAYLOAD = 'CALL'                       # Layer A of finale


def fmt_blocks(text: str, n: int = 5) -> str:
    letters = ''.join(c for c in text if c.isalpha())
    return ' '.join(letters[i:i+n] for i in range(0, len(letters), n))


def fmt_hex(text: str) -> str:
    return ' '.join(f'{ord(c):02x}' for c in text)


def section(title: str):
    print()
    print('=' * 64)
    print(title)
    print('=' * 64)


def run_ciphers():
    # ── Challenge 3 — Vigenère (key: MARROW) ──────────────────────────────────
    c3_plain = (
        'THE SIGNAL COMES FROM THE ARCHIVE '
        'HE LEFT A PHOTOGRAPH '
        'LOOK INSIDE THE FRAME '
        'THE DOOR IS NIGHTFALL'
    )
    c3_cipher = vigenere_encrypt(c3_plain, 'MARROW')

    section('CHALLENGE 3 — Vigenère ciphertext  (key: MARROW)')
    print('Paste into web/src/pages/Marrow.jsx → CIPHERTEXT')
    print()
    print(fmt_blocks(c3_cipher))

    # ── Challenge 6 — Hex wall ─────────────────────────────────────────────────
    section('CHALLENGE 6 — Hex wall')
    if YOUTUBE_URL_C7 == 'TODO':
        print('⚠  Set YOUTUBE_URL_C7 at the top of this file first.')
    else:
        c6_message = (
            f'HE LEFT ONE MORE RECORDING. '
            f'FIND IT AT {YOUTUBE_URL_C7}. '
            f'THE CAMERA SAW WHAT HE COULDN\'T.'
        )
        print('Paste into web/src/pages/Challenge6.jsx → HEX_CONTENT')
        print()
        print(fmt_hex(c6_message))

    # ── Challenge 8 — AES (key: NIGHTFALLanchor) ──────────────────────────────
    c8_plain = (
        'HE BURIED THE LAST PIECE. '
        'THE PHOTOGRAPH REMEMBERS. '
        'THE WORD IS: VESSEL '
        'PATH: /bbb/remains'
    )
    c8_cipher = aes_encrypt(c8_plain, 'NIGHTFALLanchor')

    section('CHALLENGE 8 — AES-256-CBC ciphertext  (key: NIGHTFALLanchor)')
    print('Paste into web/src/pages/Frequency.jsx → AES_CIPHERTEXT')
    print()
    print(c8_cipher)

    # ── Challenge 9 — Vigenère (key: VESSEL), embedded via LSB ────────────────
    c9_plain = (
        'THIS IS THE LAST DOOR '
        'FIND WHAT STILL BREATHES AT THE END '
        'THE PATH IS ARCHIVIST'
    )
    c9_cipher = vigenere_encrypt(c9_plain, 'VESSEL')
    global C9_PAYLOAD
    C9_PAYLOAD = fmt_blocks(c9_cipher)

    section('CHALLENGE 9 — Vigenère ciphertext to embed in remnant_009.png  (key: VESSEL)')
    print('This string gets hidden inside remnant_009.png via LSB.')
    print('Run:  python3 gen_ciphers.py --encode-c9 remnant_009.png')
    print()
    print(C9_PAYLOAD)

    # ── Challenge 10 Layer B — AES (key: block IDs) ────────────────────────────
    section('CHALLENGE 10 LAYER B — AES ciphertext  (key: block IDs)')
    if BLOCK_IDS_CONCATENATED == 'TODO':
        print('⚠  Set BLOCK_IDS_CONCATENATED at the top of this file first.')
    else:
        c10b_cipher = aes_encrypt('09105', BLOCK_IDS_CONCATENATED)
        # Derive challenge 6 route from block IDs
        route_hash = hashlib.sha256(BLOCK_IDS_CONCATENATED.encode()).hexdigest()[:8]
        print('Paste into web/src/pages/Archivist.jsx → LAYER_B_CIPHERTEXT')
        print()
        print(c10b_cipher)
        print()
        print(f'Challenge 6 route word: {route_hash}')
        print(f'  → Update App.jsx CHALLENGE_6_ROUTE = \'{route_hash}\'')

    # ── Verification: decrypt C8 ───────────────────────────────────────────────
    section('VERIFICATION — C8 decrypt check')
    try:
        print(aes_decrypt(c8_cipher, 'NIGHTFALLanchor'))
    except Exception as e:
        print(f'Error: {e}')

    print()


def main():
    parser = argparse.ArgumentParser(description='The Archivist — cipher generator')
    parser.add_argument('--encode-c1',  metavar='IMG', help='Embed C1 payload into image')
    parser.add_argument('--encode-c9',  metavar='IMG', help='Embed C9 payload into image')
    parser.add_argument('--encode-c10', metavar='IMG', help='Embed C10 Layer A payload into image')
    parser.add_argument('--decode',     metavar='IMG', help='Decode LSB from image')
    args = parser.parse_args()

    if args.encode_c1:
        src = args.encode_c1
        out = Path(src).stem + '_encoded' + Path(src).suffix
        lsb_encode(src, C1_PAYLOAD, out)

    elif args.encode_c9:
        run_ciphers()   # ensure C9_PAYLOAD is computed
        if C9_PAYLOAD is None:
            print('ERROR: C9 payload not ready — check gen output above')
            sys.exit(1)
        src = args.encode_c9
        out = Path(src).stem + '_encoded' + Path(src).suffix
        lsb_encode(src, C9_PAYLOAD, out)

    elif args.encode_c10:
        src = args.encode_c10
        out = Path(src).stem + '_encoded' + Path(src).suffix
        lsb_encode(src, C10A_PAYLOAD, out)

    elif args.decode:
        result = lsb_decode(args.decode)
        print(f'Decoded: {result}')

    else:
        run_ciphers()


if __name__ == '__main__':
    main()
