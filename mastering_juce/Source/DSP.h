#pragma once

#include <algorithm>
#include <cmath>
#include <numeric>
#include <vector>

// The 3 mastering-chain values, used identically for the main track and every
// stem — each item in the app (main track or stem) owns one of these.
struct MasteringSettings {
  float drive = 1.15f;
  float air = 1.8f;
  float ceilingDb = -0.3f;
};

// RBJ biquad coefficients, ported 1:1 from the original
// mastering_using_python/master.cpp so that offline file rendering matches the
// original CLI's output exactly.
struct BiquadCoeffs {
  double b0 = 0, b1 = 0, b2 = 0, a0 = 1, a1 = 0, a2 = 0;
};

struct BiquadState {
  double x1 = 0, x2 = 0, y1 = 0, y2 = 0;

  void reset() { x1 = x2 = y1 = y2 = 0; }
};

inline BiquadCoeffs calculateHighPass(double sampleRate, double cutoffFreq,
                                      double Q = 0.707) {
  double w0 = 2.0 * juce::MathConstants<double>::pi * cutoffFreq / sampleRate;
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

inline BiquadCoeffs calculateHighShelf(double sampleRate, double cutoffFreq,
                                       double gaindB, double Q = 0.707) {
  double A = std::pow(10.0, gaindB / 40.0);
  double w0 = 2.0 * juce::MathConstants<double>::pi * cutoffFreq / sampleRate;
  double alpha = std::sin(w0) / (2.0 * Q);
  (void)alpha; // unused: shelf formula only needs beta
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

inline double processBiquadSample(double sample, const BiquadCoeffs &c,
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

// tanh analog-style saturation, normalised so unity input drive stays at unity
// gain.
inline double saturate(double sample, double drive) {
  return std::tanh(sample * drive) / std::tanh(drive);
}

// Simple single-sample peak limiter with independent attack/release smoothing,
// used to enforce the output ceiling in real time (the offline render instead
// uses whole-file peak normalisation, matching the original CLI exactly).
class PeakLimiter {
public:
  void prepare(double sampleRate) {
    attackCoeff = static_cast<float>(
        std::exp(-1.0 / (0.0005 * sampleRate))); // 0.5 ms attack
    releaseCoeff = static_cast<float>(
        std::exp(-1.0 / (0.100 * sampleRate))); // 100 ms release
    reset();
  }

  void reset() { envelope = 1.0f; }

  void setCeilingDb(float ceilingDbIn) {
    ceilingLinear = juce::Decibels::decibelsToGain(ceilingDbIn);
  }

  float processSample(float sample) {
    float absSample = std::abs(sample);
    float targetGain = absSample > ceilingLinear && absSample > 0.0f
                           ? ceilingLinear / absSample
                           : 1.0f;

    float coeff = targetGain < envelope ? attackCoeff : releaseCoeff;
    envelope = targetGain + coeff * (envelope - targetGain);
    envelope = std::min(envelope, 1.0f);

    return sample * envelope;
  }

private:
  float envelope = 1.0f;
  float ceilingLinear = 0.9661f; // -0.3 dB
  float attackCoeff = 0.0f;
  float releaseCoeff = 0.0f;
};

// Integrated (gated) loudness per ITU-R BS.1770-4 / EBU R128: K-weight (a
// high-shelf + a high-pass, reusing the RBJ formulas above at the standard
// BS.1770 frequencies/Q/gain), measure mean-square power over 400ms blocks
// with 100ms hop, then apply the absolute (-70 LUFS) and relative (-10 LU
// below the ungated mean) gates before averaging. Used both for the offline
// export normalisation target and for matching preview playback loudness.
inline double calculateIntegratedLUFS(const juce::AudioBuffer<float> &buffer,
                                      double sampleRate) {
  int numChannels = buffer.getNumChannels();
  int numSamples = buffer.getNumSamples();
  if (numChannels == 0 || numSamples == 0)
    return -70.0;

  BiquadCoeffs preFilter = calculateHighShelf(
      sampleRate, 1681.9744509555319, 3.99984385397, 0.7071752369554193);
  BiquadCoeffs rlbFilter =
      calculateHighPass(sampleRate, 38.13547087602444, 0.5003270373238773);

  std::vector<std::vector<float>> weighted(
      (size_t)numChannels, std::vector<float>((size_t)numSamples));

  for (int ch = 0; ch < numChannels; ++ch) {
    BiquadState s1, s2;
    auto *data = buffer.getReadPointer(ch);
    for (int i = 0; i < numSamples; ++i) {
      double x = data[i];
      x = processBiquadSample(x, preFilter, s1);
      x = processBiquadSample(x, rlbFilter, s2);
      weighted[(size_t)ch][(size_t)i] = (float)x;
    }
  }

  int blockSize = (int)std::round(0.4 * sampleRate);
  int hopSize = (int)std::round(0.1 * sampleRate);
  if (blockSize <= 0 || numSamples < blockSize) {
    blockSize = numSamples;
    hopSize = numSamples;
  }

  std::vector<double> blockPowers;
  for (int start = 0; start + blockSize <= numSamples; start += hopSize) {
    double sumSq = 0.0;
    for (int ch = 0; ch < numChannels; ++ch) {
      double chSum = 0.0;
      auto &chData = weighted[(size_t)ch];
      for (int i = 0; i < blockSize; ++i) {
        double v = chData[(size_t)(start + i)];
        chSum += v * v;
      }
      sumSq += chSum / (double)blockSize; // per-channel mean square, weight 1.0
    }
    blockPowers.push_back(sumSq);
  }

  if (blockPowers.empty())
    return -70.0;

  auto powerToLufs = [](double power) {
    return power > 0.0 ? -0.691 + 10.0 * std::log10(power) : -70.0;
  };

  std::vector<double> gated;
  for (auto p : blockPowers)
    if (powerToLufs(p) > -70.0)
      gated.push_back(p);

  if (gated.empty())
    return -70.0;

  double meanPower =
      std::accumulate(gated.begin(), gated.end(), 0.0) / (double)gated.size();
  double relativeThresholdLufs = powerToLufs(meanPower) - 10.0;

  std::vector<double> gated2;
  for (auto p : gated)
    if (powerToLufs(p) > relativeThresholdLufs)
      gated2.push_back(p);

  if (gated2.empty())
    return powerToLufs(meanPower);

  double finalMeanPower = std::accumulate(gated2.begin(), gated2.end(), 0.0) /
                          (double)gated2.size();
  return powerToLufs(finalMeanPower);
}
