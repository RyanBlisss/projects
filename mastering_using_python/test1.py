# Patch audioop for Python 3.13 / 3.14 compatibility before pydub imports
import sys

try:
    import audioop
except ImportError:
    import audioop_lts as audioop

    sys.modules["audioop"] = audioop

import argparse
import os
import numpy as np
from pydub import AudioSegment
from scipy.signal import butter, sosfilt
from tqdm import tqdm


def master_track(
    input_path, output_path, target_peak_db=-1.0, drive_level=1.15, air_boost=0.12
):
    if not os.path.exists(input_path):
        print(f"Error: Input file '{input_path}' not found.")
        return

    # Clean, valid tqdm format string
    bar_fmt = "{l_bar}{bar:30}{r_bar}"
    pbar = tqdm(total=6, desc="Mastering Track", bar_format=bar_fmt)

    # 1. Load Audio File
    pbar.set_description("Decoding audio...")
    sound = AudioSegment.from_file(input_path)
    sample_rate = sound.frame_rate
    channels = sound.channels

    samples = np.array(sound.get_array_of_samples(), dtype=np.float32)
    if channels == 2:
        samples = samples.reshape((-1, 2))

    max_val = float(1 << (sound.sample_width * 8 - 1))
    audio = samples / max_val
    pbar.update(1)

    # 2. Filtering (Sub-bass cut & Air boost)
    pbar.set_description("Filtering frequencies...")
    sos_hp = butter(4, 30, "highpass", fs=sample_rate, output="sos")
    audio = sosfilt(sos_hp, audio, axis=0)

    sos_hs = butter(2, 10000, "highpass", fs=sample_rate, output="sos")
    air = sosfilt(sos_hs, audio, axis=0)
    audio += air * air_boost
    pbar.update(1)

    # 3. Saturation (Warmth & Glue)
    pbar.set_description("Applying analog saturation...")
    audio = np.tanh(audio * drive_level) / np.tanh(drive_level)
    pbar.update(1)

    # 4. Target Ceiling Normalization (-1.0 dBFS Peak for Spotify safety)
    pbar.set_description("Normalizing to Spotify peak ceiling...")
    peak_ceiling = 10 ** (target_peak_db / 20.0)
    current_peak = np.max(np.abs(audio))
    if current_peak > 0:
        audio = audio * (peak_ceiling / current_peak)
    pbar.update(1)

    # 5. Convert to PCM Integer
    pbar.set_description("Preparing export buffer...")
    audio_int16 = (audio * 32767).clip(-32768, 32767).astype(np.int16)
    if channels == 2:
        audio_int16 = audio_int16.flatten()

    mastered_sound = AudioSegment(
        audio_int16.tobytes(), frame_rate=sample_rate, sample_width=2, channels=channels
    )
    pbar.update(1)

    # 6. Export WAV
    output_format = os.path.splitext(output_path)[1].replace(".", "")
    if not output_format:
        output_format = "wav"
        output_path += ".wav"

    pbar.set_description(f"Exporting '{os.path.basename(output_path)}'...")
    mastered_sound.export(output_path, format=output_format)
    pbar.update(1)
    pbar.close()

    # Audio Stats Report
    final_peak_db = 20 * np.log10(np.max(np.abs(audio)))

    print("\n--- MASTERING SUMMARY ---")
    print(f"🎵 Input File   : {os.path.basename(input_path)}")
    print(f"💾 Output File  : {os.path.basename(output_path)}")
    print(f"⚡ Peak Level   : {final_peak_db:.1f} dB (Ceiling: {target_peak_db} dBTP)")
    print("-------------------------\n")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description="Python Spotify-Target Audio Masterer")
    parser.add_argument("input", type=str, help="Path to input audio file")
    parser.add_argument(
        "-o", "--output", type=str, help="Custom output file path/filename"
    )
    parser.add_argument(
        "--peak", type=float, default=-1.0, help="Target Peak dBFS (Default: -1.0)"
    )
    parser.add_argument(
        "--drive", type=float, default=1.15, help="Saturation drive level"
    )
    parser.add_argument(
        "--air", type=float, default=0.12, help="High-frequency sheen level"
    )

    args = parser.parse_args()

    if not args.output:
        base_name, _ = os.path.splitext(args.input)
        args.output = f"{base_name}_Mastered.wav"

    master_track(
        args.input,
        args.output,
        target_peak_db=args.peak,
        drive_level=args.drive,
        air_boost=args.air,
    )
