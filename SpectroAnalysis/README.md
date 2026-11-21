# SpectroAnalysis

Blind spectrogram study of 14 pop, dance and drum-and-bass tracks. The audio
files are intentionally numbered; I did not identify any of them and the
measurements below use only spectral features.


## Source songs at a glance

| Pattern | Derived file | Source song | Timestamp |
|---|---|---|---|
| 1. Gliding lowpass closure | `derived/p1_glide_lowpass_from_12.mp3` | 12 | 3.3-6.6 s |
| 2. Eighth-note gate | `derived/p2_eighth_gate_from_01.mp3` | 01 | 23.8-26.2 s |
| 3. Stop, falling sub streak, dark re-entry | `derived/p3_stop_drop_reentry_from_07.mp3` | 07 | 113.8-120.0 s |
| 4. From-scratch pop-dance spectrogram | `derived/p4_synth_from_scratch.mp3` | (synthesized) | - |
| 5. Bloom from sparse chord lines | `derived/p5_bloom_from_11.mp3` | 11 | 12-24 s |
| 6. Hard texture switch | `derived/p6_texture_switch_from_06.mp3` | 06 | 44.0-46.6 s |
| 7. Staggered arpeggio cascade | `derived/p7_cascade_from_02.mp3` | 02 | 126-130 s |


## Method

1. Eyes first. Each track rendered at one fixed setting (log frequency axis,
   20-16 kHz, -65 dB floor, magma) so images are directly comparable.
2. Only after naming a shape did I run numbers to pin down its period, depth,
   frequency range and duty cycle.
3. Rebuild the shape in a new file, then render the rebuild beside the source
   section to check the silhouette. Rebuilds are cut-and-processed where the
   pattern lives inside real material, or synthesized where the pattern is a
   gesture rather than a recording.

Two rendering traps I hit and fixed during this work:

- `imshow` with a log y-axis stretches rows and invents horizontal edges. All
  renders now draw in log10(f) space with a linear axis and Hz tick labels.
  Linear-frequency renders were used as ground truth for every claimed edge.
- Overview images downsampled too aggressively produce moiré that looks like a
  real lattice or staircase. Overviews are used for navigation only; every
  pattern below was confirmed in a 1:1 render.

All source files are read-only. Everything written goes into `derived/`.

## Pattern 1: gliding lowpass closure

Source song: 12, 3.3-6.6 s. Isolated view: `crops/sweep12.png`.

The top edge of the whole mix descends: a dense full-band section drops to
about 2.6 kHz in roughly 0.15 s, then glides down to about 1.1 kHz over the
next 2.3 s while the rest of the mix keeps moving underneath, holds there,
and snaps back open at 6.5 s. The 99.5% energy rolloff tracks the same curve
to within about 100 Hz.

Measurements:

- cutoff trajectory: 16000 -> 2800 Hz in 0.3 s, then 2800 -> 1100 Hz over
  2.4 s, hold 2.4 s, snap open at 6.4 s
- hold band: 900-1250 Hz, with a bright line near 1.0 kHz

Rebuild: `derived/p1_glide_lowpass_from_12.mp3` (7.2 s). The original section is
cut and a time-varying lowpass is applied whose cutoff follows the measured
trajectory, then the filter opens again. Comparison: `derived/cmp_p1_from_12.png`.

## Pattern 2: eighth-note gate on the high band

Source song: 01, 23.8-26.2 s. Isolated view: `crops/01_stripe.png` (full
window) and `specs/01_stripe.png` for the gated band.

The whole mix above 120 Hz ducks on eighth notes while the sub only moves on
quarter notes. The top octave (8-16 kHz) is silent 57% of the time with a
23 dB swing, the mid band (500 Hz-4 kHz) dips 17-19 dB on the same grid, and
the sub (30-60 Hz) repeats every 0.448 s.

Measurements:

- tempo: 132.7 BPM (eighth-note period 0.226 s, quarter note 0.448 s)
- duty cycle below midpoint: 0.39 (500 Hz-1 kHz), 0.41 (1-2 kHz), 0.57 (8-16 kHz)
- depth: 19 dB (500 Hz-4 kHz), 23 dB (8-16 kHz)

Rebuild: `derived/p2_eighth_gate_from_01.mp3` (7.0 s). The sub is cut from the
source and gated on quarter notes at -10 dB, everything above 120 Hz is gated
on eighth notes at -22 dB. Comparison: `derived/cmp_p2_from_01.png`.

## Pattern 3: stop, falling sub streak, dark re-entry

Source song: 07, 113.8-120.0 s. Isolated view: `crops/drop07.png`.

A dense section stops dead for 1.9 s. Then a single event: a vertical
broadband column with a descending sub streak from about 150 Hz to below 40 Hz
over 0.4 s. The mix then re-enters dark, carrying horizontal lines at roughly
150, 200, 300, 500, 800 and 1200 Hz, and a lowpass that opens from 1.2 kHz
to 14 kHz over 4 s.

Measurements:

- silence: 1.9 s
- streak: 150 -> 38 Hz in 0.4 s, with a broadband click at the start
- re-entry opening: 1.2 kHz -> 14 kHz over 4 s

Rebuild: `derived/p3_stop_drop_reentry_from_07.mp3` (14.9 s). The head is cut from
the source, followed by the gap, a synthesized falling sine with a click, then
the re-entry section lowpassed and opened. Comparison: `derived/cmp_p3_from_07.png`.

## Pattern 4: from scratch, a pop-dance spectrogram

No source. `derived/p4_synth_from_scratch.mp3` (14.0 s). Isolated view:
`derived/cmp_p4_synth.png` (3-11 s).

A minor chord stack (fundamental 110 Hz with its harmonics, three detuned
voices) under an eighth-note gate, plus a kick on quarter notes and
highpassed-noise hats on eighth notes, entering over the first two seconds.
The point is that the gesture is reproducible without any source material: the
harmonic stack shows as horizontal lines, the gate as vertical dark bands, the
kick as vertical columns, and the hats as thin verticals above 6 kHz.

## Pattern 5: bloom from sparse chord lines

Source song: 11, 12-24 s. Isolated view: `crops/swell11.png`.

A sparse section carries sustained horizontal lines at roughly 657, 829, 883,
991, 1109, 1324, 1766 and 1981 Hz with a centroid near 1.3 kHz and very low
RMS. Around 16.6 s the RMS jumps from about 0.01 to 0.02 and the centroid
rises toward 3.4 kHz, then from 18 s the RMS reaches 0.04-0.44 and the
centroid spreads to 1.5-8 kHz. The chord lines stay visible through the bloom.

Measurements:

- sparse partials: 656.8, 829.0, 882.9, 990.5, 1109.0, 1324.3, 1765.7,
  1981.1 Hz
- bloom onset: 16.6 s, centroid 1.3 -> 3.4 kHz
- full section from 18.0 s, centroid 1.5-8 kHz

Rebuild: `derived/p5_bloom_from_11.mp3` (12.0 s). The chord is synthesized from the
measured partials, then harmonics, noise, pulsing sub and hats fade in over
2 s while a lowpass opens from 1.8 to 16 kHz. Isolated view:
`derived/cmp_p5_from_11.png`.

## Pattern 6: hard texture switch

Source song: 06, 44.0-46.6 s. Isolated view: `crops/06_wedge.png`.

At 44.6 s the dense full-band texture stops and a sparse texture takes over,
with the sub becoming a solid band and the upper region going dark. There is no
crossfade; the boundary is a single frame.

Rebuild: `derived/p6_texture_switch_from_06.mp3` (4.0 s). A dense 2 s section is
concatenated with a hard cut to a lowpassed, sub-forward 2 s section.
Isolated view: `derived/cmp_p6_from_06.png`.

## Pattern 7: staggered arpeggio cascade

Source song: 02, 126-130 s. Isolated view: `crops/02_dash.png`.

A gated sequenced chord: about ten fixed pitches (roughly 950, 1240, 1380,
1640, 1920, 1980, 2060, 2400, 2480, 2620 and 3200 Hz) each sound as a
short note of about 0.08 s, staggered by roughly 0.04 s inside a 0.20 s
cycle, so the dashes form a cascade rather than a stack. The low end pulses
on quarter notes underneath.

Measurements:

- recurring pitches: 950, 1240, 1380, 1640, 1920, 1980, 2060, 2400, 2480,
  2620, 3200 Hz
- note length: ~0.08 s, cycle: 0.20 s, stagger: ~0.04 s
- sub pulse: quarter notes at 120 BPM

Rebuild: `derived/p7_cascade_from_02.mp3` (4.0 s). The pitches are synthesized
as short gated notes with a staggered trigger schedule, over a pulsing sub
and kick. Isolated view: `derived/cmp_p7_from_02.png`.

## Other features noted but not rebuilt

- 06, around 44.6 s: a hard texture switch where the sub becomes solid and the
  upper texture changes abruptly.
- 11, 12-24 s: sustained chord lines that bloom into a full spectrum as the
  low end starts pulsing.
- 12, 0-1 s: a near-silent opening that snaps into a full-band hit.

## Files

- `originals/` - 14 source files, read-only
- `specs/` - one overview per source, plus zoomed crops
- `crops/` - isolated 1:1 renders of the sections above
- `derived/` - the four rebuilds, plus `cmp_p*.png` side-by-side checks
- `tools/` - rendering, measurement and build scripts (spec.py, overview.py,
  pump.py, detect.py, kit.py, make_patterns.py, compare.py, edge.py)
- `tools/.venv` - Python 3.12 environment (numpy, scipy, matplotlib, soundfile,
  librosa, av)
