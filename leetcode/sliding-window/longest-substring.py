"""
=============================================================================
PROBLEM: Longest Substring Without Repeating Characters
=============================================================================

Given a string `s`, return the LENGTH of the longest substring that contains
no repeating characters.

Return an integer only -- not the substring itself.

Examples:
    "abcabcbb" -> 3   ("abc")
    "bbbbb"    -> 1   ("b")
    "pwwkew"   -> 3   ("wke")
    "abba"     -> 2   ("ab" or "ba")
    "abcbxyz"  -> 5   ("cbxyz")
    ""         -> 0

Constraints:
    0 <= len(s) <= 5 * 10^4
    s consists of English letters, digits, symbols, and spaces.

Target: O(n) time, O(min(n, alphabet)) space.


=============================================================================
YOUR ALGORITHM (what you worked out)
=============================================================================

Sliding window + a hashmap of  char -> last seen index.

Two pointers:
    startpos  -- left edge of the current window
    i         -- the character you're currently examining (moves 0..n-1, ONE
                 single pass, never revisited)

At each index i:
    1. Look at s[i]. Is it in prevlist (i.e. already inside the window)?
    2. If YES -> it's a duplicate. Jump startpos to just past that character's
       PREVIOUS occurrence:
            startpos = max(startpos, prevlist[s[i]] + 1)
       The jump target is tied to THAT SPECIFIC character's stored index --
       not the highest value in the map, not anything else.
    3. Always record/overwrite the current position:
            prevlist[s[i]] = i
    4. Update the best answer seen so far:
            best = max(best, i - startpos + 1)

Return best.

WHY THE max():
    The map is never cleared, so it can hold STALE indices -- entries for
    characters that already fell out of the window when startpos jumped
    forward earlier. Blindly doing `startpos = prevlist[s[i]] + 1` would move
    startpos BACKWARD in that case, which is wrong.
    See "abba": at i=3 ('a'), prevlist['a'] is still 0, but startpos is
    already 2. max() keeps it at 2. Without max() you'd wrongly go back to 1.

Distinguish two variables:
    - the CURRENT window length (i - startpos + 1) -- this CAN shrink
    - `best`, the longest seen so far -- this never shrinks

ALTERNATIVE VARIANT (also correct, your version):
    Instead of using max(), actively pop every map entry whose value is
    < startpos each time you jump. Then the map only ever holds in-window
    indices, so prevlist[s[i]] + 1 > startpos is guaranteed and max() becomes
    redundant. Costs a scan over the map per jump instead of one comparison.


=============================================================================
WRITE YOUR CODE BELOW
=============================================================================
"""


def length_of_longest_substring(s: str) -> int:
    return 1


# =============================================================================
# TESTS -- run this file directly to check yourself
# =============================================================================

TESTS = [
    ("abcabcbb", 3),
    ("bbbbb", 1),
    ("pwwkew", 3),
    ("", 0),
    ("a", 1),
    ("abba", 2),  # the stale-index case -- breaks without max()
    ("abac", 3),  # "bac"
    ("abcbxyz", 5),  # "cbxyz" -- breaks if you jump to the map's highest value
    ("abcdefg", 7),  # all distinct
    ("aab", 2),
    ("dvdf", 3),  # classic gotcha -- "vdf"
    ("tmmzuxt", 5),  # "mzuxt"
    (" ", 1),
    ("au", 2),
]


def _run():
    passed = 0
    for text, expected in TESTS:
        try:
            got = length_of_longest_substring(text)
        except Exception as exc:
            print(f"ERROR  {text!r:12} raised {exc!r}")
            continue
        if got == expected:
            passed += 1
            print(f"ok     {text!r:12} -> {got}")
        else:
            print(f"FAIL   {text!r:12} -> got {got}, expected {expected}")
    print(f"\n{passed}/{len(TESTS)} passed")


if __name__ == "__main__":
    _run()
