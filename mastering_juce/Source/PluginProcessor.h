#pragma once

#include <juce_audio_processors/juce_audio_processors.h>
#include <juce_audio_utils/juce_audio_utils.h>
#include <juce_dsp/juce_dsp.h>

#include "DSP.h"
#include "BackgroundJobs.h"
#include "PlaylistManager.h"

namespace ParamIDs
{
    static const juce::String drive       = "drive";
    static const juce::String air         = "air";
    static const juce::String peakCeiling = "peak_ceiling";
}

//==============================================================================
// One stem's real-time playback leaf: plays its own file and applies its own
// HPF/shelf/saturation/ceiling + gain/pan/mute before being summed by the
// SongPlaybackEngine's mixer. `applyDsp = false` is used for the implicit
// single-source case (a song with no real stems) so the signal is shaped only
// once, by the downstream main chain — matching the offline renderer exactly.
class StemTransportSource : public juce::AudioTransportSource
{
public:
    void prepareDsp (double sampleRateIn)
    {
        sampleRate = sampleRateIn;
        hpCoeffs = calculateHighPass (sampleRate, 30.0);
        shelfCoeffs = calculateHighShelf (sampleRate, 10000.0, airAtomic.load());
        lastAirForShelf = airAtomic.load();
        hpStates.assign (2, BiquadState());
        shelfStates.assign (2, BiquadState());
        limiter.prepare (sampleRate);
    }

    void setSettings (const MasteringSettings& s)
    {
        driveAtomic.store (s.drive);
        airAtomic.store (s.air);
        ceilingAtomic.store (s.ceilingDb);
    }

    void setMixState (float gainDbIn, float panIn, bool muteIn)
    {
        gainDbAtomic.store (gainDbIn);
        panAtomic.store (panIn);
        muteAtomic.store (muteIn);
    }

    void setApplyDsp (bool shouldApply) { applyDsp = shouldApply; }

    void getNextAudioBlock (const juce::AudioSourceChannelInfo& info) override
    {
        AudioTransportSource::getNextAudioBlock (info);

        if (muteAtomic.load())
        {
            info.clearActiveBufferRegion();
            return;
        }

        if (applyDsp)
        {
            float air = airAtomic.load();
            if (std::abs (air - lastAirForShelf) > 0.001f)
            {
                shelfCoeffs = calculateHighShelf (sampleRate, 10000.0, air);
                lastAirForShelf = air;
            }

            limiter.setCeilingDb (ceilingAtomic.load());
            double drive = (double) driveAtomic.load();

            for (int ch = 0; ch < info.buffer->getNumChannels(); ++ch)
            {
                auto* data = info.buffer->getWritePointer (ch, info.startSample);
                auto stateIdx = (size_t) juce::jmin (ch, (int) hpStates.size() - 1);

                for (int i = 0; i < info.numSamples; ++i)
                {
                    double s = data[i];
                    s = processBiquadSample (s, hpCoeffs, hpStates[stateIdx]);
                    s = processBiquadSample (s, shelfCoeffs, shelfStates[stateIdx]);
                    s = saturate (s, drive);
                    data[i] = limiter.processSample ((float) s);
                }
            }
        }

        info.buffer->applyGain (info.startSample, info.numSamples,
                                juce::Decibels::decibelsToGain (gainDbAtomic.load()));

        if (info.buffer->getNumChannels() >= 2)
        {
            float pan = panAtomic.load();
            float leftGain = pan <= 0.0f ? 1.0f : 1.0f - pan;
            float rightGain = pan >= 0.0f ? 1.0f : 1.0f + pan;
            info.buffer->applyGain (0, info.startSample, info.numSamples, leftGain);
            info.buffer->applyGain (1, info.startSample, info.numSamples, rightGain);
        }
    }

private:
    bool applyDsp = true;
    double sampleRate = 44100.0;
    BiquadCoeffs hpCoeffs, shelfCoeffs;
    float lastAirForShelf = -1000.0f;
    std::vector<BiquadState> hpStates, shelfStates;
    PeakLimiter limiter;

    std::atomic<float> driveAtomic { 1.15f };
    std::atomic<float> airAtomic { 1.8f };
    std::atomic<float> ceilingAtomic { -0.3f };
    std::atomic<float> gainDbAtomic { 0.0f };
    std::atomic<float> panAtomic { 0.0f };
    std::atomic<bool> muteAtomic { false };
};

//==============================================================================
// One group sub-mix: sums whichever StemTransportSources are routed to it, runs
// the sum through the group's own HPF/shelf/saturation + ceiling (mirroring a
// stem's chain, so a group can be shaped on its own), applies the group's gain,
// and can be muted. It still pulls from its inputs while muted so their
// transport positions keep advancing in sync — only the output is silenced.
class GroupAudioSource : public juce::AudioSource
{
public:
    void prepareToPlay (int samplesPerBlockExpected, double sampleRateIn) override
    {
        mixer.prepareToPlay (samplesPerBlockExpected, sampleRateIn);
        prepareDsp (sampleRateIn);
    }

    void releaseResources() override { mixer.releaseResources(); }

    void prepareDsp (double sampleRateIn)
    {
        sampleRate = sampleRateIn;
        hpCoeffs = calculateHighPass (sampleRate, 30.0);
        shelfCoeffs = calculateHighShelf (sampleRate, 10000.0, airAtomic.load());
        lastAirForShelf = airAtomic.load();
        hpStates.assign (2, BiquadState());
        shelfStates.assign (2, BiquadState());
        limiter.prepare (sampleRate);
    }

    void setSettings (const MasteringSettings& s)
    {
        driveAtomic.store (s.drive);
        airAtomic.store (s.air);
        ceilingAtomic.store (s.ceilingDb);
    }

    void getNextAudioBlock (const juce::AudioSourceChannelInfo& info) override
    {
        mixer.getNextAudioBlock (info);

        float air = airAtomic.load();
        if (std::abs (air - lastAirForShelf) > 0.001f)
        {
            shelfCoeffs = calculateHighShelf (sampleRate, 10000.0, air);
            lastAirForShelf = air;
        }

        limiter.setCeilingDb (ceilingAtomic.load());
        double drive = (double) driveAtomic.load();

        for (int ch = 0; ch < info.buffer->getNumChannels(); ++ch)
        {
            auto* data = info.buffer->getWritePointer (ch, info.startSample);
            auto stateIdx = (size_t) juce::jmin (ch, (int) hpStates.size() - 1);

            for (int i = 0; i < info.numSamples; ++i)
            {
                double s = data[i];
                s = processBiquadSample (s, hpCoeffs, hpStates[stateIdx]);
                s = processBiquadSample (s, shelfCoeffs, shelfStates[stateIdx]);
                s = saturate (s, drive);
                data[i] = limiter.processSample ((float) s);
            }
        }

        info.buffer->applyGain (info.startSample, info.numSamples, gainAtomic.load());
        if (muteAtomic.load())
            info.clearActiveBufferRegion();
    }

    void addInput (juce::AudioSource* source) { mixer.addInputSource (source, false); }
    void removeInput (juce::AudioSource* source) { mixer.removeInputSource (source); }
    void removeAllInputs() { mixer.removeAllInputs(); }
    void setGainDb (float g) { gainAtomic.store (juce::Decibels::decibelsToGain (g)); }
    void setMute (bool m) { muteAtomic.store (m); }

private:
    double sampleRate = 44100.0;
    BiquadCoeffs hpCoeffs, shelfCoeffs;
    float lastAirForShelf = -1000.0f;
    std::vector<BiquadState> hpStates, shelfStates;
    PeakLimiter limiter;

    juce::MixerAudioSource mixer;
    std::atomic<float> driveAtomic { 1.15f };
    std::atomic<float> airAtomic { 1.8f };
    std::atomic<float> ceilingAtomic { -0.3f };
    std::atomic<float> gainAtomic { 1.0f };
    std::atomic<bool> muteAtomic { false };
};

//==============================================================================
// Owns the set of StemTransportSources for whichever song is currently loaded
// (one implicit source for a song with no stems), routes each through its
// assigned group bus (or straight to the master mix if unassigned), and
// exposes a single play/stop/seek facade so the editor's transport controls
// the whole song regardless of how many stems or groups it has.
class SongPlaybackEngine : public juce::AudioSource
{
public:
    void prepareToPlay (int samplesPerBlockExpected, double sampleRateIn) override
    {
        blockSize = samplesPerBlockExpected;
        sampleRate = sampleRateIn;
        mixer.prepareToPlay (samplesPerBlockExpected, sampleRateIn);
        for (auto* b : groupSources)
            b->prepareToPlay (samplesPerBlockExpected, sampleRateIn);
        prepared = true;
    }

    void releaseResources() override
    {
        mixer.releaseResources();
        for (auto* b : groupSources)
            b->releaseResources();
    }

    void getNextAudioBlock (const juce::AudioSourceChannelInfo& info) override
    {
        mixer.getNextAudioBlock (info);
    }

    void loadSong (const PlaylistManager::Entry& entry, juce::AudioFormatManager& fm,
                   juce::TimeSliceThread& readAhead)
    {
        clear();

        bool anyGroupSolo = entry.anyGroupSoloed();
        for (auto& group : entry.groups)
        {
            auto groupSource = std::make_unique<GroupAudioSource>();
            groupSource->setSettings (group.settings);
            groupSource->setGainDb (group.gainDb);
            groupSource->setMute (group.mute || (anyGroupSolo && ! group.solo));

            if (prepared)
                groupSource->prepareToPlay (blockSize, sampleRate);

            auto* groupPtr = groupSource.release();
            groupSources.add (groupPtr);
            mixer.addInputSource (groupPtr, false);
        }

        if (entry.stems.empty())
        {
            addStemSource (entry.workingWavFile, entry.settings, 0.0f, 0.0f, false, false, -1, fm, readAhead);
        }
        else
        {
            bool anySolo = entry.anyStemSoloed();
            for (auto& s : entry.stems)
            {
                if (s.status != StemEntry::Status::Ready)
                    continue;
                bool effMute = s.mute || (anySolo && ! s.solo);
                addStemSource (s.workingWavFile, s.settings, s.gainDb, s.pan, effMute, true, s.groupIndex, fm, readAhead);
            }
        }
    }

    // Adds one stem that just finished importing to an already-loaded song.
    void addLateStem (const StemEntry& s, juce::AudioFormatManager& fm, juce::TimeSliceThread& readAhead,
                      bool anySolo)
    {
        bool effMute = s.mute || (anySolo && ! s.solo);
        bool wasPlaying = isPlaying();
        addStemSource (s.workingWavFile, s.settings, s.gainDb, s.pan, effMute, true, s.groupIndex, fm, readAhead);

        if (wasPlaying && ! stemTransports.isEmpty())
        {
            stemTransports.getLast()->setPosition (getPosition());
            stemTransports.getLast()->start();
        }
    }

    // Re-applies mute/solo/gain/pan for every stem transport, and every group's
    // own settings/gain/mute, from the entry's current data (called after the
    // user toggles mute/solo/gain/group-assignment on any stem or group). Only
    // actually moves a stem between mixers if its group assignment changed
    // since the last call — otherwise every unrelated playlist change (e.g.
    // muting a different stem) would needlessly tear down and re-prepare
    // transports that didn't move, risking an audible glitch.
    void refreshMixState (const PlaylistManager::Entry& entry)
    {
        bool anySolo = entry.anyStemSoloed();
        for (int i = 0; i < (int) entry.stems.size() && i < stemTransports.size(); ++i)
        {
            auto& s = entry.stems[(size_t) i];
            bool effMute = s.mute || (anySolo && ! s.solo);
            stemTransports[i]->setMixState (s.gainDb, s.pan, effMute);

            if (s.groupIndex != stemGroupAssignment[(size_t) i])
            {
                auto* transportPtr = stemTransports[i];
                mixer.removeInputSource (transportPtr);
                for (auto* g : groupSources)
                    g->removeInput (transportPtr);

                if (s.groupIndex >= 0 && s.groupIndex < groupSources.size())
                    groupSources[s.groupIndex]->addInput (transportPtr);
                else
                    mixer.addInputSource (transportPtr, false);

                stemGroupAssignment[(size_t) i] = s.groupIndex;
            }
        }

        bool anyGroupSolo = entry.anyGroupSoloed();
        for (int i = 0; i < (int) entry.groups.size() && i < groupSources.size(); ++i)
        {
            auto& g = entry.groups[(size_t) i];
            groupSources[i]->setSettings (g.settings);
            groupSources[i]->setGainDb (g.gainDb);
            groupSources[i]->setMute (g.mute || (anyGroupSolo && ! g.solo));
        }
    }

    void setStemSettingsLive (int stemIndex, const MasteringSettings& s)
    {
        if (stemIndex >= 0 && stemIndex < stemTransports.size())
            stemTransports[stemIndex]->setSettings (s);
    }

    void setGroupSettingsLive (int groupIndex, const MasteringSettings& s)
    {
        if (groupIndex >= 0 && groupIndex < groupSources.size())
            groupSources[groupIndex]->setSettings (s);
    }

    // Drops every source (stems + groups) — used when the current song goes
    // away entirely (e.g. its last stem was removed) so nothing keeps playing.
    void clearAll() { clear(); }

    void start() { for (auto* t : stemTransports) t->start(); }
    void stop()  { for (auto* t : stemTransports) t->stop(); }
    bool isPlaying() const { return ! stemTransports.isEmpty() && stemTransports.getFirst()->isPlaying(); }
    void setPosition (double seconds) { for (auto* t : stemTransports) t->setPosition (seconds); }
    double getPosition() const { return stemTransports.isEmpty() ? 0.0 : stemTransports.getFirst()->getCurrentPosition(); }

    double getLength() const
    {
        double len = 0.0;
        for (auto* t : stemTransports)
            len = juce::jmax (len, t->getLengthInSeconds());
        return len;
    }

    bool hasAnySource() const { return ! stemTransports.isEmpty(); }

private:
    void addStemSource (const juce::File& file, MasteringSettings settings, float gainDb, float pan,
                        bool effMute, bool applyDsp, int groupIndex, juce::AudioFormatManager& fm,
                        juce::TimeSliceThread& readAhead)
    {
        auto* reader = fm.createReaderFor (file);
        if (reader == nullptr)
            return;

        auto readerSource = std::make_unique<juce::AudioFormatReaderSource> (reader, true);
        auto transport = std::make_unique<StemTransportSource>();
        transport->setSettings (settings);
        transport->setMixState (gainDb, pan, effMute);
        transport->setApplyDsp (applyDsp);

        if (prepared)
        {
            transport->prepareToPlay (blockSize, sampleRate);
            transport->prepareDsp (sampleRate);
        }

        transport->setSource (readerSource.get(), 32768, &readAhead, reader->sampleRate);

        readerSources.add (readerSource.release());
        auto* transportPtr = transport.release();
        stemTransports.add (transportPtr);
        stemGroupAssignment.push_back (groupIndex);

        if (groupIndex >= 0 && groupIndex < groupSources.size())
            groupSources[groupIndex]->addInput (transportPtr);
        else
            mixer.addInputSource (transportPtr, false);
    }

    void clear()
    {
        mixer.removeAllInputs();
        for (auto* b : groupSources)
            b->removeAllInputs();
        groupSources.clear();
        stemTransports.clear();
        readerSources.clear();
        stemGroupAssignment.clear();
    }

    juce::MixerAudioSource mixer;
    juce::OwnedArray<GroupAudioSource> groupSources;
    juce::OwnedArray<StemTransportSource> stemTransports;
    juce::OwnedArray<juce::AudioFormatReaderSource> readerSources;
    std::vector<int> stemGroupAssignment; // parallel to stemTransports; last bus index applied for each
    double sampleRate = 44100.0;
    int blockSize = 512;
    bool prepared = false;
};

//==============================================================================
class MasteringSuiteAudioProcessor : public juce::AudioProcessor
{
public:
    MasteringSuiteAudioProcessor();
    ~MasteringSuiteAudioProcessor() override;

    void prepareToPlay (double sampleRate, int samplesPerBlock) override;
    void releaseResources() override;

    bool isBusesLayoutSupported (const BusesLayout& layouts) const override;

    void processBlock (juce::AudioBuffer<float>&, juce::MidiBuffer&) override;

    juce::AudioProcessorEditor* createEditor() override;
    bool hasEditor() const override { return true; }

    const juce::String getName() const override { return JucePlugin_Name; }

    bool acceptsMidi() const override { return false; }
    bool producesMidi() const override { return false; }
    bool isMidiEffect() const override { return false; }
    double getTailLengthSeconds() const override { return 0.0; }

    int getNumPrograms() override { return 1; }
    int getCurrentProgram() override { return 0; }
    void setCurrentProgram (int) override {}
    const juce::String getProgramName (int) override { return {}; }
    void changeProgramName (int, const juce::String&) override {}

    void getStateInformation (juce::MemoryBlock& destData) override;
    void setStateInformation (const void* data, int sizeInBytes) override;

    static juce::AudioProcessorValueTreeState::ParameterLayout createParameterLayout();
    juce::AudioProcessorValueTreeState apvts;

    // ---- Queue of songs (drag-and-drop playlist) ----
    PlaylistManager& getPlaylist() { return playlist; }
    juce::AudioFormatManager& getFormatManager() { return formatManager; }
    // Editor-side UI refresh hook — fires whenever the playlist/stems change.
    void setOnPlaylistUiChanged (std::function<void()> cb) { onPlaylistUiChanged = std::move (cb); }

    // ---- Focus: which item (the main track, a stem, or a group of the
    // current song) the 3 knobs currently edit. Standalone-only in practice —
    // a VST3 host never has stems/groups, so focus always stays Main there. ----
    enum class FocusTarget { Main, Stem, Group };
    void setFocusedMain();
    void setFocusedStem (int stemIndex);
    void setFocusedGroup (int groupIndex);
    FocusTarget getFocusTarget() const { return focusTarget; }
    // Returns the stem index when a stem is focused, else -1 (kept for the
    // editor's existing call sites).
    int getFocusedStemIndex() const { return focusTarget == FocusTarget::Stem ? focusIndex : -1; }
    int getFocusedGroupIndex() const { return focusTarget == FocusTarget::Group ? focusIndex : -1; }

    // ---- Live preview playback (standalone drag-and-drop audition) ----
    void startPreviewPlayback();
    void stopPreviewPlayback();
    void togglePreviewPlayback();
    bool isPreviewPlaying() const;
    bool hasPreviewLoaded() const { return playbackEngine.hasAnySource(); }
    double getPreviewLengthSeconds() const;
    double getPreviewPositionSeconds() const;
    void setPreviewPositionSeconds (double seconds);

    // Call periodically (e.g. from the editor's UI timer) — handles looping,
    // auto-advance, or just stopping at the end of the current song.
    bool checkPlaylistAutoAdvance();

    bool isLoopEnabled() const { return loopEnabled; }
    void setLoopEnabled (bool b) { loopEnabled = b; }
    bool isAutoAdvanceEnabled() const { return autoAdvanceEnabled; }
    void setAutoAdvanceEnabled (bool b) { autoAdvanceEnabled = b; }

    // ---- Loudness targets (integrated LUFS, ITU-R BS.1770) ----
    // Export: what "Master File"/"Master All" normalises the final mix to.
    // Preview: gain-matches whatever's loaded to a consistent monitoring
    // level (applied to the stem mix before it reaches the mastering chain),
    // independent of the export target.
    double getExportTargetLufs() const { return exportTargetLufs; }
    void setExportTargetLufs (double lufs) { exportTargetLufs = lufs; }
    double getPreviewTargetLufs() const { return previewTargetLufs; }
    void setPreviewTargetLufs (double lufs) { previewTargetLufs = lufs; }

    // Fires once the current song's combined-stems mix has been analysed —
    // the editor uses this to show a real waveform for the mix (rather than a
    // blank view) and preview playback is gain-matched automatically.
    void setOnMixAnalysisReady (std::function<void (const juce::File&)> cb) { onMixAnalysisReady = std::move (cb); }

private:
    void updateFilters (double sampleRate);
    void loadCurrentSongIntoEngine (int entryIndex);
    void addLateStemToEngine (int stemIndex);
    void syncEngineToCurrentPreservingPlayback();
    void pushFocusedSettingsIntoApvts();
    void mirrorApvtsIntoFocusedSettings();
    void setApvtsParamRaw (const juce::String& paramId, float rawValue);
    void startMixAnalysis();

    class ParamMirrorListener : public juce::AudioProcessorValueTreeState::Listener
    {
    public:
        explicit ParamMirrorListener (MasteringSuiteAudioProcessor& p) : owner (p) {}
        void parameterChanged (const juce::String&, float) override { owner.mirrorApvtsIntoFocusedSettings(); }
    private:
        MasteringSuiteAudioProcessor& owner;
    };

    juce::AudioFormatManager formatManager;
    PlaylistManager playlist { formatManager };
    std::function<void()> onPlaylistUiChanged;

    SongPlaybackEngine playbackEngine;
    juce::TimeSliceThread readAheadThread { "MasteringPreviewReadAhead" };
    bool autoPlayOnLoad = false;
    bool loopEnabled = false;
    bool autoAdvanceEnabled = false;

    double exportTargetLufs = -6.0;
    double previewTargetLufs = -6.0;
    std::atomic<float> previewGainAtomic { 1.0f };
    std::unique_ptr<MixAnalysisJob> mixAnalysisJob;
    int mixPreviewFileCounter = 0;
    juce::File previousMixPreviewFile;
    std::function<void (const juce::File&)> onMixAnalysisReady;

    FocusTarget focusTarget = FocusTarget::Main;
    int focusIndex = -1; // stem or group index, depending on focusTarget
    ParamMirrorListener paramMirrorListener { *this };

    using FilterDuplicator = juce::dsp::ProcessorDuplicator<juce::dsp::IIR::Filter<float>,
                                                             juce::dsp::IIR::Coefficients<float>>;
    FilterDuplicator highPassFilter;
    FilterDuplicator highShelfFilter;
    juce::dsp::ProcessSpec spec;

    std::vector<PeakLimiter> limiters;

    std::atomic<float>* driveParam = nullptr;
    std::atomic<float>* airParam = nullptr;
    std::atomic<float>* ceilingParam = nullptr;

    // The main track's currently-active settings, kept in sync with apvts by
    // the mirror listener whenever focus == main (-1). The audio thread reads
    // only these, never the raw apvts atomics directly, so editing a stem's
    // knobs (which repoints apvts at the stem) never touches the main sound.
    std::atomic<float> mainDriveAtomic { 1.15f };
    std::atomic<float> mainAirAtomic { 1.8f };
    std::atomic<float> mainCeilingAtomic { -0.3f };

    double lastSampleRate = 44100.0;
    float lastAirValue = -1000.0f;

    JUCE_DECLARE_NON_COPYABLE_WITH_LEAK_DETECTOR (MasteringSuiteAudioProcessor)
};
