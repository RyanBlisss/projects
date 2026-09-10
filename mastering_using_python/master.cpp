#include <algorithm>
#include <cmath>
#include <filesystem>
#include <iostream>
#include <string>
#include <vector>

// Define dr_wav implementation
#define DR_WAV_IMPLEMENTATION
#include "dr_wav.h"

namespace fs = std::filesystem;

// Simple Biquad Filter structure for High-Pass and High-Shelf
struct BiquadCoeffs {
  double b0, b1, b2, a0, a1, a2;
};

struct BiquadState {
  double x1 = 0, x2 = 0, y1 = 0, y2 = 0;
};

// Calculate Biquad Coefficients
BiquadCoeffs calculateHighPass(double sampleRate, double cutoffFreq,
                               double Q = 0.707) {
  double w0 = 2.0 * M_PI * cutoffFreq / sampleRate;
  double alpha = std::sin(w0) / (2.0 * Q);
  double cosw0 = std::cos(w0);

  BiquadCoeffs c;
  c.b0 = (1.0 + cosw0) / 2.0;
  c.b1 = -(1.0 + cosw0);
  c.b2 = (1.0 + cosw0) / 2.0;
  c.a0 = 1.0 + alpha;
  c.a1 = -2.0 * cosw0;
  c.a2 = 1.0 - alpha;
  return c;
}

BiquadCoeffs calculateHighShelf(double sampleRate, double cutoffFreq,
                                double gaindB, double Q = 0.707) {
  double A = std::pow(10.0, gaindB / 40.0);
  double w0 = 2.0 * M_PI * cutoffFreq / sampleRate;
  double alpha = std::sin(w0) / (2.0 * Q);
  double cosw0 = std::cos(w0);
  double beta = std::sqrt(A) / Q;

  BiquadCoeffs c;
  c.b0 = A * ((A + 1.0) + (A - 1.0) * cosw0 + beta * std::sin(w0));
  c.b1 = -2.0 * A * ((A - 1.0) + (A + 1.0) * cosw0);
  c.b2 = A * ((A + 1.0) + (A - 1.0) * cosw0 - beta * std::sin(w0));
  c.a0 = (A + 1.0) - (A - 1.0) * cosw0 + beta * std::sin(w0);
  c.a1 = 2.0 * ((A - 1.0) - (A + 1.0) * cosw0);
  c.a2 = (A + 1.0) - (A - 1.0) * cosw0 - beta * std::sin(w0);
  return c;
}

double processBiquadSample(double sample, const BiquadCoeffs &c,
                           BiquadState &s) {
  double out = (c.b0 / c.a0) * sample + (c.b1 / c.a0) * s.x1 +
               (c.b2 / c.a0) * s.x2 - (c.a1 / c.a0) * s.y1 -
               (c.a2 / c.a0) * s.y2;
  s.x2 = s.x1;
  s.x1 = sample;
  s.y2 = s.y1;
  s.y1 = out;
  return out;
}

// Simple Console Progress Bar Function
void printProgressBar(int step, int total, const std::string &desc) {
  int barWidth = 30;
  float progress = (float)step / total;
  int l = int(barWidth * progress);

  std::cout << "\r[";
  for (int i = 0; i < barWidth; ++i) {
    if (i < l)
      std::cout << "=";
    else if (i == l)
      std::cout << ">";
    else
      std::cout << " ";
  }
  std::cout << "] " << int(progress * 100.0) << "% - " << desc << std::flush;
}

void masterTrack(const std::string &inputPath, const std::string &outputPath,
                 double targetPeakDb = -1.0, double driveLevel = 1.15,
                 double airBoost = 0.12) {

  if (!fs::exists(inputPath)) {
    std::cerr << "Error: Input file '" << inputPath << "' not found.\n";
    return;
  }

  int totalSteps = 6;

  // 1. Load Audio File
  printProgressBar(0, totalSteps, "Decoding audio...");
  unsigned int channels;
  unsigned int sampleRate;
  drwav_uint64 totalFrameCount;

  // Read PCM frames as float32 directly
  float *pSampleData = drwav_open_file_and_read_pcm_frames_f32(
      inputPath.c_str(), &channels, &sampleRate, &totalFrameCount, NULL);

  if (pSampleData == NULL) {
    std::cerr << "\nError: Failed to load audio file. Ensure it is a valid WAV "
                 "file.\n";
    return;
  }

  size_t totalSampleCount = totalFrameCount * channels;
  std::vector<float> audio(pSampleData, pSampleData + totalSampleCount);
  drwav_free(pSampleData, NULL);
  printProgressBar(1, totalSteps, "Filtering frequencies...");

  // 2. Filtering (High-pass 30Hz & High-shelf boost)
  BiquadCoeffs hpCoeffs = calculateHighPass(sampleRate, 30.0);
  double shelfGainDb = airBoost * 15.0;
  BiquadCoeffs hsCoeffs = calculateHighShelf(sampleRate, 10000.0, shelfGainDb);

  std::vector<BiquadState> hpStates(channels);
  std::vector<BiquadState> hsStates(channels);

  for (size_t i = 0; i < audio.size(); ++i) {
    int ch = i % channels;
    double sample = audio[i];
    sample = processBiquadSample(sample, hpCoeffs, hpStates[ch]);
    sample = processBiquadSample(sample, hsCoeffs, hsStates[ch]);
    audio[i] = sample;
  }
  printProgressBar(2, totalSteps, "Applying analog saturation...");

  // 3. Saturation (Warmth & Glue via Tanh)
  double normDrive = std::tanh(driveLevel);
  for (auto &sample : audio) {
    sample = std::tanh(sample * driveLevel) / normDrive;
  }
  printProgressBar(3, totalSteps, "Normalizing to Spotify peak ceiling...");

  // 4. Target Ceiling Normalization (-1.0 dBFS Peak)
  float currentPeak = 0.0f;
  for (const auto &sample : audio) {
    currentPeak = std::max(currentPeak, std::abs(sample));
  }

  if (currentPeak > 0.0f) {
    float peakCeiling = std::pow(10.0f, targetPeakDb / 20.0f);
    float gainFactor = peakCeiling / currentPeak;
    for (auto &sample : audio) {
      sample *= gainFactor;
    }
  }
  printProgressBar(4, totalSteps, "Preparing export buffer...");

  // Convert float32 [-1.0, 1.0] to int16 PCM buffer
  std::vector<int16_t> pcm16Data(audio.size());
  for (size_t i = 0; i < audio.size(); ++i) {
    float val = std::clamp(audio[i], -1.0f, 1.0f);
    pcm16Data[i] = static_cast<int16_t>(val * 32767.0f);
  }

  printProgressBar(5, totalSteps, "Exporting file...");

  // 5 & 6. Export WAV
  drwav_data_format format;
  format.container = drwav_container_riff;
  format.format = DR_WAVE_FORMAT_PCM;
  format.channels = channels;
  format.sampleRate = sampleRate;
  format.bitsPerSample = 16;

  drwav wavOut;
  if (!drwav_init_file_write(&wavOut, outputPath.c_str(), &format, NULL)) {
    std::cerr << "\nError: Failed to create output file " << outputPath << "\n";
    return;
  }

  drwav_write_pcm_frames(&wavOut, totalFrameCount, pcm16Data.data());
  drwav_uninit(&wavOut);

  printProgressBar(6, totalSteps, "Complete!");
  std::cout << "\n";

  // Audio Stats Report
  float finalPeak = 0.0f;
  for (const auto &sample : audio) {
    finalPeak = std::max(finalPeak, std::abs(sample));
  }
  float finalPeakDb = 20.0f * std::log10(finalPeak);

  std::cout << "\n--- MASTERING SUMMARY ---\n";
  std::cout << "🎵 Input File   : " << fs::path(inputPath).filename().string()
            << "\n";
  std::cout << "💾 Output File  : " << fs::path(outputPath).filename().string()
            << "\n";
  std::cout << "⚡ Peak Level   : " << finalPeakDb
            << " dB (Ceiling: " << targetPeakDb << " dBTP)\n";
  std::cout << "-------------------------\n\n";
}

int main(int argc, char *argv[]) {
  if (argc < 2) {
    std::cout << "Usage: ./master <input_file.wav> [-o output_file.wav] "
                 "[--peak value] [--drive value] [--air value]\n";
    return 1;
  }

  std::string inputPath = argv[1];
  std::string outputPath = "";
  double peak = -1.0;
  double drive = 1.15;
  double air = 0.12;

  for (int i = 2; i < argc; ++i) {
    std::string arg = argv[i];
    if ((arg == "-o" || arg == "--output") && i + 1 < argc) {
      outputPath = argv[++i];
    } else if (arg == "--peak" && i + 1 < argc) {
      peak = std::stod(argv[++i]);
    } else if (arg == "--drive" && i + 1 < argc) {
      drive = std::stod(argv[++i]);
    } else if (arg == "--air" && i + 1 < argc) {
      air = std::stod(argv[++i]);
    }
  }

  if (outputPath.empty()) {
    fs::path p(inputPath);
    outputPath = p.parent_path() / (p.stem().string() + "_Mastered.wav");
  }

  masterTrack(inputPath, outputPath, peak, drive, air);
  return 0;
}
