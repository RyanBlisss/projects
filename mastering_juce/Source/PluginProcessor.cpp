#include "PluginProcessor.h"
#include "PluginEditor.h"
#include "StandaloneShellEditor.h"

MasteringSuiteAudioProcessor::MasteringSuiteAudioProcessor()
    : AudioProcessor (BusesProperties()
                           .withInput ("Input", juce::AudioChannelSet::stereo(), true)
                           .withOutput ("Output", juce::AudioChannelSet::stereo(), true)),
      apvts (*this, nullptr, "PARAMETERS", createParameterLayout())
{
    formatManager.registerBasicFormats();
    readAheadThread.startThread (juce::Thread::Priority::normal);

    driveParam = apvts.getRawParameterValue (ParamIDs::drive);
    airParam = apvts.getRawParameterValue (ParamIDs::air);
    ceilingParam = apvts.getRawParameterValue (ParamIDs::peakCeiling);

    apvts.addParameterListener (ParamIDs::drive, &paramMirrorListener);
    apvts.addParameterListener (ParamIDs::air, &paramMirrorListener);
    apvts.addParameterListener (ParamIDs::peakCeiling, &paramMirrorListener);

    playlist.setOnCurrentReady ([this] (int entryIndex) { loadCurrentSongIntoEngine (entryIndex); });
    playlist.setOnCurrentStemReady ([this] (int stemIndex) { addLateStemToEngine (stemIndex); startMixAnalysis(); });
    playlist.setOnChanged ([this]
    {
        if (auto* e = playlist.getCurrentEntry())
            playbackEngine.refreshMixState (*e);
        else
        {
            // No current song at all (e.g. the last entry was just removed) —
            // make sure nothing keeps playing.
            playbackEngine.stop();
            playbackEngine.clearAll();
        }

        startMixAnalysis();

        if (onPlaylistUiChanged)
            onPlaylistUiChanged();
    });
    // A structural change to the current song (stem removed, group created or
    // removed) needs the engine rebuilt, not just its mixer state re-applied.
    playlist.setOnCurrentStructureChanged ([this]
    {
        syncEngineToCurrentPreservingPlayback();

        if (onPlaylistUiChanged)
            onPlaylistUiChanged();
    });
}

MasteringSuiteAudioProcessor::~MasteringSuiteAudioProcessor()
{
    apvts.removeParameterListener (ParamIDs::drive, &paramMirrorListener);
    apvts.removeParameterListener (ParamIDs::air, &paramMirrorListener);
    apvts.removeParameterListener (ParamIDs::peakCeiling, &paramMirrorListener);

    if (mixAnalysisJob != nullptr && mixAnalysisJob->isThreadRunning())
        mixAnalysisJob->stopThread (2000);

    readAheadThread.stopThread (2000);
}

juce::AudioProcessorValueTreeState::ParameterLayout MasteringSuiteAudioProcessor::createParameterLayout()
{
    std::vector<std::unique_ptr<juce::RangedAudioParameter>> params;

    params.push_back (std::make_unique<juce::AudioParameterFloat> (
        juce::ParameterID { ParamIDs::drive, 1 }, "Drive",
        juce::NormalisableRange<float> (1.0f, 3.0f, 0.001f), 1.15f));

    params.push_back (std::make_unique<juce::AudioParameterFloat> (
        juce::ParameterID { ParamIDs::air, 1 }, "Air",
        juce::NormalisableRange<float> (0.0f, 6.0f, 0.01f), 1.8f));

    params.push_back (std::make_unique<juce::AudioParameterFloat> (
        juce::ParameterID { ParamIDs::peakCeiling, 1 }, "Peak Ceiling",
        juce::NormalisableRange<float> (-6.0f, 0.0f, 0.01f), -0.3f));

    return { params.begin(), params.end() };
}

void MasteringSuiteAudioProcessor::prepareToPlay (double sampleRate, int samplesPerBlock)
{
    lastSampleRate = sampleRate;
    lastAirValue = -1000.0f;

    spec.sampleRate = sampleRate;
    spec.maximumBlockSize = (juce::uint32) samplesPerBlock;
    spec.numChannels = (juce::uint32) getTotalNumOutputChannels();

    highPassFilter.prepare (spec);
    highShelfFilter.prepare (spec);
    highPassFilter.reset();
    highShelfFilter.reset();

    *highPassFilter.state = *juce::dsp::IIR::Coefficients<float>::makeHighPass (sampleRate, 30.0f, 0.707f);

    limiters.assign ((size_t) spec.numChannels, PeakLimiter());
    for (auto& l : limiters)
        l.prepare (sampleRate);

    playbackEngine.prepareToPlay (samplesPerBlock, sampleRate);

    updateFilters (sampleRate);
}

void MasteringSuiteAudioProcessor::releaseResources()
{
    playbackEngine.releaseResources();
}

bool MasteringSuiteAudioProcessor::isBusesLayoutSupported (const BusesLayout& layouts) const
{
    if (layouts.getMainOutputChannelSet() != juce::AudioChannelSet::mono()
        && layouts.getMainOutputChannelSet() != juce::AudioChannelSet::stereo())
        return false;

    if (layouts.getMainOutputChannelSet() != layouts.getMainInputChannelSet())
        return false;

    return true;
}

void MasteringSuiteAudioProcessor::updateFilters (double sampleRate)
{
    float airDb = mainAirAtomic.load();

    if (std::abs (airDb - lastAirValue) > 0.001f)
    {
        *highShelfFilter.state = *juce::dsp::IIR::Coefficients<float>::makeHighShelf (
            sampleRate, 10000.0f, 0.707f, juce::Decibels::decibelsToGain (airDb));
        lastAirValue = airDb;
    }
}

void MasteringSuiteAudioProcessor::processBlock (juce::AudioBuffer<float>& buffer, juce::MidiBuffer&)
{
    juce::ScopedNoDenormals noDenormals;

    updateFilters (lastSampleRate);

    // In standalone mode, if a song is loaded and playing, replace the live
    // input with the summed stems/file so the user auditions the processed mix.
    bool isPreviewActive = playbackEngine.hasAnySource() && playbackEngine.isPlaying();

    if (isPreviewActive)
    {
        juce::AudioSourceChannelInfo info (&buffer, 0, buffer.getNumSamples());
        playbackEngine.getNextAudioBlock (info);
    }

    juce::dsp::AudioBlock<float> block (buffer);
    juce::dsp::ProcessContextReplacing<float> context (block);

    highPassFilter.process (context);
    highShelfFilter.process (context);

    float drive = mainDriveAtomic.load();
    float ceilingDb = mainCeilingAtomic.load();
    // Only meaningful during standalone preview — matches whatever the mix's
    // measured loudness needs to reach the preview LUFS target. Applied after
    // saturation (so it reflects what the chain actually produced) but before
    // the limiter (so it still can't push peaks past the ceiling).
    float previewGain = isPreviewActive ? previewGainAtomic.load() : 1.0f;

    auto numChannels = buffer.getNumChannels();
    auto numSamples = buffer.getNumSamples();

    for (int ch = 0; ch < numChannels; ++ch)
    {
        auto* data = buffer.getWritePointer (ch);
        auto& limiter = limiters[(size_t) juce::jlimit (0, (int) limiters.size() - 1, ch)];
        limiter.setCeilingDb (ceilingDb);

        for (int i = 0; i < numSamples; ++i)
        {
            float s = (float) saturate ((double) data[i], (double) drive);
            s *= previewGain;
            data[i] = limiter.processSample (s);
        }
    }
}

juce::AudioProcessorEditor* MasteringSuiteAudioProcessor::createEditor()
{
    // The 3-panel workstation shell (stems, queue, per-item settings) only
    // makes sense standalone — a VST3 host has no concept of "multiple files"
    // for one plugin instance, so it gets the plain single-file editor.
    if (wrapperType == juce::AudioProcessor::wrapperType_Standalone)
        return new StandaloneShellEditor (*this);

    return new MasteringSuiteAudioProcessorEditor (*this);
}

void MasteringSuiteAudioProcessor::getStateInformation (juce::MemoryBlock& destData)
{
    if (auto state = apvts.copyState(); true)
    {
        std::unique_ptr<juce::XmlElement> xml (state.createXml());
        copyXmlToBinary (*xml, destData);
    }
}

void MasteringSuiteAudioProcessor::setStateInformation (const void* data, int sizeInBytes)
{
    std::unique_ptr<juce::XmlElement> xml (getXmlFromBinary (data, sizeInBytes));
    if (xml != nullptr && xml->hasTagName (apvts.state.getType()))
        apvts.replaceState (juce::ValueTree::fromXml (*xml));
}

//==============================================================================
void MasteringSuiteAudioProcessor::loadCurrentSongIntoEngine (int entryIndex)
{
    auto* e = playlist.getEntry (entryIndex);
    if (e == nullptr)
        return;

    playbackEngine.loadSong (*e, formatManager, readAheadThread);

    focusTarget = FocusTarget::Main;
    focusIndex = -1;
    mainDriveAtomic.store (e->settings.drive);
    mainAirAtomic.store (e->settings.air);
    mainCeilingAtomic.store (e->settings.ceilingDb);
    pushFocusedSettingsIntoApvts();

    startMixAnalysis();

    if (autoPlayOnLoad)
    {
        autoPlayOnLoad = false;
        playbackEngine.start();
    }
}

// Rebuilds the engine for the current song after a structural change (stem
// removed, group added/removed) while keeping playback position and play/stop
// state — so deleting a stem mid-play doesn't jump the song back to the start.
void MasteringSuiteAudioProcessor::syncEngineToCurrentPreservingPlayback()
{
    bool wasPlaying = playbackEngine.isPlaying();
    double pos = playbackEngine.getPosition();

    auto* e = playlist.getCurrentEntry();
    if (e == nullptr)
    {
        playbackEngine.stop();
        playbackEngine.clearAll();
    }
    else
    {
        playbackEngine.loadSong (*e, formatManager, readAheadThread);

        if (playbackEngine.hasAnySource())
        {
            playbackEngine.setPosition (pos);
            if (wasPlaying)
                playbackEngine.start();
        }
    }

    // A focused stem/group may no longer exist after the change — fall back to
    // the main track so the knobs stay pointed at something valid.
    if (e == nullptr
        || (focusTarget == FocusTarget::Stem && focusIndex >= (int) e->stems.size())
        || (focusTarget == FocusTarget::Group && focusIndex >= (int) e->groups.size()))
    {
        focusTarget = FocusTarget::Main;
        focusIndex = -1;
        pushFocusedSettingsIntoApvts();
    }

    startMixAnalysis();
}

void MasteringSuiteAudioProcessor::startMixAnalysis()
{
    if (mixAnalysisJob != nullptr && mixAnalysisJob->isThreadRunning())
        return;

    auto specs = playlist.buildStemSpecs (playlist.getCurrentIndex());
    if (specs.empty())
    {
        previewGainAtomic.store (1.0f);
        if (onMixAnalysisReady)
            onMixAnalysisReady (juce::File());
        return;
    }

    auto groupSpecs = playlist.buildGroupSpecs (playlist.getCurrentIndex());

    // A cheap in-memory counter instead of getNonexistentSibling() — that
    // scans the temp directory on the message thread and gets slower as
    // leftover files pile up over a session. The previous file is deleted
    // once the new one has taken over below.
    auto tempFile = juce::File::getSpecialLocation (juce::File::tempDirectory)
                        .getChildFile ("MasteringPreviewMix_" + juce::String (++mixPreviewFileCounter))
                        .withFileExtension (".wav");

    MasteringSettings mainSettingsSnapshot;
    mainSettingsSnapshot.drive = mainDriveAtomic.load();
    mainSettingsSnapshot.air = mainAirAtomic.load();
    mainSettingsSnapshot.ceilingDb = mainCeilingAtomic.load();

    mixAnalysisJob = std::make_unique<MixAnalysisJob> (formatManager);
    mixAnalysisJob->start (specs, groupSpecs, tempFile, mainSettingsSnapshot,
        [this, tempFile] (bool success, juce::File file, double measuredLufs)
        {
            if (success)
            {
                float gainDb = (float) (previewTargetLufs - measuredLufs);
                previewGainAtomic.store (juce::Decibels::decibelsToGain (gainDb));
            }
            else
            {
                previewGainAtomic.store (1.0f);
            }

            if (onMixAnalysisReady)
                onMixAnalysisReady (success ? file : juce::File());

            // Only now delete the previous temp file — after the UI has
            // switched to the new one, so nothing still has it open.
            if (previousMixPreviewFile.existsAsFile() && previousMixPreviewFile != file)
                previousMixPreviewFile.deleteFile();
            previousMixPreviewFile = success ? file : juce::File();
        });
}

void MasteringSuiteAudioProcessor::addLateStemToEngine (int stemIndex)
{
    auto* e = playlist.getCurrentEntry();
    if (e == nullptr || stemIndex < 0 || stemIndex >= (int) e->stems.size())
        return;

    playbackEngine.addLateStem (e->stems[(size_t) stemIndex], formatManager, readAheadThread, e->anyStemSoloed());
}

void MasteringSuiteAudioProcessor::setApvtsParamRaw (const juce::String& paramId, float rawValue)
{
    if (auto* p = apvts.getParameter (paramId))
        p->setValueNotifyingHost (p->convertTo0to1 (rawValue));
}

void MasteringSuiteAudioProcessor::pushFocusedSettingsIntoApvts()
{
    MasteringSettings s;

    if (focusTarget == FocusTarget::Main)
    {
        s.drive = mainDriveAtomic.load();
        s.air = mainAirAtomic.load();
        s.ceilingDb = mainCeilingAtomic.load();
    }
    else if (auto* e = playlist.getCurrentEntry())
    {
        if (focusTarget == FocusTarget::Stem && focusIndex < (int) e->stems.size())
            s = e->stems[(size_t) focusIndex].settings;
        else if (focusTarget == FocusTarget::Group && focusIndex < (int) e->groups.size())
            s = e->groups[(size_t) focusIndex].settings;
    }

    setApvtsParamRaw (ParamIDs::drive, s.drive);
    setApvtsParamRaw (ParamIDs::air, s.air);
    setApvtsParamRaw (ParamIDs::peakCeiling, s.ceilingDb);
}

void MasteringSuiteAudioProcessor::mirrorApvtsIntoFocusedSettings()
{
    MasteringSettings s;
    s.drive = driveParam != nullptr ? driveParam->load() : 1.15f;
    s.air = airParam != nullptr ? airParam->load() : 1.8f;
    s.ceilingDb = ceilingParam != nullptr ? ceilingParam->load() : -1.0f;

    if (focusTarget == FocusTarget::Main)
    {
        mainDriveAtomic.store (s.drive);
        mainAirAtomic.store (s.air);
        mainCeilingAtomic.store (s.ceilingDb);

        if (auto* e = playlist.getEntry (playlist.getCurrentIndex()))
            e->settings = s;
    }
    else if (auto* e = playlist.getEntry (playlist.getCurrentIndex()))
    {
        if (focusTarget == FocusTarget::Stem && focusIndex < (int) e->stems.size())
        {
            e->stems[(size_t) focusIndex].settings = s;
            playbackEngine.setStemSettingsLive (focusIndex, s);
        }
        else if (focusTarget == FocusTarget::Group && focusIndex < (int) e->groups.size())
        {
            e->groups[(size_t) focusIndex].settings = s;
            playbackEngine.setGroupSettingsLive (focusIndex, s);
        }
    }
}

void MasteringSuiteAudioProcessor::setFocusedMain()
{
    focusTarget = FocusTarget::Main;
    focusIndex = -1;
    pushFocusedSettingsIntoApvts();
}

void MasteringSuiteAudioProcessor::setFocusedStem (int stemIndex)
{
    focusTarget = FocusTarget::Stem;
    focusIndex = stemIndex;
    pushFocusedSettingsIntoApvts();
}

void MasteringSuiteAudioProcessor::setFocusedGroup (int groupIndex)
{
    focusTarget = FocusTarget::Group;
    focusIndex = groupIndex;
    pushFocusedSettingsIntoApvts();
}

void MasteringSuiteAudioProcessor::startPreviewPlayback()
{
    if (playbackEngine.hasAnySource())
        playbackEngine.start();
}

void MasteringSuiteAudioProcessor::stopPreviewPlayback()
{
    playbackEngine.stop();
    playbackEngine.setPosition (0.0);
}

void MasteringSuiteAudioProcessor::togglePreviewPlayback()
{
    if (playbackEngine.isPlaying())
    {
        playbackEngine.stop();
        return;
    }

    // Starting from at-or-near the end (e.g. after it played through and
    // stopped, or the user scrubbed to the end) should restart from 0 rather
    // than trying to resume with nothing left to play.
    auto len = playbackEngine.getLength();
    auto pos = playbackEngine.getPosition();
    if (len > 0.0 && pos >= len - 0.05)
        playbackEngine.setPosition (0.0);

    startPreviewPlayback();
}

bool MasteringSuiteAudioProcessor::isPreviewPlaying() const
{
    return playbackEngine.isPlaying();
}

double MasteringSuiteAudioProcessor::getPreviewLengthSeconds() const
{
    return playbackEngine.getLength();
}

double MasteringSuiteAudioProcessor::getPreviewPositionSeconds() const
{
    return playbackEngine.getPosition();
}

void MasteringSuiteAudioProcessor::setPreviewPositionSeconds (double seconds)
{
    playbackEngine.setPosition (seconds);
}

bool MasteringSuiteAudioProcessor::checkPlaylistAutoAdvance()
{
    if (! playbackEngine.hasAnySource() || ! playbackEngine.isPlaying())
        return false;

    auto len = playbackEngine.getLength();
    auto pos = playbackEngine.getPosition();

    if (len > 0.0 && pos >= len - 0.05)
    {
        if (loopEnabled)
        {
            playbackEngine.setPosition (0.0);
            return true;
        }

        playbackEngine.stop();
        playbackEngine.setPosition (0.0);

        if (autoAdvanceEnabled)
        {
            autoPlayOnLoad = true;
            if (! playlist.selectNext())
                autoPlayOnLoad = false;
        }

        return true;
    }

    return false;
}

//==============================================================================
juce::AudioProcessor* JUCE_CALLTYPE createPluginFilter()
{
    return new MasteringSuiteAudioProcessor();
}
