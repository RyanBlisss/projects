#pragma once

#include <juce_audio_processors/juce_audio_processors.h>
#include <juce_audio_utils/juce_audio_utils.h>

#include "DSP.h"

//==============================================================================
// One stem (or, for a song with no stems, the song's own single file) as fed
// to the offline renderer: its own mastering settings plus mixer gain/pan/mute.
struct StemRenderSpec
{
    juce::File wavFile;
    MasteringSettings settings;
    float gainDb = 0.0f;
    float pan = 0.0f; // -1 (left) .. +1 (right)
    bool effectiveMute = false;
    // False only for the implicit single-source wrapper used when a song has no
    // real stems — that case must go through the main chain exactly once, not
    // once as a "stem" and again as the main track (which would double-filter
    // and double-saturate vs. the original single-pass algorithm).
    bool applyStemDsp = true;
    // -1 = sums straight into the master mix; else index into SongRenderSpec::groups.
    int groupIndex = -1;
};

// A group sub-mix: stems routed to the same group sum together, then that sum
// runs through the group's own HPF/shelf/saturation and gain before feeding
// into the master mix alongside any directly-routed (groupIndex == -1) stems.
struct GroupRenderSpec
{
    MasteringSettings settings;
    float gainDb = 0.0f;
    bool effectiveMute = false;
};

struct SongRenderSpec
{
    std::vector<StemRenderSpec> stems;
    std::vector<GroupRenderSpec> groups;
    MasteringSettings mainSettings;
    juce::File outputFile;
    double targetLufs = -6.0; // integrated loudness target for export
};

//==============================================================================
namespace RenderHelpers
{
    // Reads one stem's file, applies its own HPF/shelf/saturation (unless it's
    // the no-DSP implicit single-source case) + gain/pan, and reports its
    // sample rate/channel/length so the caller can align it with the others.
    inline bool readAndProcessStem (juce::AudioFormatManager& formatManager, const StemRenderSpec& spec,
                                    juce::AudioBuffer<float>& outBuffer, double& outSampleRate,
                                    juce::String& outError)
    {
        std::unique_ptr<juce::AudioFormatReader> reader (formatManager.createReaderFor (spec.wavFile));
        if (reader == nullptr)
        {
            outError = "Could not read stem: " + spec.wavFile.getFileName();
            return false;
        }

        outSampleRate = reader->sampleRate;
        auto frames = reader->lengthInSamples;
        outBuffer.setSize ((int) reader->numChannels, (int) frames);
        reader->read (&outBuffer, 0, (int) frames, 0, true, true);

        if (! spec.effectiveMute)
        {
            if (spec.applyStemDsp)
            {
                BiquadCoeffs hp = calculateHighPass (outSampleRate, 30.0);
                BiquadCoeffs shelf = calculateHighShelf (outSampleRate, 10000.0, spec.settings.air);
                std::vector<BiquadState> hpStates ((size_t) outBuffer.getNumChannels());
                std::vector<BiquadState> shelfStates ((size_t) outBuffer.getNumChannels());

                for (int ch = 0; ch < outBuffer.getNumChannels(); ++ch)
                {
                    auto* data = outBuffer.getWritePointer (ch);
                    for (int s = 0; s < outBuffer.getNumSamples(); ++s)
                    {
                        double sample = data[s];
                        sample = processBiquadSample (sample, hp, hpStates[(size_t) ch]);
                        sample = processBiquadSample (sample, shelf, shelfStates[(size_t) ch]);
                        sample = saturate (sample, spec.settings.drive);
                        data[s] = (float) sample;
                    }
                }
            }

            outBuffer.applyGain (juce::Decibels::decibelsToGain (spec.gainDb));

            if (outBuffer.getNumChannels() >= 2)
            {
                float leftGain = spec.pan <= 0.0f ? 1.0f : 1.0f - spec.pan;
                float rightGain = spec.pan >= 0.0f ? 1.0f : 1.0f + spec.pan;
                outBuffer.applyGain (0, 0, outBuffer.getNumSamples(), leftGain);
                outBuffer.applyGain (1, 0, outBuffer.getNumSamples(), rightGain);
            }
        }
        else
        {
            outBuffer.clear();
        }

        return true;
    }

    // Reads + processes every stem, then sums them (zero-padding to the
    // longest one, duplicating a mono stem's signal into a stereo mix's right
    // channel) into one buffer. Returns false (with outError set) on failure.
    inline bool buildStemMix (juce::AudioFormatManager& formatManager, const std::vector<StemRenderSpec>& stems,
                              const std::vector<GroupRenderSpec>& groups,
                              juce::AudioBuffer<float>& mixBuffer, double& outSampleRate, juce::String& outError,
                              std::function<void (float)> onProgress = nullptr)
    {
        auto numStems = (int) stems.size();
        if (numStems == 0)
        {
            outError = "No audio source to master.";
            return false;
        }

        std::vector<juce::AudioBuffer<float>> stemBuffers;
        stemBuffers.reserve ((size_t) numStems);

        int numChannels = 1;
        juce::int64 maxFrames = 0;
        double sampleRate = 44100.0;

        for (int i = 0; i < numStems; ++i)
        {
            juce::AudioBuffer<float> buffer;
            if (! readAndProcessStem (formatManager, stems[(size_t) i], buffer, sampleRate, outError))
                return false;

            numChannels = juce::jmax (numChannels, buffer.getNumChannels());
            maxFrames = juce::jmax (maxFrames, (juce::int64) buffer.getNumSamples());
            stemBuffers.push_back (std::move (buffer));

            if (onProgress)
                onProgress ((float) (i + 1) / (float) numStems);
        }

        // Stage 1: stems routed to a group sum into that group's own buffer
        // first; ungrouped stems (groupIndex == -1) go straight to the master.
        std::vector<juce::AudioBuffer<float>> groupBuffers (groups.size());
        for (auto& gb : groupBuffers)
        {
            gb.setSize (numChannels, (int) maxFrames);
            gb.clear();
        }

        mixBuffer.setSize (numChannels, (int) maxFrames);
        mixBuffer.clear();

        for (int i = 0; i < numStems; ++i)
        {
            auto& sb = stemBuffers[(size_t) i];
            auto groupIndex = stems[(size_t) i].groupIndex;
            auto& target = (groupIndex >= 0 && groupIndex < (int) groupBuffers.size()) ? groupBuffers[(size_t) groupIndex]
                                                                                       : mixBuffer;

            auto chansToCopy = juce::jmin (numChannels, sb.getNumChannels());
            for (int ch = 0; ch < chansToCopy; ++ch)
                target.addFrom (ch, 0, sb, ch, 0, sb.getNumSamples());

            if (numChannels >= 2 && sb.getNumChannels() == 1)
                target.addFrom (1, 0, sb, 0, 0, sb.getNumSamples());
        }

        // Stage 2: each group's summed output runs through the group's own
        // HPF/shelf/saturation and gain, then joins the master mix alongside
        // anything routed directly (groupIndex == -1).
        for (size_t b = 0; b < groups.size(); ++b)
        {
            if (groups[b].effectiveMute)
                continue;

            auto& gb = groupBuffers[b];

            BiquadCoeffs hp = calculateHighPass (sampleRate, 30.0);
            BiquadCoeffs shelf = calculateHighShelf (sampleRate, 10000.0, groups[b].settings.air);
            std::vector<BiquadState> hpStates ((size_t) gb.getNumChannels());
            std::vector<BiquadState> shelfStates ((size_t) gb.getNumChannels());

            for (int ch = 0; ch < gb.getNumChannels(); ++ch)
            {
                auto* data = gb.getWritePointer (ch);
                for (int s = 0; s < gb.getNumSamples(); ++s)
                {
                    double sample = data[s];
                    sample = processBiquadSample (sample, hp, hpStates[(size_t) ch]);
                    sample = processBiquadSample (sample, shelf, shelfStates[(size_t) ch]);
                    sample = saturate (sample, groups[b].settings.drive);
                    data[s] = (float) sample;
                }
            }

            gb.applyGain (juce::Decibels::decibelsToGain (groups[b].gainDb));

            for (int ch = 0; ch < numChannels; ++ch)
                mixBuffer.addFrom (ch, 0, gb, ch, 0, gb.getNumSamples());
        }

        outSampleRate = sampleRate;
        return true;
    }
}

//==============================================================================
// Runs the offline "Master File" render on a background thread: each stem gets
// its own HPF/shelf/saturation + gain/pan pass, the stems sum together, then
// the summed bus goes through the main track's own HPF/shelf/saturation,
// normalised to its integrated-loudness target with the ceiling enforced as a
// true-peak safety clamp — replicating the original mastering_using_python/
// master.cpp algorithm's single-pass shape for the no-stems case.
class OfflineRenderJob : public juce::Thread
{
public:
    OfflineRenderJob (juce::AudioFormatManager& afm)
        : juce::Thread ("MasteringOfflineRender"), formatManager (afm)
    {
    }

    void start (SongRenderSpec spec, std::function<void (bool, juce::String, double, float)> onFinished)
    {
        renderSpec = std::move (spec);
        completionCallback = std::move (onFinished);
        progress.store (0.0f);
        startThread();
    }

    float getProgress() const { return progress.load(); }

    void run() override
    {
        bool success = false;
        juce::String errorMessage;
        double achievedLufs = -70.0;
        float achievedPeakDb = -100.0f;

        juce::AudioBuffer<float> mixBuffer;
        double sampleRate = 44100.0;

        bool ok = RenderHelpers::buildStemMix (formatManager, renderSpec.stems, renderSpec.groups, mixBuffer,
            sampleRate, errorMessage, [this] (float p) { progress.store (0.05f + 0.55f * p); });

        if (ok && ! threadShouldExit())
        {
            progress.store (0.65f);

            auto numChannels = mixBuffer.getNumChannels();
            auto numFrames = mixBuffer.getNumSamples();

            BiquadCoeffs hp = calculateHighPass (sampleRate, 30.0);
            BiquadCoeffs shelf = calculateHighShelf (sampleRate, 10000.0, renderSpec.mainSettings.air);
            std::vector<BiquadState> hpStates ((size_t) numChannels);
            std::vector<BiquadState> shelfStates ((size_t) numChannels);

            for (int ch = 0; ch < numChannels; ++ch)
            {
                auto* data = mixBuffer.getWritePointer (ch);
                for (int i = 0; i < numFrames; ++i)
                {
                    double s = data[i];
                    s = processBiquadSample (s, hp, hpStates[(size_t) ch]);
                    s = processBiquadSample (s, shelf, shelfStates[(size_t) ch]);
                    data[i] = (float) s;
                }
            }
            progress.store (0.75f);

            for (int ch = 0; ch < numChannels; ++ch)
            {
                auto* data = mixBuffer.getWritePointer (ch);
                for (int i = 0; i < numFrames; ++i)
                    data[i] = (float) saturate (data[i], renderSpec.mainSettings.drive);
            }
            progress.store (0.85f);

            // Normalise to the integrated-loudness target, then treat the
            // ceiling as a true-peak safety clamp (backs off further only if
            // hitting the target LUFS would push peaks past it).
            double measuredLufs = calculateIntegratedLUFS (mixBuffer, sampleRate);
            float gainDb = (float) (renderSpec.targetLufs - measuredLufs);
            mixBuffer.applyGain (juce::Decibels::decibelsToGain (gainDb));

            float currentPeak = 0.0f;
            for (int ch = 0; ch < numChannels; ++ch)
                currentPeak = std::max (currentPeak, mixBuffer.getMagnitude (ch, 0, numFrames));

            float ceilingLinear = juce::Decibels::decibelsToGain (renderSpec.mainSettings.ceilingDb);
            if (currentPeak > ceilingLinear && currentPeak > 0.0f)
                mixBuffer.applyGain (ceilingLinear / currentPeak);

            // What actually ended up in the file, for display purposes.
            achievedLufs = calculateIntegratedLUFS (mixBuffer, sampleRate);
            float finalPeak = 0.0f;
            for (int ch = 0; ch < numChannels; ++ch)
                finalPeak = std::max (finalPeak, mixBuffer.getMagnitude (ch, 0, numFrames));
            achievedPeakDb = finalPeak > 0.0f ? juce::Decibels::gainToDecibels (finalPeak) : -100.0f;

            progress.store (0.92f);

            juce::WavAudioFormat wavFormat;
            std::unique_ptr<juce::FileOutputStream> outStream (renderSpec.outputFile.createOutputStream());

            if (outStream == nullptr)
            {
                errorMessage = "Could not create output file.";
            }
            else
            {
                std::unique_ptr<juce::AudioFormatWriter> writer (
                    wavFormat.createWriterFor (outStream.get(), sampleRate,
                                                (unsigned int) numChannels, 16, {}, 0));

                if (writer == nullptr)
                {
                    errorMessage = "Could not create WAV writer.";
                }
                else
                {
                    outStream.release(); // writer now owns the stream
                    writer->writeFromAudioSampleBuffer (mixBuffer, 0, numFrames);
                    success = true;
                }
            }
        }

        progress.store (1.0f);
        juce::MessageManager::callAsync ([cb = completionCallback, success, errorMessage, achievedLufs, achievedPeakDb]
        {
            if (cb)
                cb (success, errorMessage, achievedLufs, achievedPeakDb);
        });
    }

private:
    juce::AudioFormatManager& formatManager;
    SongRenderSpec renderSpec;
    std::atomic<float> progress { 0.0f };
    std::function<void (bool, juce::String, double, float)> completionCallback;
};

//==============================================================================
// Renders the current song's stems (each with its own DSP applied, summed) to
// a small temp WAV for waveform display, and separately measures the
// integrated loudness of what the *main mastering chain* (HPF/shelf/
// saturation, using the song's current main settings) would actually produce
// from that mix — so the real-time preview gain (applied post-chain, in
// processBlock) lands on the requested preview LUFS target instead of
// whatever level the raw, unprocessed mix happens to sit at. Not a "master"
// — just an analysis + monitoring aid.
class MixAnalysisJob : public juce::Thread
{
public:
    MixAnalysisJob (juce::AudioFormatManager& afm)
        : juce::Thread ("MasteringMixAnalysis"), formatManager (afm)
    {
    }

    void start (std::vector<StemRenderSpec> stems, std::vector<GroupRenderSpec> groups, juce::File outputWavFile,
               MasteringSettings mainSettingsIn, std::function<void (bool, juce::File, double)> onFinished)
    {
        stemSpecs = std::move (stems);
        groupSpecs = std::move (groups);
        outputFile = outputWavFile;
        mainSettings = mainSettingsIn;
        completionCallback = std::move (onFinished);
        startThread();
    }

    void run() override
    {
        bool success = false;
        double measuredLufs = -70.0;

        juce::AudioBuffer<float> mixBuffer;
        double sampleRate = 44100.0;
        juce::String error;

        if (RenderHelpers::buildStemMix (formatManager, stemSpecs, groupSpecs, mixBuffer, sampleRate, error) && ! threadShouldExit())
        {
            auto numChannels = mixBuffer.getNumChannels();
            auto numFrames = mixBuffer.getNumSamples();

            // Loudness estimate: run the SAME main-chain HPF/shelf/saturation
            // the live engine applies (on a scratch copy), then measure that
            // — this is what preview will actually sound like before the
            // preview gain stage, so the gain computed from it lands
            // correctly post-chain instead of pre-chain.
            juce::AudioBuffer<float> chainBuffer;
            chainBuffer.makeCopyOf (mixBuffer);

            BiquadCoeffs hp = calculateHighPass (sampleRate, 30.0);
            BiquadCoeffs shelf = calculateHighShelf (sampleRate, 10000.0, mainSettings.air);
            std::vector<BiquadState> hpStates ((size_t) numChannels);
            std::vector<BiquadState> shelfStates ((size_t) numChannels);

            for (int ch = 0; ch < numChannels; ++ch)
            {
                auto* data = chainBuffer.getWritePointer (ch);
                for (int i = 0; i < numFrames; ++i)
                {
                    double s = data[i];
                    s = processBiquadSample (s, hp, hpStates[(size_t) ch]);
                    s = processBiquadSample (s, shelf, shelfStates[(size_t) ch]);
                    s = saturate (s, mainSettings.drive);
                    data[i] = (float) s;
                }
            }

            measuredLufs = calculateIntegratedLUFS (chainBuffer, sampleRate);

            // Peak-normalise (not loudness-normalise) the RAW mix purely so
            // the waveform has a clean, consistent shape as stems are
            // added/removed — a display concern only, separate from the
            // loudness estimate above.
            float peak = 0.0f;
            for (int ch = 0; ch < numChannels; ++ch)
                peak = std::max (peak, mixBuffer.getMagnitude (ch, 0, numFrames));
            if (peak > 0.0f)
                mixBuffer.applyGain (0.95f / peak);

            juce::WavAudioFormat wavFormat;
            std::unique_ptr<juce::FileOutputStream> outStream (outputFile.createOutputStream());
            if (outStream != nullptr)
            {
                std::unique_ptr<juce::AudioFormatWriter> writer (
                    wavFormat.createWriterFor (outStream.get(), sampleRate,
                                                (unsigned int) numChannels, 16, {}, 0));
                if (writer != nullptr)
                {
                    outStream.release();
                    writer->writeFromAudioSampleBuffer (mixBuffer, 0, numFrames);
                    success = true;
                }
            }
        }

        juce::MessageManager::callAsync ([cb = completionCallback, success, file = outputFile, measuredLufs]
        {
            if (cb)
                cb (success, file, measuredLufs);
        });
    }

private:
    juce::AudioFormatManager& formatManager;
    std::vector<StemRenderSpec> stemSpecs;
    std::vector<GroupRenderSpec> groupSpecs;
    juce::File outputFile;
    MasteringSettings mainSettings;
    std::function<void (bool, juce::File, double)> completionCallback;
};

//==============================================================================
// Transcodes any dropped file (mp3, m4a/aac, flac, aiff...) to an intermediate
// PCM WAV on a background thread before it ever reaches the DSP chain, so the
// mastering algorithm always runs on a known-good decoded source.
struct ImportResult
{
    bool success = false;
    juce::File wavFile;
    juce::String errorMessage;
    double sampleRate = 0.0;
    double durationSeconds = 0.0;
    int numChannels = 0;
};

class FileImportJob : public juce::Thread
{
public:
    FileImportJob (juce::AudioFormatManager& afm)
        : juce::Thread ("MasteringFileImport"), formatManager (afm)
    {
    }

    void start (const juce::File& input, std::function<void (ImportResult)> onFinished)
    {
        inputFile = input;
        completionCallback = std::move (onFinished);
        progress.store (0.0f);
        startThread();
    }

    float getProgress() const { return progress.load(); }

    void run() override
    {
        ImportResult result;

        std::unique_ptr<juce::AudioFormatReader> reader (formatManager.createReaderFor (inputFile));

        if (reader == nullptr)
        {
            result.errorMessage = "Could not decode input file (unsupported or corrupt).";
        }
        else
        {
            result.sampleRate = reader->sampleRate;
            result.numChannels = (int) reader->numChannels;
            result.durationSeconds = reader->sampleRate > 0.0
                                          ? (double) reader->lengthInSamples / reader->sampleRate
                                          : 0.0;

            if (inputFile.hasFileExtension (".wav"))
            {
                // Already a WAV — no transcoding necessary.
                result.success = true;
                result.wavFile = inputFile;
            }
            else
            {
                auto outputFile = juce::File::getSpecialLocation (juce::File::tempDirectory)
                                     .getChildFile (inputFile.getFileNameWithoutExtension() + "_import")
                                     .withFileExtension (".wav")
                                     .getNonexistentSibling();

                auto numChannels = result.numChannels;
                auto totalFrames = reader->lengthInSamples;
                double sampleRate = result.sampleRate;

                juce::WavAudioFormat wavFormat;
                std::unique_ptr<juce::FileOutputStream> outStream (outputFile.createOutputStream());

                if (outStream == nullptr)
                {
                    result.errorMessage = "Could not create temporary WAV file.";
                }
                else
                {
                    std::unique_ptr<juce::AudioFormatWriter> writer (
                        wavFormat.createWriterFor (outStream.get(), sampleRate,
                                                    (unsigned int) numChannels, 24, {}, 0));

                    if (writer == nullptr)
                    {
                        result.errorMessage = "Could not create WAV writer.";
                    }
                    else
                    {
                        outStream.release(); // writer now owns the stream

                        const int blockSize = 65536;
                        juce::AudioBuffer<float> buffer (numChannels, blockSize);
                        juce::int64 framesDone = 0;

                        while (framesDone < totalFrames && ! threadShouldExit())
                        {
                            auto framesThisBlock = (int) juce::jmin ((juce::int64) blockSize, totalFrames - framesDone);
                            reader->read (&buffer, 0, framesThisBlock, framesDone, true, true);
                            writer->writeFromAudioSampleBuffer (buffer, 0, framesThisBlock);
                            framesDone += framesThisBlock;
                            progress.store (totalFrames > 0 ? (float) ((double) framesDone / (double) totalFrames) : 1.0f);
                        }

                        result.success = ! threadShouldExit();
                        result.wavFile = outputFile;
                    }
                }
            }
        }

        progress.store (1.0f);
        juce::MessageManager::callAsync ([cb = completionCallback, result]
        {
            if (cb)
                cb (result);
        });
    }

private:
    juce::AudioFormatManager& formatManager;
    juce::File inputFile;
    std::atomic<float> progress { 0.0f };
    std::function<void (ImportResult)> completionCallback;
};
