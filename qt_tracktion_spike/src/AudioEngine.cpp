#include "AudioEngine.h"

#include <QFileInfo>
#include <QPair>
#include <QProcess>
#include <algorithm>
#include <limits>

namespace
{
    // Reused from the existing mastering project so the spike plays real audio.
    const char* kTestAudio = "/Users/tomastaraba/projekty/mastering_using_python/input.wav";

    te::AudioTrack* getOrInsertAudioTrackAt (te::Edit& edit, int index)
    {
        edit.ensureNumberOfAudioTracks (index + 1);
        return te::getAudioTracks (edit)[index];
    }

    // Shared by a movie clip's custom node AND a real clip's own state (e.g.
    // the demuxed audio clip linked to it) — same property name either way,
    // so propagateLinkedMove can look it up uniformly. Declared this early
    // because moveClip (just below) already needs to read it.
    const juce::Identifier kSpikeLinkId ("spikeLinkId");

    // Musical-region list: a child of the EDIT's own state (not a track's —
    // this is timeline-wide), holding zero or more SPIKEREGION children.
    // Declared up here because the constructor seeds this node (empty) on
    // every brand-new edit, the same reasoning that put kSpikeLinkId here.
    const juce::Identifier kSpikeMusicalRegions ("SPIKEMUSICALREGIONS");
    const juce::Identifier kSpikeRegion ("SPIKEREGION");
    const juce::Identifier kRegionStart ("start");
    const juce::Identifier kRegionEnd ("end");
    const juce::Identifier kSpikeFrameRate ("spikeFrameRate");
}

// A real, native OS window hosting a plugin's own editor Component (either an
// internal Tracktion device's editor, when it has one, or an ExternalPlugin's
// wrapped juce::AudioProcessorEditor). This runs entirely through JUCE's own
// windowing system — a completely separate native window from the Qt/QML one,
// not embedded inside it — driven by the same JUCE message-loop pump that
// already keeps the rest of this app's JUCE side alive under Qt's event loop.
// closeButtonPressed() routes back through the owning PluginWindowState
// (deferred via callAsync, since closeWindowExplicitly() deletes this very
// window and doing that synchronously from inside its own button callback is
// the kind of thing JUCE apps generally avoid) so Tracktion's own bookkeeping
// (isWindowShowing(), temporarily-hidden tracking, etc.) stays correct.
struct PluginHostWindow : public juce::DocumentWindow
{
    PluginHostWindow (te::PluginWindowState& stateToUse, const juce::String& title,
                      std::unique_ptr<te::Plugin::EditorComponent> editorToUse)
        : juce::DocumentWindow (title, juce::Colours::darkgrey, juce::DocumentWindow::closeButton, true),
          state (stateToUse)
    {
        setUsingNativeTitleBar (true);
        setResizable (editorToUse->allowWindowResizing(), false);
        if (auto* constrainer = editorToUse->getBoundsConstrainer())
            setConstrainer (constrainer);
        setContentOwned (editorToUse.release(), true);
        setTopLeftPosition (state.choosePositionForPluginWindow());
    }

    void closeButtonPressed() override
    {
        juce::MessageManager::callAsync ([&s = state] { s.closeWindowExplicitly(); });
    }

    te::PluginWindowState& state;
};

// The base UIBehaviour's createPluginWindow() defaults to a no-op stub
// (`{ return {}; }`) — same gotcha class as runTaskWithProgressBar in Phase 1
// (see the comment on the `engine` member in AudioEngine.h). Only this one
// method is overridden; everything else falls through to UIBehaviour's own
// (reasonable) defaults unchanged.
struct SpikeUIBehaviour : public te::UIBehaviour
{
    std::unique_ptr<juce::Component> createPluginWindow (te::PluginWindowState& state) override
    {
        auto* pluginState = dynamic_cast<te::Plugin::WindowState*> (&state);
        if (pluginState == nullptr)
            return {};

        auto editor = pluginState->plugin.createEditor();
        if (editor == nullptr)
            return {};

        return std::make_unique<PluginHostWindow> (
            state, juce::String (pluginState->plugin.getName().toStdString()), std::move (editor));
    }
};

// Counts raw device callbacks, to distinguish "CoreAudio stopped calling us"
// from "the device is fine but the playback graph stopped producing audio".
struct DeviceCallbackCounter : juce::AudioIODeviceCallback
{
    std::atomic<int> blocks { 0 };
    void audioDeviceIOCallbackWithContext (const float* const*, int,
                                           float* const* out, int numOut,
                                           int numSamples,
                                           const juce::AudioIODeviceCallbackContext&) override
    {
        ++blocks;

        // Clear what we were given. A callback that only counts still owns the
        // buffer while it holds it, and JUCE does not zero it for us — leaving
        // it alone emits whatever happened to be in that memory.
        for (int ch = 0; ch < numOut; ++ch)
            if (out[ch] != nullptr)
                juce::FloatVectorOperations::clear (out[ch], numSamples);
    }
    void audioDeviceAboutToStart (juce::AudioIODevice*) override { juce::Logger::writeToLog ("DEVICE: about to start"); }
    void audioDeviceStopped() override { juce::Logger::writeToLog ("DEVICE: STOPPED"); }
};

static DeviceCallbackCounter deviceCounter;

AudioEngine::AudioEngine (QObject* parent)
    : QObject (parent),
      engine ("QtTracktionSpike", std::make_unique<SpikeUIBehaviour>(), nullptr)
{
    // NOTE: do NOT call engine.getDeviceManager().initialise() here. The Engine
    // constructor already initialises the device manager; calling it a second
    // time re-opens the device underneath the running playback graph and makes
    // playback stutter badly (measured: ~0.2-0.3x real-time, transport
    // flickering between playing and stopped). Tracktion's own default init
    // opens inputs too, which is what a DAW wants for recording anyway.

    // Tracktion uses memory-mapped readers for WAV/AIFF, and reads through the
    // cache are clamped to the currently-mapped section. If that window stops
    // advancing, playback dies at its edge. Emptying this manager makes
    // getOrCreateCachedFile() return null for our file, so Tracktion falls back
    // to ordinary streaming readers. SPIKE_MMAP=1 keeps memory mapping on.
    if (qEnvironmentVariable ("SPIKE_MMAP", "0") == "0")
    {
        engine.getAudioFileFormatManager().memoryMappedFormatManager.clearFormats();
        qInfo ("spike: memory-mapped readers DISABLED (using streaming readers)");
    }
    else
    {
        qInfo ("spike: memory-mapped readers ENABLED (Tracktion default)");
    }

    // Force the AudioFileCache to (re)create its mapper/refresher threads.
    // setCacheSizeSamples() only starts those threads when the value actually
    // CHANGES; if the stored setting already equals the current value they are
    // never started, the memory-mapped read window never advances, and playback
    // dies exactly at the edge of the first mapped block. Setting a deliberately
    // different value guarantees they're running.
    {
        auto& cache = engine.getAudioFileManager().cache;
        cache.setCacheSizeSamples (48000 * 5);
        cache.setCacheSizeSamples (48000 * 10);
    }

    // Open with NO audio input by default.
    //
    // This is not about avoiding the mic permission prompt — it's that macOS
    // switches a Bluetooth device into HFP (headset) mode the moment any app
    // opens its microphone. Measured on a Px8: the device dropped to 16000 Hz,
    // 1 channel, and then failed to open at all (isOpen=0), so playback was
    // completely silent while the graph happily rendered audio.
    //
    // Recording still works — the user picks an input explicitly in settings
    // (built-in mic, interface, etc.), which is what a DAW should ask anyway.
    {
        auto& dm = engine.getDeviceManager().deviceManager;
        auto setup = dm.getAudioDeviceSetup();
        setup.inputDeviceName = {};
        setup.useDefaultInputChannels = false;
        setup.inputChannels.clear();
        dm.setAudioDeviceSetup (setup, true);
        engine.getDeviceManager().rescanWaveDeviceList();
    }

    ensureStereoOutput();

    edit = te::Edit::createSingleTrackEdit (engine);

    // SILENT BY CONSTRUCTION. The master comes up at -100 dB the instant the
    // Edit exists, before anything can play, and only the GUI path raises it.
    // The previous arrangement — audible by default, muted by whichever
    // diagnostic mode remembered to call setSilentForTesting() — put the mute
    // AFTER the device was already open, and a couple of back-to-back probe
    // runs went straight into someone's headphones at unity gain. A default
    // that depends on every future code path remembering something is not a
    // safety default.
    if (auto master = edit->getMasterVolumePlugin())
        master->setVolumeDb (-100.0f);

    // A brand-new project explicitly opts into "no musical regions yet" (the
    // whole timeline reads as visual/timecode until the user marks a section)
    // by creating this node up front, empty. A project saved before this
    // feature existed has no such node in its file at all when loaded —
    // that absence, not an empty list, is what isMusical() reads as "legacy,
    // treat everything as musical". See isMusical()'s own comment in the
    // header for the full reasoning.
    edit->state.getOrCreateChildWithName (kSpikeMusicalRegions, nullptr);

    // Register the real formats ONCE, here, so scanning and instantiation
    // always go through the exact same AudioPluginFormat instances. Doing
    // this only inside scanForPlugins() (an earlier version of this code)
    // was a real bug: PluginManager::createPluginInstance() looks up a
    // format by name in ITS OWN pluginFormatManager, which never had VST3/AU
    // registered — every scanned plugin failed to instantiate with "No
    // compatible plug-in format exists for this plug-in", even though
    // scanning itself (which used its own, separate, throwaway format
    // instances) had already found and described it correctly.
    engine.getPluginManager().pluginFormatManager.addFormat (new juce::VST3PluginFormat());
   #if JUCE_MAC
    engine.getPluginManager().pluginFormatManager.addFormat (new juce::AudioUnitPluginFormat());
   #endif

    // Reload whatever scanForPlugins() found and cached on a previous launch,
    // so a normal launch never re-scans — only an explicit call does.
    loadPluginCache();

    // Start with NO tracks so the app can show a real "start a project" screen.
    // createSingleTrackEdit gives us one by default; tracks are now added
    // explicitly, either from the start screen or the + button.
    for (auto* t : te::getAudioTracks (*edit))
        edit->deleteTrack (t);

    // The liveness probe: a plain juce::Timer. It can only fire if JUCE's
    // MessageManager is actually being serviced inside Qt's event loop.
    startTimerHz (10);

    // Qt-side polling drives the playhead; reading the transport is cheap and
    // this keeps UI updates on Qt's thread where QML expects them.
    connect (&uiPoll, &QTimer::timeout, this, [this]
    {
        // Attach to Tracktion's master level measurer once the playback context
        // exists (it's created on demand), then read the real output level.
        if (auto* ctx = edit != nullptr ? edit->getCurrentPlaybackContext() : nullptr)
        {
            // Re-attach whenever the CONTEXT ITSELF changes, not just once.
            // Tracktion destroys and rebuilds the playback context every time the
            // graph changes (adding a track, dropping a clip). Attaching once left
            // the client bound to a dead measurer, so the meter read silence
            // forever even while audio was playing.
            if (attachedContext != ctx)
            {
                ctx->masterLevels.addClient (levelClient);
                attachedContext = ctx;
                levelClientAttached = true;
            }

            const auto l = levelClient.getAndClearAudioLevel (0);
            const auto r = levelClient.getAndClearAudioLevel (1);
            lastLevelDb = juce::jmax ((double) l.dB, (double) r.dB);
        }
        else
        {
            attachedContext = nullptr;
            levelClientAttached = false;
            lastLevelDb = -100.0;
        }

        // Readiness is read from the device itself rather than by counting
        // callbacks, so nothing has to be inserted into the audio chain to
        // answer the question.
        {
            auto* dev = engine.getDeviceManager().deviceManager.getCurrentAudioDevice();
            const bool open = dev != nullptr && dev->isOpen() && dev->isPlaying();

            if (open != deviceStreaming)
            {
                deviceStreaming = open;
                emit engineReadyChanged();
            }
        }

        emit transportChanged();
    });
    uiPoll.start (33);

    // A handful of signals only fire on an actual edit, not per-frame (unlike
    // transportChanged), so they're a clean signal for "needs saving" without
    // touching every mutating call site individually.
    connect (this, &AudioEngine::tracksChanged,      this, &AudioEngine::markDirty);
    connect (this, &AudioEngine::devicesChanged,     this, &AudioEngine::markDirty);
    connect (this, &AudioEngine::tempoChanged,       this, &AudioEngine::markDirty);
    connect (this, &AudioEngine::clickChanged,       this, &AudioEngine::markDirty);
    connect (this, &AudioEngine::overlapPolicyChanged, this, &AudioEngine::markDirty);

    rebuildTrackNames();
}

AudioEngine::~AudioEngine()
{
    stopTimer();
    uiPoll.stop();

    if (edit != nullptr)
    {
        edit->getTransport().stop (false, false);

        // Detach from the master level measurer while its owner still exists.
        if (levelClientAttached)
            if (auto* ctx = edit->getCurrentPlaybackContext())
                ctx->masterLevels.removeClient (levelClient);
        levelClientAttached = false;
    }

    // CRITICAL ordering: release our reference to the clip BEFORE destroying the
    // Edit. lastClip is a ref-counted pointer to a Clip owned by the Edit, so if
    // the Edit is destroyed first the Clip outlives its parent, and ~Clip() then
    // dereferences a dead Edit — a use-after-free that crashed on every quit.
    lastClip = nullptr;

    edit.reset();
}

void AudioEngine::timerCallback()
{
    ++ticks;
    emit juceTicksChanged();
}

bool AudioEngine::playing() const
{
    return edit != nullptr && edit->getTransport().isPlaying();
}

double AudioEngine::positionFraction() const
{
    if (edit == nullptr)
        return 0.0;

    const auto len = edit->getLength().inSeconds();
    if (len <= 0.0)
        return 0.0;

    return edit->getTransport().getPosition().inSeconds() / len;
}

void AudioEngine::loadTestAudio()
{
    const juce::File file { kTestAudio };

    if (! file.existsAsFile())
    {
        setStatus (QString ("Test file not found: %1").arg (kTestAudio));
        return;
    }

    auto* track = getOrInsertAudioTrackAt (*edit, 0);
    if (track == nullptr)
    {
        setStatus ("Could not create an audio track.");
        return;
    }

    // Clear anything already on the track, then insert the file as a clip.
    for (auto* clip : track->getClips())
        clip->removeFromParent();

    te::AudioFile audioFile (edit->engine, file);
    if (! audioFile.isValid())
    {
        setStatus ("Could not decode the test file.");
        return;
    }

    auto clip = track->insertWaveClip (file.getFileNameWithoutExtension(), file,
                                       { { {}, tracktion::TimeDuration::fromSeconds (audioFile.getLength()) }, {} },
                                       false);

    if (clip == nullptr)
    {
        setStatus ("Could not insert the clip.");
        return;
    }

    lastClip = clip;

    // Mirror Tracktion's own PlaybackDemo (EngineHelpers::loopAroundClip):
    // set an explicit loop range around the clip. SPIKE_NOLOOP disables it so
    // the two paths can be compared.
    auto& tr = edit->getTransport();
    if (qEnvironmentVariable ("SPIKE_NOLOOP", "0") == "0")
    {
        tr.setLoopRange (clip->getEditTimeRange());
        tr.looping = true;
    }
    tr.setPosition (tracktion::TimePosition());
    rebuildTrackNames();
    setStatus (QString ("Loaded %1 (%2s) via Tracktion Engine")
                   .arg (file.getFileName().toRawUTF8())
                   .arg (audioFile.getLength(), 0, 'f', 1));
    emit transportChanged();
}

void AudioEngine::importFile (const QUrl& url)
{
    importFileAt (url, -1, 0.0);
}

void AudioEngine::moveClip (int fromTrack, int clipIndex, int toTrack, double newStartSeconds)
{
    if (edit == nullptr)
        return;

    auto audioTracks = te::getAudioTracks (*edit);
    if (fromTrack < 0 || fromTrack >= audioTracks.size())
        return;

    auto* src = audioTracks[fromTrack];
    if (src == nullptr || clipIndex < 0 || clipIndex >= src->getClips().size())
        return;

    auto* clip = src->getClips()[clipIndex];
    if (clip == nullptr)
        return;

    // Read before anything moves: a linked partner tracks TIME only, not
    // which track the dragged clip ends up on, so what matters is how far
    // this clip's start actually shifts.
    const double originalStart = clip->getPosition().getStart().inSeconds();
    const auto linkId = QString::fromStdString (clip->state.getProperty (kSpikeLinkId).toString().toStdString());

    edit->getUndoManager().beginNewTransaction ("Move clip");

    // Clips can't start before zero.
    newStartSeconds = juce::jmax (0.0, newStartSeconds);

    if (toTrack < 0)
    {
        // Dropped past the last track: make a new one and move the clip there,
        // the same way dropping a file on empty space creates a track.
        const int n = audioTracks.size();
        edit->ensureNumberOfAudioTracks (n + 1);

        if (auto* dst = te::getAudioTracks (*edit)[n])
        {
            dst->setName (clip->getName());
            clip->moveTo (*dst);
        }
    }
    else if (toTrack < audioTracks.size() && toTrack != fromTrack)
    {
        if (auto* dst = audioTracks[toTrack])
            clip->moveTo (*dst);
    }

    // keepLength = true: dragging a clip moves it, it doesn't stretch it.
    clip->setStart (tracktion::TimePosition::fromSeconds (newStartSeconds), false, true);

    trimClipsUnder (*clip);

    if (! linkId.isEmpty())
        propagateLinkedMove (linkId, clip->getPosition().getStart().inSeconds() - originalStart,
                             clip, nullptr);

    rebuildTrackNames();
    emit tracksChanged();
}

void AudioEngine::duplicateClip (int fromTrack, int clipIndex, int toTrack, double newStartSeconds)
{
    if (edit == nullptr)
        return;

    auto audioTracks = te::getAudioTracks (*edit);
    if (fromTrack < 0 || fromTrack >= audioTracks.size())
        return;

    auto* src = audioTracks[fromTrack];
    if (src == nullptr || clipIndex < 0 || clipIndex >= src->getClips().size())
        return;

    auto* wave = dynamic_cast<te::WaveAudioClip*> (src->getClips()[clipIndex]);
    if (wave == nullptr)
        return;   // only wave clips for now

    const auto file = wave->getOriginalFile();
    const auto len  = wave->getPosition().getLength();

    edit->getUndoManager().beginNewTransaction ("Duplicate clip");

    // Resolve the destination, creating a track if the copy was dropped past
    // the last one.
    te::AudioTrack* dst = nullptr;
    if (toTrack >= 0 && toTrack < audioTracks.size())
    {
        dst = audioTracks[toTrack];
    }
    else
    {
        const int n = audioTracks.size();
        edit->ensureNumberOfAudioTracks (n + 1);
        dst = te::getAudioTracks (*edit)[n];
        if (dst != nullptr)
            dst->setName (wave->getName());
    }

    if (dst == nullptr)
        return;

    newStartSeconds = juce::jmax (0.0, newStartSeconds);
    const auto start = tracktion::TimePosition::fromSeconds (newStartSeconds);

    if (auto copy = dst->insertWaveClip (wave->getName(), file, { { start, start + len }, {} }, false))
    {
        trimClipsUnder (*copy);
        setStatus ("Duplicated clip");
    }

    rebuildTrackNames();
    emit tracksChanged();
}

void AudioEngine::deleteClips (const QVariantList& trackClipPairs)
{
    if (edit == nullptr || trackClipPairs.isEmpty())
        return;

    edit->getUndoManager().beginNewTransaction ("Delete clips");

    // Collect first, then delete in descending clip order per track: removing a
    // clip shifts the indices of everything after it.
    QList<QPair<int,int>> pairs;
    for (int i = 0; i + 1 < trackClipPairs.size(); i += 2)
        pairs.append ({ trackClipPairs[i].toInt(), trackClipPairs[i + 1].toInt() });

    std::sort (pairs.begin(), pairs.end(), [] (auto a, auto b)
    {
        return a.first != b.first ? a.first > b.first : a.second > b.second;
    });

    auto audioTracks = te::getAudioTracks (*edit);
    int removed = 0;

    for (auto& pr : pairs)
    {
        if (pr.first < 0 || pr.first >= audioTracks.size())
            continue;

        auto* t = audioTracks[pr.first];
        if (t == nullptr || pr.second < 0 || pr.second >= t->getClips().size())
            continue;

        if (auto* c = t->getClips()[pr.second])
        {
            c->removeFromParent();
            ++removed;
        }
    }

    // A deleted clip may be the one we're holding a reference to.
    lastClip = nullptr;

    rebuildTrackNames();
    emit tracksChanged();
    setStatus (QString ("Deleted %1 clip%2").arg (removed).arg (removed == 1 ? "" : "s"));
}

void AudioEngine::moveTrack (int fromIndex, int toIndex)
{
    if (edit == nullptr || fromIndex == toIndex)
        return;

    auto audioTracks = te::getAudioTracks (*edit);
    if (fromIndex < 0 || fromIndex >= audioTracks.size())
        return;

    toIndex = juce::jlimit (0, audioTracks.size() - 1, toIndex);

    auto* moving = audioTracks[fromIndex];
    if (moving == nullptr)
        return;

    edit->getUndoManager().beginNewTransaction ("Reorder tracks");

    // Insert relative to whichever track currently sits at the destination.
    // Dragging downwards means landing AFTER that track, upwards means before.
    if (auto* anchor = audioTracks[toIndex])
        edit->moveTrack (moving, te::TrackInsertPoint (*anchor, toIndex < fromIndex));

    rebuildTrackNames();
    emit tracksChanged();
    setStatus (QString ("Moved track %1 → %2").arg (fromIndex + 1).arg (toIndex + 1));
}

// ============================================================================
// Overlap policy
// ============================================================================

void AudioEngine::trimClipsUnder (te::Clip& winner)
{
    if (allowOverlaps)
        return;

    auto* track = winner.getClipTrack();
    if (track == nullptr)
        return;

    const auto range = winner.getPosition().time;

    // Snapshot into a ref-counted array first: deleteRegion mutates the track's
    // clip list (it can remove a clip outright, or split one into two).
    te::Clip::Array others;
    for (auto* c : track->getClips())
        if (c != nullptr && c != &winner)
            others.add (c);

    for (auto& c : others)
        if (c->getPosition().time.intersects (range))
            te::deleteRegion (*c, range);   // trims, splits, or removes
}

void AudioEngine::flattenExistingOverlaps()
{
    if (edit == nullptr || allowOverlaps)
        return;

    for (auto* track : te::getAudioTracks (*edit))
    {
        if (track == nullptr)
            continue;

        te::Clip::Array clips;
        for (auto* c : track->getClips())
            if (c != nullptr)
                clips.add (c);

        std::sort (clips.begin(), clips.end(), [] (auto& a, auto& b)
        {
            return a->getPosition().getStart() < b->getPosition().getStart();
        });

        // Later start wins. Walking backwards means a clip is only ever trimmed
        // by clips that have already been settled, so one pass is enough.
        for (int i = clips.size(); --i > 0;)
            if (auto winner = clips[i])
                for (int j = i; --j >= 0;)
                    if (auto loser = clips[j])
                        if (loser->getPosition().time.intersects (winner->getPosition().time))
                            te::deleteRegion (*loser, winner->getPosition().time);
    }
}

void AudioEngine::setProjectName (const QString& name)
{
    const auto trimmed = name.trimmed();
    if (trimmed.isEmpty() || trimmed == projName)
        return;

    projName = trimmed;
    emit projectNameChanged();
}

void AudioEngine::setAllowOverlappingClips (bool on)
{
    if (allowOverlaps == on)
        return;

    allowOverlaps = on;
    emit overlapPolicyChanged();

    if (! on && edit != nullptr)
    {
        // Turning it off applies to what's already there, not just to the next
        // thing dropped — otherwise the setting and the timeline disagree.
        edit->getUndoManager().beginNewTransaction ("Remove clip overlaps");
        flattenExistingOverlaps();
        lastClip = nullptr;
        rebuildTrackNames();
        emit tracksChanged();
    }

    setStatus (on ? "Overlapping clips: on"
                  : "Overlapping clips: off — new clips cut what they land on");
}

// ============================================================================
// Export / bounce
// ============================================================================

void AudioEngine::setExportBitDepth (int bits)
{
    // Only sane PCM depths for a WAV export — anything else is silently
    // rejected rather than clamped, so a typo in a future UI binding doesn't
    // quietly produce a nonstandard file.
    if (bits != 16 && bits != 24 && bits != 32)
        return;

    if (exportBitDepthValue == bits)
        return;

    exportBitDepthValue = bits;
    emit exportSettingsChanged();
}

void AudioEngine::setExportNormalizeToCeiling (bool on)
{
    if (exportNormalizeToCeilingValue == on)
        return;

    exportNormalizeToCeilingValue = on;
    emit exportSettingsChanged();
}

void AudioEngine::setExportCeilingDb (double db)
{
    // Above 0dB just invites clipping; there's no reason to go far below a
    // typical delivery ceiling either.
    db = juce::jlimit (-24.0, 0.0, db);

    if (exportCeilingDbValue == db)
        return;

    exportCeilingDbValue = db;
    emit exportSettingsChanged();
}

bool AudioEngine::renderToFile (const QString& path, double startSeconds, double endSeconds)
{
    if (edit == nullptr || path.trimmed().isEmpty())
        return false;

    const juce::File outFile (path.toStdString());
    outFile.getParentDirectory().createDirectory();

    te::Renderer::Parameters params (*edit);
    params.destFile = outFile;
    // Renderer::renderToFile bails out silently (returns an empty/invalid File,
    // no log line) if tracksToDo has zero bits set — an empty bitset means
    // "nothing selected", NOT "all tracks", despite the field's own doc
    // comment suggesting otherwise. toBitSet(getAllTracks(edit)) is the exact
    // pattern Tracktion's own whole-edit convenience overload uses internally.
    params.tracksToDo = te::toBitSet (te::getAllTracks (*edit));

    // A local is fine here: renderToFile (the non-`EditRenderer` overload) is
    // synchronous, so nothing outlives this call needing the format alive.
    juce::WavAudioFormat wavFormat;
    params.audioFormat = &wavFormat;
    params.bitDepth = exportBitDepthValue;
    params.sampleRateForAudio = 44100.0;
    params.usePlugins = true;
    params.useMasterPlugins = true;

    if (exportNormalizeToCeilingValue)
    {
        params.shouldNormalise = true;
        params.normaliseToLevelDb = (float) exportCeilingDbValue;
    }

    const double editLen = editLengthSeconds();
    double s, e;

    if (startSeconds < 0.0 || endSeconds < 0.0)
    {
        s = 0.0;
        e = editLen;
    }
    else
    {
        s = juce::jlimit (0.0, editLen, startSeconds);
        e = juce::jlimit (s, editLen, endSeconds);
    }

    params.time = { tracktion::TimePosition::fromSeconds (s), tracktion::TimePosition::fromSeconds (e) };

    setStatus (QString ("Rendering %1s to %2…")
                   .arg (e - s, 0, 'f', 1)
                   .arg (outFile.getFileName().toRawUTF8()));

    // NOT using te::Renderer::renderToFile(taskDescription, Parameters) here:
    // it unconditionally drives the render through
    // Engine::getUIBehaviour().runTaskWithProgressBar(), and the base
    // UIBehaviour's default implementation of that is a bare `{ jassertfalse; }`
    // — a stub that never calls task->runJob() at all. This app has never
    // installed a custom UIBehaviour (no progress-dialog UI exists), so that
    // path silently creates a render task and then never runs it: fast,
    // "successful"-looking return, empty output file, no error, no assert
    // visible outside a debug build. Confirmed by direct instrumentation
    // before finding this — every precondition (tracksToDo, write access,
    // file path) was fine.
    //
    // render_utils::createRenderTask + a manual runJob() loop is exactly what
    // Tracktion's OWN `useThread=false` code path does internally (see
    // Renderer::renderToFile(taskDescription, outputFile, edit, range,
    // tracksToDo, ..., useThread) in tracktion_Renderer.cpp) — replicated here
    // directly so bitDepth/normalize/time-range stay under this function's
    // control rather than switching to that other overload's narrower args.
    bool ok = false;

    if (auto task = te::render_utils::createRenderTask (params, "Spike Export", nullptr, nullptr))
    {
        while (task->runJob() == juce::ThreadPoolJob::jobNeedsRunningAgain)
        {}

        ok = params.destFile.existsAsFile() && params.destFile.getSize() > 0
             && task->errorMessage.isEmpty();

        if (! ok && task->errorMessage.isNotEmpty())
            setStatus (QString ("Export failed: %1")
                           .arg (QString::fromStdString (task->errorMessage.toStdString())));
    }

    setStatus (ok ? QString ("Exported to %1").arg (outFile.getFileName().toRawUTF8())
                  : QString ("Export failed: %1").arg (outFile.getFileName().toRawUTF8()));
    return ok;
}

void AudioEngine::deleteTracks (const QVariantList& trackIndices)
{
    if (edit == nullptr || trackIndices.isEmpty())
        return;

    QList<int> idx;
    for (const auto& v : trackIndices)
        idx.append (v.toInt());

    // Back-to-front: deleting a track shifts everything below it up.
    std::sort (idx.begin(), idx.end(), std::greater<int>());

    edit->getUndoManager().beginNewTransaction ("Delete tracks");

    int removed = 0;
    for (int i : idx)
    {
        auto audioTracks = te::getAudioTracks (*edit);   // re-fetch: list shrinks
        if (i < 0 || i >= audioTracks.size())
            continue;

        if (auto* t = audioTracks[i])
        {
            edit->deleteTrack (t);
            ++removed;
        }
    }

    // The clip we hold a reference to may have lived on a deleted track.
    lastClip = nullptr;

    rebuildTrackNames();
    emit tracksChanged();
    emit transportChanged();
    setStatus (QString ("Deleted %1 track%2").arg (removed).arg (removed == 1 ? "" : "s"));
}

// ============================================================================
// Trimming
// ============================================================================

namespace
{
    // How far a clip's edges can travel before running past the ends of the
    // file it's playing. Offset is how far into the source the clip currently
    // starts, so that's exactly how far left the start can go.
    struct TrimLimits { double minStart; double maxEnd; };

    TrimLimits getTrimLimits (te::Clip& clip)
    {
        const auto pos = clip.getPosition();
        const double start  = pos.getStart().inSeconds();
        const double offset = pos.getOffset().inSeconds();

        TrimLimits l { juce::jmax (0.0, start - offset), -1.0 };

        if (auto* acb = dynamic_cast<te::AudioClipBase*> (&clip))
        {
            const double maxLen = acb->getMaximumLength().inSeconds();
            if (maxLen > 0.0 && maxLen < te::Edit::getMaximumLength().inSeconds())
                l.maxEnd = l.minStart + maxLen;
        }

        return l;
    }
}

QVariantMap AudioEngine::clipTrimLimits (int trackIndex, int clipIndex) const
{
    QVariantMap out;
    out["minStart"] = 0.0;
    out["maxEnd"]   = -1.0;

    if (edit == nullptr)
        return out;

    auto audioTracks = te::getAudioTracks (*edit);
    if (trackIndex < 0 || trackIndex >= audioTracks.size())
        return out;

    auto* t = audioTracks[trackIndex];
    if (t == nullptr || clipIndex < 0 || clipIndex >= t->getClips().size())
        return out;

    if (auto* c = t->getClips()[clipIndex])
    {
        const auto l = getTrimLimits (*c);
        out["minStart"] = l.minStart;
        out["maxEnd"]   = l.maxEnd;
    }

    return out;
}

QVariantMap AudioEngine::clipSetTrimLimits (const QVariantList& trackClipPairs) const
{
    // Deltas, not absolute positions: both edges of every clip in the set move
    // by the same amount, so the binding limit is whichever member runs out
    // first.
    QVariantMap out;
    double minStartDelta = -1e9, maxStartDelta = 1e9;
    double minEndDelta   = -1e9, maxEndDelta   = 1e9;

    const double kMinLength = 0.02;

    if (edit != nullptr)
    {
        auto audioTracks = te::getAudioTracks (*edit);

        for (int i = 0; i + 1 < trackClipPairs.size(); i += 2)
        {
            const int ti = trackClipPairs[i].toInt();
            const int ci = trackClipPairs[i + 1].toInt();

            if (ti < 0 || ti >= audioTracks.size())
                continue;

            auto* t = audioTracks[ti];
            if (t == nullptr || ci < 0 || ci >= t->getClips().size())
                continue;

            auto* c = t->getClips()[ci];
            if (c == nullptr)
                continue;

            const auto pos = c->getPosition();
            const double start = pos.getStart().inSeconds();
            const double end   = pos.getEnd().inSeconds();
            const double len   = end - start;
            const auto lim     = getTrimLimits (*c);

            // Start edge: back to where the source begins, forward until the
            // clip would vanish.
            minStartDelta = juce::jmax (minStartDelta, lim.minStart - start);
            maxStartDelta = juce::jmin (maxStartDelta, len - kMinLength);

            // End edge: forward to the end of the source (if bounded), back
            // until the clip would vanish.
            minEndDelta = juce::jmax (minEndDelta, -(len - kMinLength));
            if (lim.maxEnd > 0.0)
                maxEndDelta = juce::jmin (maxEndDelta, lim.maxEnd - end);
        }
    }

    out["minStartDelta"] = minStartDelta;
    out["maxStartDelta"] = maxStartDelta;
    out["minEndDelta"]   = minEndDelta;
    out["maxEndDelta"]   = maxEndDelta;
    return out;
}

void AudioEngine::resizeClipsBy (const QVariantList& trackClipPairs,
                                 double startDelta, double endDelta)
{
    if (edit == nullptr || trackClipPairs.isEmpty())
        return;

    if (startDelta == 0.0 && endDelta == 0.0)
        return;

    // Clamp against the whole set before touching anything, so a member that
    // can't take the full trim holds everyone back instead of being silently
    // clamped on its own and breaking the set's alignment.
    const auto limits = clipSetTrimLimits (trackClipPairs);
    startDelta = juce::jlimit (limits["minStartDelta"].toDouble(),
                               limits["maxStartDelta"].toDouble(), startDelta);
    endDelta   = juce::jlimit (limits["minEndDelta"].toDouble(),
                               limits["maxEndDelta"].toDouble(), endDelta);

    if (startDelta == 0.0 && endDelta == 0.0)
        return;

    auto audioTracks = te::getAudioTracks (*edit);

    // Snapshot: trimming can split or remove the clips underneath, which shifts
    // the indices of everything still to come.
    struct Job { te::Clip::Ptr clip; double start, end; };
    QList<Job> jobs;

    for (int i = 0; i + 1 < trackClipPairs.size(); i += 2)
    {
        const int ti = trackClipPairs[i].toInt();
        const int ci = trackClipPairs[i + 1].toInt();

        if (ti < 0 || ti >= audioTracks.size())
            continue;

        auto* t = audioTracks[ti];
        if (t == nullptr || ci < 0 || ci >= t->getClips().size())
            continue;

        if (auto* c = t->getClips()[ci])
        {
            const auto pos = c->getPosition();
            jobs.append ({ c, pos.getStart().inSeconds(), pos.getEnd().inSeconds() });
        }
    }

    if (jobs.isEmpty())
        return;

    edit->getUndoManager().beginNewTransaction ("Trim clips");

    for (auto& j : jobs)
    {
        // preserveSync on both edges: trimming reveals or hides material, it
        // never slides the audio along the timeline.
        j.clip->setStart (tracktion::TimePosition::fromSeconds (j.start + startDelta), true, false);
        j.clip->setEnd   (tracktion::TimePosition::fromSeconds (j.end + endDelta), true);
    }

    for (auto& j : jobs)
        trimClipsUnder (*j.clip);

    rebuildTrackNames();
    emit tracksChanged();
    emit transportChanged();
    setStatus (QString ("Trimmed %1 clip%2").arg (jobs.size()).arg (jobs.size() == 1 ? "" : "s"));
}

void AudioEngine::resizeClip (int trackIndex, int clipIndex,
                              double newStartSeconds, double newEndSeconds)
{
    if (edit == nullptr)
        return;

    auto audioTracks = te::getAudioTracks (*edit);
    if (trackIndex < 0 || trackIndex >= audioTracks.size())
        return;

    auto* t = audioTracks[trackIndex];
    if (t == nullptr || clipIndex < 0 || clipIndex >= t->getClips().size())
        return;

    auto* clip = t->getClips()[clipIndex];
    if (clip == nullptr)
        return;

    const auto limits = getTrimLimits (*clip);
    newStartSeconds = juce::jmax (limits.minStart, newStartSeconds);
    if (limits.maxEnd > 0.0)
        newEndSeconds = juce::jmin (limits.maxEnd, newEndSeconds);

    // A clip with no length isn't a clip. 10ms is short enough to be a
    // deliberate slice and long enough to still be grabbable.
    if (newEndSeconds - newStartSeconds < 0.01)
        return;

    edit->getUndoManager().beginNewTransaction ("Trim clip");

    // preserveSync = true on both edges: the audio stays anchored to the
    // timeline, so trimming reveals or hides material rather than sliding it.
    clip->setStart (tracktion::TimePosition::fromSeconds (newStartSeconds), true, false);
    clip->setEnd   (tracktion::TimePosition::fromSeconds (newEndSeconds), true);

    trimClipsUnder (*clip);

    rebuildTrackNames();
    emit tracksChanged();
    emit transportChanged();
}

// ============================================================================
// Clipboard
// ============================================================================

void AudioEngine::copyClips (const QVariantList& trackClipPairs)
{
    if (edit == nullptr || trackClipPairs.isEmpty())
        return;

    auto audioTracks = te::getAudioTracks (*edit);

    // Two passes: find the top-left corner of the selection first, so every
    // item can be stored relative to it.
    int minTrack = std::numeric_limits<int>::max();
    double minStart = std::numeric_limits<double>::max();
    double maxEnd = 0.0;

    struct Raw { int track; te::Clip* clip; };
    QList<Raw> raws;

    for (int i = 0; i + 1 < trackClipPairs.size(); i += 2)
    {
        const int ti = trackClipPairs[i].toInt();
        const int ci = trackClipPairs[i + 1].toInt();

        if (ti < 0 || ti >= audioTracks.size())
            continue;

        auto* t = audioTracks[ti];
        if (t == nullptr || ci < 0 || ci >= t->getClips().size())
            continue;

        if (auto* c = t->getClips()[ci])
        {
            raws.append ({ ti, c });
            minTrack = juce::jmin (minTrack, ti);
            minStart = juce::jmin (minStart, c->getPosition().getStart().inSeconds());
            maxEnd   = juce::jmax (maxEnd,   c->getPosition().getEnd().inSeconds());
        }
    }

    if (raws.isEmpty())
        return;

    clipboard.clear();

    for (const auto& r : raws)
    {
        auto* wave = dynamic_cast<te::WaveAudioClip*> (r.clip);
        if (wave == nullptr)
            continue;   // only wave clips for now

        const auto pos = wave->getPosition();
        clipboard.append ({ wave->getOriginalFile(),
                            QString::fromStdString (wave->getName().toStdString()),
                            r.track - minTrack,
                            pos.getStart().inSeconds() - minStart,
                            pos.getLength().inSeconds(),
                            pos.getOffset().inSeconds() });
    }

    clipboardSpan = maxEnd - minStart;
    clipboardIsRange = false;
    clipboardTrackSpan = 1;
    setStatus (QString ("Copied %1 clip%2").arg (clipboard.size())
                   .arg (clipboard.size() == 1 ? "" : "s"));
}

void AudioEngine::copyRange (int trackFrom, int trackTo, double startSeconds, double endSeconds)
{
    if (edit == nullptr || endSeconds <= startSeconds)
        return;

    auto audioTracks = te::getAudioTracks (*edit);
    const int lo = juce::jlimit (0, juce::jmax (0, audioTracks.size() - 1), juce::jmin (trackFrom, trackTo));
    const int hi = juce::jlimit (0, juce::jmax (0, audioTracks.size() - 1), juce::jmax (trackFrom, trackTo));

    clipboard.clear();
    clipboardSpan = endSeconds - startSeconds;
    clipboardIsRange = true;
    clipboardTrackSpan = hi - lo + 1;

    for (int ti = lo; ti <= hi; ++ti)
    {
        auto* t = audioTracks[ti];
        if (t == nullptr)
            continue;

        for (auto* c : t->getClips())
        {
            auto* wave = dynamic_cast<te::WaveAudioClip*> (c);
            if (wave == nullptr)
                continue;

            const auto pos = wave->getPosition();
            const double cs = pos.getStart().inSeconds();
            const double ce = pos.getEnd().inSeconds();

            // Only the slice that falls inside the range, so a copy of bars
            // 5-9 contains bars 5-9 and not the whole clip they came from.
            const double s = juce::jmax (cs, startSeconds);
            const double e = juce::jmin (ce, endSeconds);
            if (e - s < 0.001)
                continue;

            clipboard.append ({ wave->getOriginalFile(),
                                QString::fromStdString (wave->getName().toStdString()),
                                ti - lo,
                                s - startSeconds,
                                e - s,
                                pos.getOffset().inSeconds() + (s - cs) });
        }
    }

    setStatus (QString ("Copied %1s of %2 track%3")
                   .arg (clipboardSpan, 0, 'f', 2)
                   .arg (hi - lo + 1).arg (hi == lo ? "" : "s"));
}

int AudioEngine::indexOfClip (te::ClipTrack& track, te::Clip* clip)
{
    const auto& clips = track.getClips();
    for (int i = 0; i < clips.size(); ++i)
        if (clips[i] == clip)
            return i;

    return -1;
}

QVariantList AudioEngine::stampClipboard (int baseTrack, double baseSeconds)
{
    QVariantList created;

    if (edit == nullptr || clipboard.isEmpty())
        return created;

    baseTrack = juce::jmax (0, baseTrack);
    baseSeconds = juce::jmax (0.0, baseSeconds);

    // Make sure every track the paste needs actually exists.
    int maxOffset = 0;
    for (const auto& it : clipboard)
        maxOffset = juce::jmax (maxOffset, it.trackOffset);

    edit->ensureNumberOfAudioTracks (baseTrack + maxOffset + 1);
    auto audioTracks = te::getAudioTracks (*edit);

    for (const auto& it : clipboard)
    {
        const int ti = baseTrack + it.trackOffset;
        if (ti < 0 || ti >= audioTracks.size())
            continue;

        auto* t = audioTracks[ti];
        if (t == nullptr || ! it.file.existsAsFile())
            continue;

        const auto start = tracktion::TimePosition::fromSeconds (baseSeconds + it.startOffset);
        const auto len   = tracktion::TimeDuration::fromSeconds (it.length);
        const auto off   = tracktion::TimeDuration::fromSeconds (it.sourceOffset);

        if (auto copy = t->insertWaveClip (it.name.toStdString(), it.file,
                                           { { start, start + len }, off }, false))
        {
            trimClipsUnder (*copy);

            // Index has to be read after the trim: cutting the clips underneath
            // can remove or split them, which shifts everything along.
            const int ci = indexOfClip (*t, copy.get());
            if (ci >= 0)
                created << ti << ci;
        }
    }

    return created;
}

QVariantList AudioEngine::paste (int trackIndex, double startSeconds)
{
    if (edit == nullptr || ! hasClipboard())
        return {};

    trackIndex = juce::jmax (0, trackIndex);
    startSeconds = juce::jmax (0.0, startSeconds);

    edit->getUndoManager().beginNewTransaction ("Paste");

    int cleared = 0;

    if (clipboardIsRange && clipboardSpan > 0.0)
    {
        // A range is a rectangle of time, silence included. Stamping it down
        // replaces the destination rather than layering on top of it — which
        // is what makes pasting an empty selection erase, and what makes a
        // pasted region look exactly like the one it was copied from.
        edit->ensureNumberOfAudioTracks (trackIndex + clipboardTrackSpan);
        cleared = clearRegion (trackIndex, trackIndex + clipboardTrackSpan - 1,
                               startSeconds, startSeconds + clipboardSpan);
    }

    auto created = stampClipboard (trackIndex, startSeconds);
    const int placed = created.size() / 2;

    rebuildTrackNames();
    emit tracksChanged();
    emit transportChanged();

    if (clipboardIsRange)
        setStatus (QString ("Pasted %1s (%2 clip%3%4)")
                       .arg (clipboardSpan, 0, 'f', 2)
                       .arg (placed).arg (placed == 1 ? "" : "s")
                       .arg (cleared > 0 ? QString (", replaced %1").arg (cleared) : ""));
    else
        setStatus (QString ("Pasted %1 clip%2").arg (placed).arg (placed == 1 ? "" : "s"));

    return created;
}

QVariantList AudioEngine::duplicateClipsAfter (const QVariantList& trackClipPairs)
{
    if (edit == nullptr || trackClipPairs.isEmpty())
        return {};

    auto audioTracks = te::getAudioTracks (*edit);

    // Snapshot what to copy before touching anything: inserting clips changes
    // the indices the caller gave us.
    struct Job { te::AudioTrack* track; juce::File file; QString name;
                 double start, length, offset; };
    QList<Job> jobs;

    for (int i = 0; i + 1 < trackClipPairs.size(); i += 2)
    {
        const int ti = trackClipPairs[i].toInt();
        const int ci = trackClipPairs[i + 1].toInt();

        if (ti < 0 || ti >= audioTracks.size())
            continue;

        auto* t = audioTracks[ti];
        if (t == nullptr || ci < 0 || ci >= t->getClips().size())
            continue;

        if (auto* wave = dynamic_cast<te::WaveAudioClip*> (t->getClips()[ci]))
        {
            const auto pos = wave->getPosition();
            jobs.append ({ t, wave->getOriginalFile(),
                           QString::fromStdString (wave->getName().toStdString()),
                           pos.getEnd().inSeconds(),          // right after it
                           pos.getLength().inSeconds(),
                           pos.getOffset().inSeconds() });
        }
    }

    if (jobs.isEmpty())
        return {};

    edit->getUndoManager().beginNewTransaction ("Duplicate");

    QVariantList created;
    auto audioTracksNow = te::getAudioTracks (*edit);

    for (const auto& j : jobs)
    {
        const auto start = tracktion::TimePosition::fromSeconds (j.start);
        const auto len   = tracktion::TimeDuration::fromSeconds (j.length);
        const auto off   = tracktion::TimeDuration::fromSeconds (j.offset);

        if (auto copy = j.track->insertWaveClip (j.name.toStdString(), j.file,
                                                 { { start, start + len }, off }, false))
        {
            trimClipsUnder (*copy);

            const int ti = audioTracksNow.indexOf (j.track);
            const int ci = indexOfClip (*j.track, copy.get());
            if (ti >= 0 && ci >= 0)
                created << ti << ci;
        }
    }

    const int placed = created.size() / 2;
    rebuildTrackNames();
    emit tracksChanged();
    emit transportChanged();
    setStatus (QString ("Duplicated %1 clip%2").arg (placed).arg (placed == 1 ? "" : "s"));
    return created;
}

void AudioEngine::duplicateRange (int trackFrom, int trackTo, double startSeconds, double endSeconds)
{
    if (edit == nullptr || endSeconds <= startSeconds)
        return;

    // Copying the range first means the duplicate is built from exactly the
    // material inside it, sliced at the edges.
    const auto savedClipboard = clipboard;
    const auto savedSpan = clipboardSpan;
    const auto savedIsRange = clipboardIsRange;
    const auto savedTrackSpan = clipboardTrackSpan;

    copyRange (trackFrom, trackTo, startSeconds, endSeconds);

    edit->getUndoManager().beginNewTransaction ("Duplicate range");

    const int lo = juce::jmin (trackFrom, trackTo);
    const int hi = juce::jmax (trackFrom, trackTo);
    const double span = endSeconds - startSeconds;

    // Same rectangle rule as paste: clear the destination, then stamp. An
    // empty selection therefore wipes the space it lands on instead of being
    // a no-op.
    const int cleared = clearRegion (lo, hi, endSeconds, endSeconds + span);
    const int placed = stampClipboard (lo, endSeconds).size() / 2;

    clipboard = savedClipboard;   // Cmd+D shouldn't clobber what you last copied
    clipboardSpan = savedSpan;
    clipboardIsRange = savedIsRange;
    clipboardTrackSpan = savedTrackSpan;

    rebuildTrackNames();
    emit tracksChanged();
    emit transportChanged();
    setStatus (QString ("Duplicated %1s (%2 clip%3%4)")
                   .arg (span, 0, 'f', 2)
                   .arg (placed).arg (placed == 1 ? "" : "s")
                   .arg (cleared > 0 ? QString (", replaced %1").arg (cleared) : ""));
}

int AudioEngine::clearRegion (int trackLo, int trackHi, double startSeconds, double endSeconds)
{
    if (edit == nullptr || endSeconds <= startSeconds)
        return 0;

    auto audioTracks = te::getAudioTracks (*edit);
    if (audioTracks.isEmpty())
        return 0;

    const int lo = juce::jlimit (0, audioTracks.size() - 1, juce::jmin (trackLo, trackHi));
    const int hi = juce::jlimit (0, audioTracks.size() - 1, juce::jmax (trackLo, trackHi));

    const tracktion::TimeRange range { tracktion::TimePosition::fromSeconds (startSeconds),
                                       tracktion::TimePosition::fromSeconds (endSeconds) };
    int touched = 0;

    for (int ti = lo; ti <= hi; ++ti)
    {
        auto* t = audioTracks[ti];
        if (t == nullptr)
            continue;

        // Snapshot: deleteRegion removes and splits clips as it goes.
        te::Clip::Array clips;
        for (auto* c : t->getClips())
            if (c != nullptr)
                clips.add (c);

        for (auto& c : clips)
        {
            if (! c->getPosition().time.intersects (range))
                continue;

            te::deleteRegion (*c, range);
            ++touched;
        }
    }

    if (touched > 0)
        lastClip = nullptr;

    return touched;
}

void AudioEngine::deleteRange (int trackFrom, int trackTo, double startSeconds, double endSeconds)
{
    if (edit == nullptr || endSeconds <= startSeconds)
        return;

    edit->getUndoManager().beginNewTransaction ("Delete range");
    const int touched = clearRegion (trackFrom, trackTo, startSeconds, endSeconds);
    rebuildTrackNames();
    emit tracksChanged();
    emit transportChanged();
    setStatus (QString ("Cleared %1s from %2 clip%3")
                   .arg (endSeconds - startSeconds, 0, 'f', 2)
                   .arg (touched).arg (touched == 1 ? "" : "s"));
}

QVariantList AudioEngine::moveTracksBy (const QVariantList& trackIndices, int delta)
{
    if (edit == nullptr || delta == 0 || trackIndices.isEmpty())
        return {};

    auto audioTracks = te::getAudioTracks (*edit);
    const int n = audioTracks.size();
    if (n < 2)
        return {};

    QList<int> sel;
    for (const auto& v : trackIndices)
    {
        const int i = v.toInt();
        if (i >= 0 && i < n && ! sel.contains (i))
            sel.append (i);
    }

    if (sel.isEmpty())
        return {};

    std::sort (sel.begin(), sel.end());

    // Clamp so the whole selection stays inside the list. A selection that
    // can't move the full distance moves as far as it can, rather than
    // refusing outright — which is what dragging against the end should feel
    // like.
    delta = juce::jmax (delta, -sel.first());
    delta = juce::jmin (delta, n - 1 - sel.last());
    if (delta == 0)
        return {};

    // Build the target order. Because delta is constant and sel is strictly
    // increasing, the destination slots are distinct and stay in the same
    // relative order, so the selection keeps its internal arrangement.
    QList<te::AudioTrack*> desired;
    desired.reserve (n);
    for (int i = 0; i < n; ++i)
        desired.append (nullptr);

    for (int k = 0; k < sel.size(); ++k)
        desired[sel[k] + delta] = audioTracks[sel[k]];

    QList<te::AudioTrack*> rest;
    for (int i = 0; i < n; ++i)
        if (! sel.contains (i))
            rest.append (audioTracks[i]);

    int r = 0;
    for (int i = 0; i < n; ++i)
        if (desired[i] == nullptr && r < rest.size())
            desired[i] = rest[r++];

    edit->getUndoManager().beginNewTransaction ("Move tracks");

    // Walk the list into shape one slot at a time. Everything before i is
    // already correct, so each move anchors to a track that won't move again.
    for (int i = 0; i < n; ++i)
    {
        auto current = te::getAudioTracks (*edit);
        if (i >= current.size() || desired[i] == nullptr)
            break;

        if (current[i] == desired[i])
            continue;

        if (i == 0)
            edit->moveTrack (desired[0], te::TrackInsertPoint (*current[0], true));
        else
            edit->moveTrack (desired[i], te::TrackInsertPoint (*desired[i - 1], false));
    }

    QVariantList newIndices;
    for (int i : sel)
        newIndices << (i + delta);

    rebuildTrackNames();
    emit tracksChanged();
    setStatus (QString ("Moved %1 track%2 by %3")
                   .arg (sel.size()).arg (sel.size() == 1 ? "" : "s").arg (delta));
    return newIndices;
}

QVariantList AudioEngine::clipsInRange (int trackFrom, int trackTo,
                                        double startSeconds, double endSeconds) const
{
    QVariantList out;
    if (edit == nullptr || endSeconds <= startSeconds)
        return out;

    auto audioTracks = te::getAudioTracks (*edit);
    if (audioTracks.isEmpty())
        return out;

    const int lo = juce::jlimit (0, audioTracks.size() - 1, juce::jmin (trackFrom, trackTo));
    const int hi = juce::jlimit (0, audioTracks.size() - 1, juce::jmax (trackFrom, trackTo));

    const tracktion::TimeRange range { tracktion::TimePosition::fromSeconds (startSeconds),
                                       tracktion::TimePosition::fromSeconds (endSeconds) };

    for (int ti = lo; ti <= hi; ++ti)
    {
        auto* t = audioTracks[ti];
        if (t == nullptr)
            continue;

        const auto& clips = t->getClips();
        for (int ci = 0; ci < clips.size(); ++ci)
            if (clips[ci] != nullptr && clips[ci]->getPosition().time.intersects (range))
                out << ti << ci;
    }

    return out;
}

QVariantList AudioEngine::moveClipsBy (const QVariantList& trackClipPairs,
                                       double deltaSeconds, int trackDelta)
{
    if (edit == nullptr || trackClipPairs.isEmpty())
        return {};

    auto audioTracks = te::getAudioTracks (*edit);
    const int n = audioTracks.size();
    if (n == 0)
        return {};

    // Snapshot the clips as ref-counted pointers: indices shift as soon as the
    // first one moves, so they can't be trusted past this point.
    struct Moving { te::Clip::Ptr clip; int track; double start; };
    QList<Moving> moving;

    double minStart = std::numeric_limits<double>::max();
    int minTrack = std::numeric_limits<int>::max();
    int maxTrack = 0;

    for (int i = 0; i + 1 < trackClipPairs.size(); i += 2)
    {
        const int ti = trackClipPairs[i].toInt();
        const int ci = trackClipPairs[i + 1].toInt();

        if (ti < 0 || ti >= n)
            continue;

        auto* t = audioTracks[ti];
        if (t == nullptr || ci < 0 || ci >= t->getClips().size())
            continue;

        if (auto* c = t->getClips()[ci])
        {
            const double st = c->getPosition().getStart().inSeconds();
            moving.append ({ c, ti, st });
            minStart = juce::jmin (minStart, st);
            minTrack = juce::jmin (minTrack, ti);
            maxTrack = juce::jmax (maxTrack, ti);
        }
    }

    if (moving.isEmpty())
        return {};

    // Clamp as a group, so the shape of the selection survives hitting an edge
    // instead of collapsing against it.
    deltaSeconds = juce::jmax (deltaSeconds, -minStart);
    trackDelta = juce::jlimit (-minTrack, n - 1 - maxTrack, trackDelta);

    if (deltaSeconds == 0.0 && trackDelta == 0)
        return {};

    edit->getUndoManager().beginNewTransaction ("Move clips");

    for (auto& m : moving)
    {
        const int dest = m.track + trackDelta;
        if (trackDelta != 0 && dest >= 0 && dest < n)
            if (auto* dst = audioTracks[dest])
                m.clip->moveTo (*dst);

        m.clip->setStart (tracktion::TimePosition::fromSeconds (m.start + deltaSeconds),
                          false, true);
    }

    // Trim only after everything has landed, so members of the group don't cut
    // each other while the move is half-applied.
    for (auto& m : moving)
        trimClipsUnder (*m.clip);

    QVariantList out;
    auto after = te::getAudioTracks (*edit);
    for (auto& m : moving)
    {
        if (auto* t = m.clip->getClipTrack())
        {
            const int ti = after.indexOf (dynamic_cast<te::AudioTrack*> (t));
            const int ci = indexOfClip (*t, m.clip.get());
            if (ti >= 0 && ci >= 0)
                out << ti << ci;
        }
    }

    rebuildTrackNames();
    emit tracksChanged();
    emit transportChanged();
    setStatus (QString ("Moved %1 clip%2").arg (moving.size()).arg (moving.size() == 1 ? "" : "s"));
    return out;
}

// ============================================================================
// MIDI tracks
// ============================================================================

namespace
{
    // Tracktion tracks don't carry a "kind", so we mark ours. It lives on the
    // track's ValueTree, which means it survives serialisation for free.
    const juce::Identifier kSpikeTrackKind ("spikeKind");

    // A movie track's one clip, and the fields on it. A custom ValueTree
    // child of the TRACK's own state rather than a real Tracktion Clip —
    // Tracktion has no video decode (TrackItem::Type::video is explicitly
    // unimplemented upstream) — so this is metadata Tracktion doesn't
    // understand but round-trips through its own save/load and undo for free,
    // the same trick spikeKind/spikeGroupId already rely on.
    const juce::Identifier kSpikeMovieClip ("SPIKEMOVIECLIP");
    const juce::Identifier kMovieFile ("file");     // absolute path, NOT a fileToken —
                                                     // tokens are a per-session cache and
                                                     // meaningless after a restart.
    const juce::Identifier kMovieStart ("start");
    const juce::Identifier kMovieLength ("length");
    const juce::Identifier kMovieName ("name");
    // kSpikeLinkId (shared with real clips' own state) is declared near the
    // top of the file — moveClip needs it much earlier than this block.
}

bool AudioEngine::isMidiTrack (te::AudioTrack& t)
{
    return t.state.getProperty (kSpikeTrackKind).toString() == "midi";
}

QString AudioEngine::trackKind (te::AudioTrack& t)
{
    const auto raw = t.state.getProperty (kSpikeTrackKind).toString();
    if (raw == "midi" || raw == "movie")
        return QString::fromStdString (raw.toStdString());
    return "audio";
}

bool AudioEngine::isMovieTrack (te::AudioTrack& t)
{
    return t.state.getProperty (kSpikeTrackKind).toString() == "movie";
}

juce::ValueTree AudioEngine::movieClipNode (te::AudioTrack& t)
{
    return t.state.getChildWithName (kSpikeMovieClip);
}

QString AudioEngine::instrumentNameOf (te::AudioTrack& t)
{
    // The instrument is whatever synth sits in the chain; there's at most one.
    for (auto p : t.pluginList)
        if (p != nullptr && p->isSynth())
            return QString::fromStdString (p->getName().toStdString());

    return {};
}

void AudioEngine::addMidiTrack()
{
    if (edit == nullptr)
        return;

    edit->getUndoManager().beginNewTransaction ("Add MIDI track");

    const int n = te::getAudioTracks (*edit).size();
    edit->ensureNumberOfAudioTracks (n + 1);

    auto* track = te::getAudioTracks (*edit)[n];
    if (track == nullptr)
        return;

    track->state.setProperty (kSpikeTrackKind, "midi", &edit->getUndoManager());
    track->setName ("MIDI " + juce::String (n + 1));

    // 4OSC is Tracktion's built-in synth, so a new MIDI track can make a sound
    // without the user hunting for a plugin first.
    if (auto synth = edit->getPluginCache().createNewPlugin (te::FourOscPlugin::xmlTypeName, {}))
        track->pluginList.insertPlugin (synth, 0, nullptr);

    rebuildTrackNames();
    emit tracksChanged();
    setStatus (QString ("Added MIDI track with %1")
                   .arg (instrumentNameOf (*track).isEmpty() ? "no instrument"
                                                             : instrumentNameOf (*track)));
}

void AudioEngine::addMidiClip (int trackIndex, double startSeconds, double lengthSeconds)
{
    if (edit == nullptr || lengthSeconds <= 0.0)
        return;

    auto audioTracks = te::getAudioTracks (*edit);
    if (trackIndex < 0 || trackIndex >= audioTracks.size())
        return;

    auto* track = audioTracks[trackIndex];
    if (track == nullptr)
        return;

    edit->getUndoManager().beginNewTransaction ("Add MIDI clip");

    startSeconds = juce::jmax (0.0, startSeconds);
    const auto start = tracktion::TimePosition::fromSeconds (startSeconds);
    const auto len   = tracktion::TimeDuration::fromSeconds (lengthSeconds);

    if (auto* clip = track->insertNewClip (te::TrackItem::Type::midi, "MIDI",
                                           { { start, start + len }, {} }, nullptr))
    {
        trimClipsUnder (*clip);
        setStatus ("Added MIDI clip");
    }

    rebuildTrackNames();
    emit tracksChanged();
    emit transportChanged();
}

void AudioEngine::addNote (int trackIndex, int clipIndex, int pitch,
                           double startSeconds, double lengthSeconds, int velocity)
{
    if (edit == nullptr || lengthSeconds <= 0.0)
        return;

    auto audioTracks = te::getAudioTracks (*edit);
    if (trackIndex < 0 || trackIndex >= audioTracks.size())
        return;

    auto* track = audioTracks[trackIndex];
    if (track == nullptr || clipIndex < 0 || clipIndex >= track->getClips().size())
        return;

    auto* mc = dynamic_cast<te::MidiClip*> (track->getClips()[clipIndex]);
    if (mc == nullptr)
        return;

    edit->getUndoManager().beginNewTransaction ("Add note");

    // The UI works in edit seconds; the sequence works in beats relative to the
    // clip's content. getContentBeatAtTime does that conversion including the
    // clip's offset, so trimmed and moved clips still land their notes right.
    const auto startBeat = mc->getContentBeatAtTime (tracktion::TimePosition::fromSeconds (startSeconds));
    const auto endBeat   = mc->getContentBeatAtTime (tracktion::TimePosition::fromSeconds (startSeconds + lengthSeconds));

    mc->getSequence().addNote (juce::jlimit (0, 127, pitch),
                               startBeat, endBeat - startBeat,
                               juce::jlimit (1, 127, velocity),
                               0, &edit->getUndoManager());

    emit tracksChanged();
}

void AudioEngine::removeNote (int trackIndex, int clipIndex, int noteIndex)
{
    if (edit == nullptr)
        return;

    auto audioTracks = te::getAudioTracks (*edit);
    if (trackIndex < 0 || trackIndex >= audioTracks.size())
        return;

    auto* track = audioTracks[trackIndex];
    if (track == nullptr || clipIndex < 0 || clipIndex >= track->getClips().size())
        return;

    auto* mc = dynamic_cast<te::MidiClip*> (track->getClips()[clipIndex]);
    if (mc == nullptr)
        return;

    auto& seq = mc->getSequence();
    if (noteIndex < 0 || noteIndex >= seq.getNumNotes())
        return;

    edit->getUndoManager().beginNewTransaction ("Delete note");
    seq.removeNote (*seq.getNotes()[noteIndex], &edit->getUndoManager());

    emit tracksChanged();
}

te::MidiNote* AudioEngine::findMidiNote (int trackIndex, int clipIndex, int noteIndex, te::MidiClip*& outClip)
{
    outClip = nullptr;
    if (edit == nullptr)
        return nullptr;

    auto audioTracks = te::getAudioTracks (*edit);
    if (trackIndex < 0 || trackIndex >= audioTracks.size())
        return nullptr;

    auto* track = audioTracks[trackIndex];
    if (track == nullptr || clipIndex < 0 || clipIndex >= track->getClips().size())
        return nullptr;

    auto* mc = dynamic_cast<te::MidiClip*> (track->getClips()[clipIndex]);
    if (mc == nullptr)
        return nullptr;

    auto& seq = mc->getSequence();
    if (noteIndex < 0 || noteIndex >= seq.getNumNotes())
        return nullptr;

    outClip = mc;
    return seq.getNotes()[noteIndex];
}

void AudioEngine::moveNote (int trackIndex, int clipIndex, int noteIndex, int newPitch, double newStartSeconds)
{
    te::MidiClip* mc = nullptr;
    auto* note = findMidiNote (trackIndex, clipIndex, noteIndex, mc);
    if (note == nullptr)
        return;

    edit->getUndoManager().beginNewTransaction ("Move note");

    const auto newStartBeat = mc->getContentBeatAtTime (
        tracktion::TimePosition::fromSeconds (juce::jmax (0.0, newStartSeconds)));
    note->setStartAndLength (newStartBeat, note->getLengthBeats(), &edit->getUndoManager());
    note->setNoteNumber (juce::jlimit (0, 127, newPitch), &edit->getUndoManager());

    emit tracksChanged();
}

void AudioEngine::resizeNote (int trackIndex, int clipIndex, int noteIndex, double newEndSeconds)
{
    te::MidiClip* mc = nullptr;
    auto* note = findMidiNote (trackIndex, clipIndex, noteIndex, mc);
    if (note == nullptr)
        return;

    const auto newEndBeat = mc->getContentBeatAtTime (
        tracktion::TimePosition::fromSeconds (juce::jmax (0.0, newEndSeconds)));
    const auto newLength = newEndBeat - note->getStartBeat();
    // A note can't have zero or negative length; the grid unit used to place
    // new notes (1/16 note, per addNote's own default) is a reasonable floor.
    if (newLength <= tracktion::BeatDuration::fromBeats (0.0))
        return;

    edit->getUndoManager().beginNewTransaction ("Resize note");
    note->setStartAndLength (note->getStartBeat(), newLength, &edit->getUndoManager());

    emit tracksChanged();
}

void AudioEngine::setNoteVelocity (int trackIndex, int clipIndex, int noteIndex, int velocity)
{
    te::MidiClip* mc = nullptr;
    auto* note = findMidiNote (trackIndex, clipIndex, noteIndex, mc);
    if (note == nullptr)
        return;

    edit->getUndoManager().beginNewTransaction ("Set note velocity");
    note->setVelocity (juce::jlimit (1, 127, velocity), &edit->getUndoManager());

    emit tracksChanged();
}

// ============================================================================
// Movie/video reference tracks + clip linking
// ============================================================================

QString AudioEngine::getClipLinkId (int trackIndex, int clipIndex) const
{
    if (edit == nullptr)
        return {};

    auto audioTracks = te::getAudioTracks (*edit);
    if (trackIndex < 0 || trackIndex >= audioTracks.size())
        return {};

    auto* t = audioTracks[trackIndex];
    if (t == nullptr)
        return {};

    if (isMovieTrack (*t))
    {
        auto node = movieClipNode (*t);
        return node.isValid()
                   ? QString::fromStdString (node.getProperty (kSpikeLinkId).toString().toStdString())
                   : QString();
    }

    if (clipIndex < 0 || clipIndex >= t->getClips().size())
        return {};

    if (auto* c = t->getClips()[clipIndex])
        return QString::fromStdString (c->state.getProperty (kSpikeLinkId).toString().toStdString());

    return {};
}

void AudioEngine::setClipLinkId (int trackIndex, int clipIndex, const QString& linkId)
{
    if (edit == nullptr)
        return;

    auto audioTracks = te::getAudioTracks (*edit);
    if (trackIndex < 0 || trackIndex >= audioTracks.size())
        return;

    auto* t = audioTracks[trackIndex];
    if (t == nullptr)
        return;

    const juce::String jLinkId (linkId.toStdString());

    if (isMovieTrack (*t))
    {
        auto node = movieClipNode (*t);
        if (node.isValid())
            node.setProperty (kSpikeLinkId, jLinkId, &edit->getUndoManager());
        return;
    }

    if (clipIndex < 0 || clipIndex >= t->getClips().size())
        return;

    if (auto* c = t->getClips()[clipIndex])
        c->state.setProperty (kSpikeLinkId, jLinkId, &edit->getUndoManager());
}

void AudioEngine::linkClips (int trackA, int clipA, int trackB, int clipB)
{
    if (edit == nullptr)
        return;

    edit->getUndoManager().beginNewTransaction ("Link clips");

    const auto linkId = QString::fromStdString (juce::Uuid().toString().toStdString());
    setClipLinkId (trackA, clipA, linkId);
    setClipLinkId (trackB, clipB, linkId);

    emit tracksChanged();
}

void AudioEngine::unlinkClips (int trackIndex, int clipIndex)
{
    if (edit == nullptr)
        return;

    const auto linkId = getClipLinkId (trackIndex, clipIndex);
    if (linkId.isEmpty())
        return;

    edit->getUndoManager().beginNewTransaction ("Unlink clips");

    // Clear it everywhere it appears. A well-formed link only ever has one
    // partner, but scanning rather than assuming that can't leave a dangling
    // half-link if something is ever off.
    const juce::String targetLinkId (linkId.toStdString());

    for (auto* t : te::getAudioTracks (*edit))
    {
        if (t == nullptr)
            continue;

        if (isMovieTrack (*t))
        {
            auto node = movieClipNode (*t);
            if (node.isValid() && node.getProperty (kSpikeLinkId).toString() == targetLinkId)
                node.setProperty (kSpikeLinkId, juce::String(), &edit->getUndoManager());
            continue;
        }

        for (auto* c : t->getClips())
            if (c != nullptr && c->state.getProperty (kSpikeLinkId).toString() == targetLinkId)
                c->state.setProperty (kSpikeLinkId, juce::String(), &edit->getUndoManager());
    }

    emit tracksChanged();
}

QVariantList AudioEngine::linkedPartnerOf (int trackIndex, int clipIndex) const
{
    QVariantList out;
    if (edit == nullptr)
        return out;

    const auto linkId = getClipLinkId (trackIndex, clipIndex);
    if (linkId.isEmpty())
        return out;

    const juce::String targetLinkId (linkId.toStdString());
    auto audioTracks = te::getAudioTracks (*edit);

    for (int ti = 0; ti < audioTracks.size(); ++ti)
    {
        auto* t = audioTracks[ti];
        if (t == nullptr)
            continue;

        if (isMovieTrack (*t))
        {
            if (ti == trackIndex && clipIndex == 0)
                continue;   // that's the clip we started from

            auto node = movieClipNode (*t);
            if (node.isValid() && node.getProperty (kSpikeLinkId).toString() == targetLinkId)
            {
                out << ti << 0;
                return out;
            }
            continue;
        }

        const auto& clips = t->getClips();
        for (int ci = 0; ci < clips.size(); ++ci)
        {
            if (ti == trackIndex && ci == clipIndex)
                continue;   // that's the clip we started from

            if (auto* c = clips[ci])
            {
                if (c->state.getProperty (kSpikeLinkId).toString() == targetLinkId)
                {
                    out << ti << ci;
                    return out;
                }
            }
        }
    }

    return out;
}

void AudioEngine::propagateLinkedMove (const QString& linkId, double deltaSeconds,
                                       te::Clip* excludeClip, te::AudioTrack* excludeMovieTrack)
{
    if (edit == nullptr || linkId.isEmpty() || deltaSeconds == 0.0)
        return;

    const juce::String targetLinkId (linkId.toStdString());

    for (auto* t : te::getAudioTracks (*edit))
    {
        if (t == nullptr || t == excludeMovieTrack)
            continue;

        if (isMovieTrack (*t))
        {
            auto node = movieClipNode (*t);
            if (node.isValid() && node.getProperty (kSpikeLinkId).toString() == targetLinkId)
            {
                const double newStart = juce::jmax (0.0, (double) node.getProperty (kMovieStart, 0.0) + deltaSeconds);
                node.setProperty (kMovieStart, newStart, &edit->getUndoManager());
            }
            continue;
        }

        for (auto* c : t->getClips())
        {
            if (c == nullptr || c == excludeClip)
                continue;

            if (c->state.getProperty (kSpikeLinkId).toString() == targetLinkId)
            {
                const double newStart = juce::jmax (0.0, c->getPosition().getStart().inSeconds() + deltaSeconds);
                c->setStart (tracktion::TimePosition::fromSeconds (newStart), false, true);
            }
        }
    }
}

void AudioEngine::moveMovieClip (int trackIndex, double newStartSeconds)
{
    if (edit == nullptr)
        return;

    auto audioTracks = te::getAudioTracks (*edit);
    if (trackIndex < 0 || trackIndex >= audioTracks.size())
        return;

    auto* t = audioTracks[trackIndex];
    if (t == nullptr || ! isMovieTrack (*t))
        return;

    auto node = movieClipNode (*t);
    if (! node.isValid())
        return;

    const double originalStart = (double) node.getProperty (kMovieStart, 0.0);
    const auto linkId = QString::fromStdString (node.getProperty (kSpikeLinkId).toString().toStdString());

    newStartSeconds = juce::jmax (0.0, newStartSeconds);

    edit->getUndoManager().beginNewTransaction ("Move movie clip");
    node.setProperty (kMovieStart, newStartSeconds, &edit->getUndoManager());

    if (! linkId.isEmpty())
        propagateLinkedMove (linkId, newStartSeconds - originalStart, nullptr, t);

    emit tracksChanged();
}

QUrl AudioEngine::movieFileUrl (int trackIndex) const
{
    if (edit == nullptr)
        return {};

    auto audioTracks = te::getAudioTracks (*edit);
    if (trackIndex < 0 || trackIndex >= audioTracks.size())
        return {};

    auto* t = audioTracks[trackIndex];
    if (t == nullptr || ! isMovieTrack (*t))
        return {};

    auto node = movieClipNode (*t);
    if (! node.isValid())
        return {};

    const juce::File file (node.getProperty (kMovieFile).toString());
    if (! file.existsAsFile())
        return {};

    return QUrl::fromLocalFile (QString::fromStdString (file.getFullPathName().toStdString()));
}

void AudioEngine::importVideoFile (const QUrl& url, int trackIndex, double startSeconds)
{
    if (edit == nullptr)
        return;

    const QString path = url.isLocalFile() ? url.toLocalFile() : url.toString();
    const juce::File videoFile (path.toStdString());

    if (! videoFile.existsAsFile())
    {
        setStatus (QString ("Not a file: %1").arg (path));
        return;
    }

    // Container duration via ffprobe — works whether or not the file HAS an
    // audio stream, unlike trying to open it as an audio file (JUCE's
    // AudioFormatManager doesn't know MP4/MOV containers at all). Quick
    // metadata-only read, so a short bounded blocking wait here is fine;
    // the actual audio extraction below is the one that runs async.
    double durationSeconds = 0.0;
    {
        QProcess probe;
        probe.start ("ffprobe", { "-v", "quiet", "-show_entries", "format=duration",
                                  "-of", "default=noprint_wrappers=1:nokey=1", path });
        probe.waitForFinished (5000);
        durationSeconds = QString::fromUtf8 (probe.readAllStandardOutput()).trimmed().toDouble();
    }

    if (durationSeconds <= 0.0)
    {
        setStatus (QString ("Couldn't read video duration: %1").arg (videoFile.getFileName().toRawUTF8()));
        return;
    }

    startSeconds = juce::jmax (0.0, startSeconds);

    // Regenerated on every import — no cache-invalidation logic for v1.
    // Demuxing audio-only is a stream copy/transcode, not a video re-encode,
    // so this is fast even for a several-minute file.
    auto cacheDir = juce::File::getSpecialLocation (juce::File::userApplicationDataDirectory)
                        .getChildFile ("Caches/QtTracktionSpike/VideoAudio");
    cacheDir.createDirectory();
    const auto wavFile = cacheDir.getChildFile (videoFile.getFileNameWithoutExtension().toStdString() + ".wav");

    setStatus (QString ("Extracting audio from %1…").arg (videoFile.getFileName().toRawUTF8()));

    auto* proc = new QProcess (this);
    proc->setProgram ("ffmpeg");
    proc->setArguments ({ "-y", "-i", path, "-vn", "-acodec", "pcm_s16le",
                         "-ar", "44100", "-ac", "2",
                         QString::fromStdString (wavFile.getFullPathName().toStdString()) });

    const QString videoPathCopy = path;
    const QString wavPathCopy = QString::fromStdString (wavFile.getFullPathName().toStdString());
    const QString videoNameCopy = QString::fromStdString (videoFile.getFileNameWithoutExtension().toStdString());

    connect (proc, QOverload<int, QProcess::ExitStatus>::of (&QProcess::finished), this,
            [this, proc, videoPathCopy, wavPathCopy, videoNameCopy, trackIndex, startSeconds, durationSeconds]
            (int exitCode, QProcess::ExitStatus)
    {
        proc->deleteLater();

        if (edit == nullptr)
            return;

        const juce::File videoFileL (videoPathCopy.toStdString());
        const juce::File wavFileL (wavPathCopy.toStdString());
        const bool hasAudio = exitCode == 0 && wavFileL.existsAsFile() && wavFileL.getSize() > 0;

        edit->getUndoManager().beginNewTransaction ("Import video");

        // ---- the movie track: real, empty, tagged ----
        auto audioTracksNow = te::getAudioTracks (*edit);
        int movieIdx = trackIndex;
        if (movieIdx < 0 || movieIdx >= audioTracksNow.size())
        {
            movieIdx = audioTracksNow.size();
            edit->ensureNumberOfAudioTracks (movieIdx + 1);
            audioTracksNow = te::getAudioTracks (*edit);
        }

        auto* movieTrack = audioTracksNow[movieIdx];
        if (movieTrack == nullptr)
        {
            setStatus ("Could not create the movie track.");
            return;
        }

        movieTrack->state.setProperty (kSpikeTrackKind, "movie", &edit->getUndoManager());
        movieTrack->setName (videoNameCopy.toStdString());

        juce::ValueTree clipNode (kSpikeMovieClip);
        clipNode.setProperty (kMovieFile, juce::String (videoPathCopy.toStdString()), &edit->getUndoManager());
        clipNode.setProperty (kMovieStart, startSeconds, &edit->getUndoManager());
        clipNode.setProperty (kMovieLength, durationSeconds, &edit->getUndoManager());
        clipNode.setProperty (kMovieName, juce::String (videoNameCopy.toStdString()), &edit->getUndoManager());
        clipNode.setProperty (kSpikeLinkId, juce::String(), &edit->getUndoManager());
        movieTrack->state.addChild (clipNode, -1, &edit->getUndoManager());

        // ---- the linked audio track, only if the video actually had audio ----
        bool linked = false;

        if (hasAudio)
        {
            const int n = te::getAudioTracks (*edit).size();
            edit->ensureNumberOfAudioTracks (n + 1);

            if (auto* audioTrack = te::getAudioTracks (*edit)[n])
            {
                audioTrack->setName (videoNameCopy.toStdString());

                te::AudioFile audioFileForClip (edit->engine, wavFileL);
                if (audioFileForClip.isValid())
                {
                    const auto start = tracktion::TimePosition::fromSeconds (startSeconds);
                    const auto len   = tracktion::TimeDuration::fromSeconds (audioFileForClip.getLength());

                    if (auto clip = audioTrack->insertWaveClip (videoNameCopy.toStdString(), wavFileL,
                                                                { { start, start + len }, {} }, false))
                    {
                        // Linked by default — a shared id on the movie node's
                        // own property and the real clip's own state.
                        const auto linkId = juce::Uuid().toString();
                        clipNode.setProperty (kSpikeLinkId, linkId, &edit->getUndoManager());
                        clip->state.setProperty (kSpikeLinkId, linkId, &edit->getUndoManager());
                        linked = true;
                    }
                }
            }
        }

        rebuildTrackNames();
        emit tracksChanged();
        setStatus (linked
                       ? QString ("Imported %1 (video + linked audio)").arg (videoNameCopy)
                       : QString ("Imported %1 (video only — no audio stream found)").arg (videoNameCopy));
    });

    proc->start();
}

// ============================================================================
// Musical regions + frame rate (timecode/frame ruler support)
// ============================================================================

namespace
{
    struct SpikeInterval { double start; double end; };

    QList<SpikeInterval> readMusicalIntervals (const juce::ValueTree& regionsNode)
    {
        QList<SpikeInterval> result;
        for (int i = 0; i < regionsNode.getNumChildren(); ++i)
        {
            auto r = regionsNode.getChild (i);
            result.append ({ (double) r.getProperty (kRegionStart, 0.0),
                              (double) r.getProperty (kRegionEnd, 0.0) });
        }
        return result;
    }

    void writeMusicalIntervals (juce::ValueTree& regionsNode, const QList<SpikeInterval>& intervals,
                                juce::UndoManager* um)
    {
        regionsNode.removeAllChildren (um);
        for (const auto& iv : intervals)
        {
            juce::ValueTree r (kSpikeRegion);
            r.setProperty (kRegionStart, iv.start, um);
            r.setProperty (kRegionEnd, iv.end, um);
            regionsNode.appendChild (r, um);
        }
    }

    // Sorts and fuses overlapping/touching ranges so the stored list never
    // grows a redundant representation of the same musical stretch.
    QList<SpikeInterval> mergeMusicalIntervals (QList<SpikeInterval> intervals)
    {
        std::sort (intervals.begin(), intervals.end(),
                  [] (const SpikeInterval& a, const SpikeInterval& b) { return a.start < b.start; });

        QList<SpikeInterval> merged;
        for (const auto& iv : intervals)
        {
            if (! merged.isEmpty() && iv.start <= merged.last().end + 1.0e-6)
                merged.last().end = std::max (merged.last().end, iv.end);
            else
                merged.append (iv);
        }
        return merged;
    }

    // Removes [start,end) from the set, splitting any interval it cuts
    // through the middle of into two.
    QList<SpikeInterval> subtractMusicalInterval (const QList<SpikeInterval>& intervals,
                                                  double start, double end)
    {
        QList<SpikeInterval> result;
        for (const auto& iv : intervals)
        {
            if (iv.end <= start || iv.start >= end)
            {
                result.append (iv);
                continue;
            }
            if (iv.start < start)
                result.append ({ iv.start, start });
            if (iv.end > end)
                result.append ({ end, iv.end });
        }
        return result;
    }
}

double AudioEngine::frameRate() const
{
    if (edit == nullptr)
        return 30.0;

    const double fps = (double) edit->state.getProperty (kSpikeFrameRate, 30.0);
    return fps > 0.0 ? fps : 30.0;
}

void AudioEngine::setFrameRate (double fps)
{
    if (edit == nullptr || fps <= 0.0 || std::abs (fps - frameRate()) < 1.0e-9)
        return;

    edit->state.setProperty (kSpikeFrameRate, fps, &edit->getUndoManager());
    markDirty();
    emit frameRateChanged();
}

QVariantList AudioEngine::musicalRegions() const
{
    QVariantList out;
    if (edit == nullptr)
        return out;

    auto regionsNode = edit->state.getChildWithName (kSpikeMusicalRegions);
    if (! regionsNode.isValid())
        return out;   // legacy project: no node at all, nothing to list

    for (const auto& iv : readMusicalIntervals (regionsNode))
    {
        QVariantMap m;
        m["start"] = iv.start;
        m["end"] = iv.end;
        out.append (m);
    }
    return out;
}

bool AudioEngine::isMusical (double seconds) const
{
    if (edit == nullptr)
        return true;

    auto regionsNode = edit->state.getChildWithName (kSpikeMusicalRegions);
    if (! regionsNode.isValid())
        return true;   // legacy project (or pre-feature save): whole timeline is musical

    for (const auto& iv : readMusicalIntervals (regionsNode))
        if (seconds >= iv.start && seconds < iv.end)
            return true;

    return false;   // node exists (opted in) but nothing covers this point
}

void AudioEngine::setMusicalRegion (double startSeconds, double endSeconds, bool musical)
{
    if (edit == nullptr || endSeconds <= startSeconds)
        return;

    auto regionsNode = edit->state.getOrCreateChildWithName (kSpikeMusicalRegions, &edit->getUndoManager());
    auto intervals = readMusicalIntervals (regionsNode);

    if (musical)
    {
        intervals.append ({ startSeconds, endSeconds });
        intervals = mergeMusicalIntervals (intervals);
    }
    else
    {
        intervals = subtractMusicalInterval (intervals, startSeconds, endSeconds);
    }

    writeMusicalIntervals (regionsNode, intervals, &edit->getUndoManager());
    markDirty();
    emit musicalRegionsChanged();
}

// ============================================================================
// Device chain
// ============================================================================

namespace
{
    // Every Tracktion track carries a volume/pan plugin and a level meter.
    // Those are the fader, not devices — showing them in the chain would be
    // like Ableton listing the mixer strip as a plug-in.
    bool isChainFurniture (te::Plugin& p)
    {
        const auto t = p.getPluginType();
        return t == te::VolumeAndPanPlugin::xmlTypeName
            || t == te::LevelMeterPlugin::xmlTypeName;
    }

    // Real indices into the track's plugin list, in chain order, skipping the
    // furniture. The UI works in these positions and never sees the rest.
    juce::Array<int> visiblePluginIndices (te::AudioTrack& t)
    {
        juce::Array<int> out;
        int i = 0;

        for (auto p : t.pluginList)
        {
            if (p != nullptr && ! isChainFurniture (*p))
                out.add (i);
            ++i;
        }

        return out;
    }

    te::Plugin::Ptr visiblePluginAt (te::AudioTrack& t, int visibleIndex)
    {
        auto idx = visiblePluginIndices (t);
        if (visibleIndex < 0 || visibleIndex >= idx.size())
            return {};

        return t.pluginList[idx[visibleIndex]];
    }
}

QVariantList AudioEngine::trackDevices (int trackIndex) const
{
    QVariantList out;
    if (edit == nullptr)
        return out;

    auto audioTracks = te::getAudioTracks (*edit);
    if (trackIndex < 0 || trackIndex >= audioTracks.size())
        return out;

    auto* t = audioTracks[trackIndex];
    if (t == nullptr)
        return out;

    int visible = 0;
    for (auto p : t->pluginList)
    {
        if (p == nullptr || isChainFurniture (*p))
            continue;

        // hasEditor is a cheap query straight off the underlying
        // AudioPluginInstance — NOT p->createEditor(), which would actually
        // construct a real (and, for some plugins, expensive) editor
        // component just to answer a boolean, and trackDevices() is called
        // on every devicesChanged, i.e. often.
        auto* external = dynamic_cast<te::ExternalPlugin*> (p);
        auto* instance = external != nullptr ? external->getAudioPluginInstance() : nullptr;

        QVariantMap d;
        d["index"]     = visible++;
        d["name"]      = QString::fromStdString (p->getName().toStdString());
        d["type"]      = QString::fromStdString (p->getPluginType().toStdString());
        d["isSynth"]   = p->isSynth();
        d["enabled"]   = p->isEnabled();
        d["numParams"] = p->getNumAutomatableParameters();
        d["external"]  = external != nullptr;
        d["hasEditor"] = instance != nullptr && instance->hasEditor();
        out.append (d);
    }

    return out;
}

QVariantList AudioEngine::deviceParameters (int trackIndex, int deviceIndex) const
{
    QVariantList out;
    if (edit == nullptr)
        return out;

    auto audioTracks = te::getAudioTracks (*edit);
    if (trackIndex < 0 || trackIndex >= audioTracks.size())
        return out;

    auto* t = audioTracks[trackIndex];
    if (t == nullptr)
        return out;

    auto plugin = visiblePluginAt (*t, deviceIndex);
    if (plugin == nullptr)
        return out;

    int i = 0;
    for (auto* param : plugin->getAutomatableParameters())
    {
        if (param == nullptr)
            continue;

        QVariantMap p;
        p["index"] = i++;
        p["name"]  = QString::fromStdString (param->getParameterName().toStdString());
        // Normalised, because every parameter has a different unit and range;
        // the plugin's own formatting is carried alongside as text.
        p["value"] = (double) param->getCurrentNormalisedValue();
        p["text"]  = QString::fromStdString (param->getCurrentValueAsString().toStdString());
        out.append (p);
    }

    return out;
}

void AudioEngine::setDeviceParameter (int trackIndex, int deviceIndex,
                                      int paramIndex, double normalised)
{
    if (edit == nullptr)
        return;

    auto audioTracks = te::getAudioTracks (*edit);
    if (trackIndex < 0 || trackIndex >= audioTracks.size())
        return;

    auto* t = audioTracks[trackIndex];
    if (t == nullptr)
        return;

    auto plugin = visiblePluginAt (*t, deviceIndex);
    if (plugin == nullptr)
        return;

    auto params = plugin->getAutomatableParameters();
    if (paramIndex < 0 || paramIndex >= params.size())
        return;

    if (auto* param = params[paramIndex])
    {
        const auto range = param->getValueRange();
        const float v = range.getStart()
                        + (float) juce::jlimit (0.0, 1.0, normalised) * range.getLength();
        param->setParameter (v, juce::sendNotification);
        emit devicesChanged();
    }
}

QVariantList AudioEngine::availableDevices() const
{
    // Tracktion's built-ins, plus anything the last scanForPlugins() found.
    const struct { const char* type; const char* name; bool synth; } kinds[] =
    {
        { te::FourOscPlugin::xmlTypeName,     "4OSC",        true  },
        { te::SamplerPlugin::xmlTypeName,     "Sampler",     true  },
        { te::ReverbPlugin::xmlTypeName,      "Reverb",      false },
        { te::DelayPlugin::xmlTypeName,       "Delay",       false },
        { te::ChorusPlugin::xmlTypeName,      "Chorus",      false },
        { te::PhaserPlugin::xmlTypeName,      "Phaser",      false },
        { te::EqualiserPlugin::xmlTypeName,   "EQ",          false },
        { te::CompressorPlugin::xmlTypeName,  "Compressor",  false },
        { te::LowPassPlugin::xmlTypeName,     "Low/High Pass", false },
        { te::PitchShiftPlugin::xmlTypeName,  "Pitch Shift", false },
    };

    QVariantList out;
    for (const auto& k : kinds)
    {
        QVariantMap m;
        m["type"]     = QString::fromUtf8 (k.type);
        m["name"]     = QString::fromUtf8 (k.name);
        m["isSynth"]  = k.synth;
        m["external"] = false;
        out.append (m);
    }

    for (const auto& desc : engine.getPluginManager().knownPluginList.getTypes())
    {
        QVariantMap m;
        m["type"]         = externalDeviceType (desc);
        m["name"]         = QString::fromStdString (desc.name.toStdString());
        m["isSynth"]      = desc.isInstrument;
        m["external"]     = true;
        m["manufacturer"] = QString::fromStdString (desc.manufacturerName.toStdString());
        m["format"]       = QString::fromStdString (desc.pluginFormatName.toStdString());
        out.append (m);
    }

    return out;
}

void AudioEngine::addDevice (int trackIndex, const QString& type, int slot)
{
    if (edit == nullptr)
        return;

    auto audioTracks = te::getAudioTracks (*edit);
    if (trackIndex < 0 || trackIndex >= audioTracks.size())
        return;

    auto* t = audioTracks[trackIndex];
    if (t == nullptr)
        return;

    // "external:<identifier>" (see externalDeviceType) is a scanned
    // third-party plugin — everything else is one of Tracktion's built-ins,
    // created the same way this always has been.
    static const QString kExternalPrefix = "external:";
    te::Plugin::Ptr plugin;

    if (type.startsWith (kExternalPrefix))
    {
        const auto identifier = type.mid (kExternalPrefix.length());
        juce::PluginDescription desc;
        if (findScannedPlugin (identifier, desc))
            plugin = edit->getPluginCache().createNewPlugin (te::ExternalPlugin::xmlTypeName, desc);

        if (plugin == nullptr)
        {
            setStatus (QString ("Could not find scanned plugin %1").arg (identifier));
            return;
        }
    }
    else
    {
        plugin = edit->getPluginCache().createNewPlugin (type.toStdString(), {});
    }

    if (plugin == nullptr)
    {
        setStatus (QString ("Could not create %1").arg (type));
        return;
    }

    edit->getUndoManager().beginNewTransaction ("Add device");

    // Translate the visible slot into a real position in the plugin list.
    // Inserting at the end of the visible chain still has to land BEFORE the
    // volume/meter pair, or the new device would sit after the fader and
    // process nothing.
    auto idx = visiblePluginIndices (*t);
    int realIndex;

    if (idx.isEmpty())
        realIndex = 0;
    else if (slot <= 0)
        realIndex = idx.getFirst();
    else if (slot >= idx.size())
        realIndex = idx.getLast() + 1;
    else
        realIndex = idx[slot];

    t->pluginList.insertPlugin (plugin, realIndex, nullptr);

    // For an ExternalPlugin this is what actually creates the wrapped
    // juce::AudioPluginInstance and builds its parameter list — inserting
    // into the track's plugin list alone does NOT do this (confirmed by
    // instrumentation: trackDevices() reported numParams=0/hasEditor=false
    // immediately after addDevice() without this call). Normally it happens
    // implicitly the first time the edit's playback graph is built, which
    // doesn't occur until transport start — much too late for a device the
    // user just added expecting to see and use it right away. A no-op for
    // built-ins (their base-class default just reapplies saved parameter
    // values), so this is safe to call unconditionally.
    plugin->initialiseFully();

    rebuildTrackNames();
    emit devicesChanged();
    emit tracksChanged();
    setStatus (QString ("Added %1").arg (QString::fromStdString (plugin->getName().toStdString())));
}

void AudioEngine::removeDevice (int trackIndex, int deviceIndex)
{
    if (edit == nullptr)
        return;

    auto audioTracks = te::getAudioTracks (*edit);
    if (trackIndex < 0 || trackIndex >= audioTracks.size())
        return;

    auto* t = audioTracks[trackIndex];
    if (t == nullptr)
        return;

    auto plugin = visiblePluginAt (*t, deviceIndex);
    if (plugin == nullptr)
        return;

    edit->getUndoManager().beginNewTransaction ("Remove device");
    const auto name = QString::fromStdString (plugin->getName().toStdString());
    plugin->deleteFromParent();

    rebuildTrackNames();
    emit devicesChanged();
    emit tracksChanged();
    setStatus (QString ("Removed %1").arg (name));
}

void AudioEngine::moveDevice (int trackIndex, int fromIndex, int toIndex)
{
    if (edit == nullptr || fromIndex == toIndex)
        return;

    auto audioTracks = te::getAudioTracks (*edit);
    if (trackIndex < 0 || trackIndex >= audioTracks.size())
        return;

    auto* t = audioTracks[trackIndex];
    if (t == nullptr)
        return;

    auto idx = visiblePluginIndices (*t);
    if (fromIndex < 0 || fromIndex >= idx.size())
        return;

    toIndex = juce::jlimit (0, idx.size() - 1, toIndex);
    if (fromIndex == toIndex)
        return;

    auto plugin = t->pluginList[idx[fromIndex]];
    if (plugin == nullptr)
        return;

    edit->getUndoManager().beginNewTransaction ("Reorder devices");

    // Pull it out first, then re-read the positions: removing shifts every
    // index after it.
    plugin->removeFromParent();

    auto after = visiblePluginIndices (*t);
    int realIndex;

    if (after.isEmpty())
        realIndex = 0;
    else if (toIndex <= 0)
        realIndex = after.getFirst();
    else if (toIndex >= after.size())
        realIndex = after.getLast() + 1;
    else
        realIndex = after[toIndex];

    t->pluginList.insertPlugin (plugin, realIndex, nullptr);

    emit devicesChanged();
    emit tracksChanged();
}

// ============================================================================
// Third-party plugin hosting (VST3/AU)
// ============================================================================

juce::File AudioEngine::pluginCacheFile()
{
    auto dir = juce::File::getSpecialLocation (juce::File::userApplicationDataDirectory)
                   .getChildFile ("QtTracktionSpike");
    dir.createDirectory();
    return dir.getChildFile ("PluginCache.xml");
}

void AudioEngine::loadPluginCache()
{
    auto file = pluginCacheFile();
    if (! file.existsAsFile())
        return;

    if (auto xml = juce::parseXML (file))
        engine.getPluginManager().knownPluginList.recreateFromXml (*xml);
}

void AudioEngine::savePluginCache()
{
    if (auto xml = engine.getPluginManager().knownPluginList.createXml())
        xml->writeTo (pluginCacheFile());
}

QString AudioEngine::externalDeviceType (const juce::PluginDescription& desc)
{
    return "external:" + QString::fromStdString (te::createIdentifierString (desc).toStdString());
}

bool AudioEngine::findScannedPlugin (const QString& identifier, juce::PluginDescription& outDesc) const
{
    for (const auto& desc : engine.getPluginManager().knownPluginList.getTypes())
    {
        if (QString::fromStdString (te::createIdentifierString (desc).toStdString()) == identifier)
        {
            outDesc = desc;
            return true;
        }
    }
    return false;
}

int AudioEngine::scannedPluginCount() const
{
    return engine.getPluginManager().knownPluginList.getNumTypes();
}

void AudioEngine::scanForPlugins()
{
    setStatus ("Scanning for plugins...");

    // In-process and blocking. A crashing plugin can crash the scan — the
    // same exposure any bare VST3/AU host has without a dedicated
    // out-of-process scanner subprocess, which is real infrastructure this
    // personal-scale tool doesn't need yet. deadMansPedal is JUCE's own
    // mitigation for the common case (a scan that hangs/crashes on file N
    // just skips file N on the next run, rather than never completing).
    //
    // Scans through the SAME format instances registered on
    // pluginFormatManager (constructor) rather than throwaway local ones —
    // using two different sets here was a real bug: instantiation looks a
    // format up by name in pluginFormatManager, so a plugin scanned with a
    // format that was never registered there would find a description but
    // then fail to ever actually load.
    auto& pm = engine.getPluginManager();
    const auto deadMansPedal = pluginCacheFile().getSiblingFile ("DeadMansPedal.txt");

    for (int i = 0; i < pm.pluginFormatManager.getNumFormats(); ++i)
    {
        auto* format = pm.pluginFormatManager.getFormat (i);
        juce::PluginDirectoryScanner scanner (pm.knownPluginList, *format,
                                              format->getDefaultLocationsToSearch(),
                                              true, deadMansPedal, false);

        juce::String pluginBeingScanned;
        while (scanner.scanNextFile (true, pluginBeingScanned)) { }
    }

    savePluginCache();
    setStatus (QString ("Found %1 plugins").arg (pm.knownPluginList.getNumTypes()));
    emit pluginScanChanged();
}

bool AudioEngine::openPluginEditor (int trackIndex, int deviceIndex)
{
    if (edit == nullptr)
        return false;

    auto audioTracks = te::getAudioTracks (*edit);
    if (trackIndex < 0 || trackIndex >= audioTracks.size())
        return false;

    auto* t = audioTracks[trackIndex];
    if (t == nullptr)
        return false;

    auto plugin = visiblePluginAt (*t, deviceIndex);
    if (plugin == nullptr || plugin->windowState == nullptr)
        return false;

    // showWindowExplicitly() is a no-op (no window appears) when
    // createEditor() has nothing to offer — true for every internal
    // Tracktion device (4OSC, Reverb, ...), which don't have or need a
    // native editor; their controls stay on the QML fader UI. isWindowShowing()
    // afterwards is what tells the caller whether a real window actually opened.
    plugin->windowState->showWindowExplicitly();
    return plugin->windowState->isWindowShowing();
}

QString AudioEngine::pluginDebugInfo (int trackIndex, int deviceIndex) const
{
    if (edit == nullptr)
        return "no edit";

    auto audioTracks = te::getAudioTracks (*edit);
    if (trackIndex < 0 || trackIndex >= audioTracks.size())
        return "bad track index";

    auto* t = audioTracks[trackIndex];
    if (t == nullptr)
        return "null track";

    auto plugin = visiblePluginAt (*t, deviceIndex);
    if (plugin == nullptr)
        return "null plugin";

    auto* external = dynamic_cast<te::ExternalPlugin*> (plugin.get());
    if (external == nullptr)
        return "not an ExternalPlugin (built-in)";

    auto* instance = external->getAudioPluginInstance();

    // A second, independent attempt straight through JUCE's own
    // AudioPluginFormatManager, bypassing every Tracktion-side gate
    // (processing/shouldLoadPlugin/isDisabled/callBlocking) — isolates
    // whether a failure is in JUCE's own hosting or in Tracktion's wrapping.
    const double sr = engine.getDeviceManager().getSampleRate();
    const int bs = engine.getDeviceManager().getBlockSize();
    juce::String rawError;
    auto& fm = engine.getPluginManager().pluginFormatManager;
    auto rawInstance = fm.createPluginInstance (external->desc, sr, bs, rawError);

    // Match logic mirrored from AudioPluginFormatManager::findFormatForDescription:
    // BOTH the format name AND fileMightContainThisPluginType(fileOrIdentifier)
    // have to pass for a registered format to be picked.
    QString formatDump;
    for (int i = 0; i < fm.getNumFormats(); ++i)
    {
        auto* f = fm.getFormat (i);
        formatDump += QString ("[%1: nameMatch=%2 fileMightContain=%3] ")
            .arg (QString::fromStdString (f->getName().toStdString()))
            .arg (f->getName() == external->desc.pluginFormatName ? "true" : "false")
            .arg (f->fileMightContainThisPluginType (external->desc.fileOrIdentifier) ? "true" : "false");
    }

    return QString ("loadError='%1' isInitialisingAsync=%2 instance=%3 numParamsOnInstance=%4 "
                    "| raw: sr=%5 bs=%6 rawInstance=%7 rawError='%8' "
                    "| descFormatName='%9' descFileOrId='%10' numFormats=%11 %12")
        .arg (QString::fromStdString (external->getLoadError().toStdString()))
        .arg (external->isInitialisingAsync() ? "true" : "false")
        .arg (instance != nullptr ? "non-null" : "NULL")
        .arg (instance != nullptr ? instance->getParameters().size() : -1)
        .arg (sr).arg (bs)
        .arg (rawInstance != nullptr ? "non-null" : "NULL")
        .arg (QString::fromStdString (rawError.toStdString()))
        .arg (QString::fromStdString (external->desc.pluginFormatName.toStdString()))
        .arg (QString::fromStdString (external->desc.fileOrIdentifier.toStdString()))
        .arg (fm.getNumFormats())
        .arg (formatDump);
}

void AudioEngine::closePluginEditor (int trackIndex, int deviceIndex)
{
    if (edit == nullptr)
        return;

    auto audioTracks = te::getAudioTracks (*edit);
    if (trackIndex < 0 || trackIndex >= audioTracks.size())
        return;

    auto* t = audioTracks[trackIndex];
    if (t == nullptr)
        return;

    auto plugin = visiblePluginAt (*t, deviceIndex);
    if (plugin != nullptr && plugin->windowState != nullptr)
        plugin->windowState->closeWindowExplicitly();
}

// ============================================================================
// Track / group naming
// ============================================================================

void AudioEngine::setTrackName (int trackIndex, const QString& name)
{
    if (edit == nullptr || name.trimmed().isEmpty())
        return;

    auto audioTracks = te::getAudioTracks (*edit);
    if (trackIndex < 0 || trackIndex >= audioTracks.size())
        return;

    if (auto* t = audioTracks[trackIndex])
    {
        edit->getUndoManager().beginNewTransaction ("Rename track");
        t->setName (name.trimmed().toStdString());
        rebuildTrackNames();
        emit tracksChanged();
    }
}

// ============================================================================
// Track grouping
// ============================================================================

namespace
{
    const juce::Identifier kSpikeGroupId ("spikeGroupId");
    const juce::Identifier kSpikeGroupName ("spikeGroupName");
}

QVariantList AudioEngine::groupMembersOf (int trackIndex) const
{
    QVariantList out;
    if (edit == nullptr)
        return out;

    auto audioTracks = te::getAudioTracks (*edit);
    if (trackIndex < 0 || trackIndex >= audioTracks.size())
        return out;

    auto* t = audioTracks[trackIndex];
    if (t == nullptr)
        return out;

    const auto gid = t->state.getProperty (kSpikeGroupId).toString();
    if (gid.isEmpty())
        return out;

    for (int i = 0; i < audioTracks.size(); ++i)
        if (auto* other = audioTracks[i])
            if (other->state.getProperty (kSpikeGroupId).toString() == gid)
                out.append (i);

    return out;
}

QVariantList AudioEngine::groupTracks (const QVariantList& trackIndices, const QString& name)
{
    if (edit == nullptr || trackIndices.size() < 2)
        return {};

    edit->getUndoManager().beginNewTransaction ("Group tracks");

    // Move first, so the id is written to tracks once they're already
    // contiguous — writing metadata and then moving would work just as well,
    // but this way a mid-move failure can't leave a group tagged out of order.
    QVariantList sel;
    for (const auto& v : trackIndices)
        sel.append (v);

    // moveTracksBy with delta 0 does nothing; instead walk every member to sit
    // right after the topmost one, reusing the same group-preserving mover
    // used for dragging a multi-selection.
    auto audioTracks = te::getAudioTracks (*edit);
    QList<int> idx;
    for (const auto& v : sel)
    {
        const int i = v.toInt();
        if (i >= 0 && i < audioTracks.size())
            idx.append (i);
    }
    if (idx.size() < 2)
        return {};

    std::sort (idx.begin(), idx.end());
    const int anchor = idx.first();
    const int wantSpan = idx.size();

    // Slot each member right after `anchor`, walking left to right so
    // earlier moves don't invalidate later target positions.
    int cursor = anchor;
    for (int k = 1; k < idx.size(); ++k)
    {
        auto tracksNow = te::getAudioTracks (*edit);
        const int from = idx[k];
        const int to = cursor + 1;

        if (from != to)
        {
            if (auto* moving = tracksNow[from])
                if (auto* anchorTrack = tracksNow[juce::jlimit (0, tracksNow.size() - 1, cursor)])
                    edit->moveTrack (moving, te::TrackInsertPoint (*anchorTrack, false));
        }
        ++cursor;
    }

    const auto gid = juce::Uuid().toString();
    auto finalTracks = te::getAudioTracks (*edit);
    QVariantList result;

    for (int i = anchor; i < anchor + wantSpan && i < finalTracks.size(); ++i)
    {
        if (auto* t = finalTracks[i])
        {
            t->state.setProperty (kSpikeGroupId, gid, &edit->getUndoManager());
            const juce::String gname = (name.trimmed().isEmpty() ? QString ("Group")
                                                                  : name.trimmed()).toStdString();
            t->state.setProperty (kSpikeGroupName, gname, &edit->getUndoManager());
            result.append (i);
        }
    }

    rebuildTrackNames();
    emit tracksChanged();
    setStatus (QString ("Grouped %1 tracks").arg (result.size()));
    return result;
}

void AudioEngine::ungroupTracks (const QVariantList& trackIndices)
{
    if (edit == nullptr)
        return;

    auto audioTracks = te::getAudioTracks (*edit);
    edit->getUndoManager().beginNewTransaction ("Ungroup tracks");

    int touched = 0;
    for (const auto& v : trackIndices)
    {
        const int i = v.toInt();
        if (i < 0 || i >= audioTracks.size())
            continue;

        if (auto* t = audioTracks[i])
        {
            t->state.removeProperty (kSpikeGroupId, &edit->getUndoManager());
            t->state.removeProperty (kSpikeGroupName, &edit->getUndoManager());
            ++touched;
        }
    }

    if (touched > 0)
    {
        rebuildTrackNames();
        emit tracksChanged();
        setStatus ("Ungrouped");
    }
}

void AudioEngine::renameGroupAt (int trackIndex, const QString& name)
{
    if (edit == nullptr || name.trimmed().isEmpty())
        return;

    auto members = groupMembersOf (trackIndex);
    if (members.isEmpty())
        return;

    auto audioTracks = te::getAudioTracks (*edit);
    edit->getUndoManager().beginNewTransaction ("Rename group");

    for (const auto& v : members)
    {
        const int i = v.toInt();
        if (i >= 0 && i < audioTracks.size())
            if (auto* t = audioTracks[i])
                t->state.setProperty (kSpikeGroupName, juce::String (name.trimmed().toStdString()),
                                      &edit->getUndoManager());
    }

    emit tracksChanged();
}

// ============================================================================
// Project persistence
// ============================================================================

juce::File AudioEngine::projectsFolder()
{
    auto dir = juce::File::getSpecialLocation (juce::File::userDocumentsDirectory)
                   .getChildFile ("Spike Projects");
    dir.createDirectory();
    return dir;
}

juce::File AudioEngine::projectFileFor (const QString& name) const
{
    // Slashes in a project name would otherwise create subfolders (or escape
    // the projects folder entirely with "../"), neither of which a project
    // name field should be able to do.
    auto safe = name.trimmed();
    safe.replace ("/", "-");
    safe.replace ("\\", "-");
    if (safe.isEmpty())
        safe = "Untitled";

    return projectsFolder().getChildFile (safe.toStdString() + ".tracktionedit");
}

juce::File AudioEngine::exportsFolder()
{
    auto dir = juce::File::getSpecialLocation (juce::File::userDocumentsDirectory)
                   .getChildFile ("Spike Exports");
    dir.createDirectory();
    return dir;
}

QString AudioEngine::defaultExportPath() const
{
    auto safe = projName.trimmed();
    safe.replace ("/", "-");
    safe.replace ("\\", "-");
    if (safe.isEmpty())
        safe = "Untitled";

    return QString::fromStdString (exportsFolder().getChildFile (safe.toStdString() + ".wav")
                                        .getFullPathName().toStdString());
}

bool AudioEngine::saveProject()
{
    if (edit == nullptr)
        return false;

    const auto file = projectFileFor (projName);
    te::EditFileOperations ops (*edit);
    const bool ok = ops.writeToFile (file, false);

    if (ok)
    {
        dirty = false;
        emit projectDirtyChanged();

        // Track it as the one to reopen automatically next launch.
        projectsFolder().getChildFile ("lastProject.txt")
            .replaceWithText (projName.toStdString());

        setStatus (QString ("Saved %1").arg (projName));
    }
    else
    {
        setStatus (QString ("Could not save to %1").arg (file.getFullPathName().toRawUTF8()));
    }

    return ok;
}

bool AudioEngine::saveProjectAs (const QString& name)
{
    const auto trimmed = name.trimmed();
    if (trimmed.isEmpty())
        return false;

    projName = trimmed;
    emit projectNameChanged();
    return saveProject();
}

bool AudioEngine::loadProject (const QString& name)
{
    const auto file = projectFileFor (name);
    if (! file.existsAsFile())
    {
        setStatus (QString ("No project named %1").arg (name));
        return false;
    }

    auto loaded = te::loadEditFromFile (engine, file);
    if (loaded == nullptr)
    {
        setStatus (QString ("Could not open %1").arg (name));
        return false;
    }

    // Same ordering as the destructor and the same reasoning: release the
    // ref-counted clip pointer before the Edit that owns it goes away, or
    // ~Clip() dereferences freed memory.
    lastClip = nullptr;
    attachedContext = nullptr;
    levelClientAttached = false;

    edit = std::move (loaded);

    // The master volume is PART of the saved state, so a file saved during a
    // muted run would otherwise silently override this session's audibility
    // the moment it's opened. Reapplying here means the loaded project always
    // sounds like "this session", never like "whatever it was saved at".
    applyStartupAudibility (sessionAudible, sessionAudibleDb);

    projName = name;
    dirty = false;
    emit projectNameChanged();
    emit projectDirtyChanged();

    rebuildTrackNames();
    emit tracksChanged();
    emit transportChanged();
    emit musicalRegionsChanged();
    emit frameRateChanged();
    setStatus (QString ("Opened %1").arg (name));

    projectsFolder().getChildFile ("lastProject.txt").replaceWithText (name.toStdString());
    return true;
}

QStringList AudioEngine::recentProjects() const
{
    juce::Array<juce::File> files;
    projectsFolder().findChildFiles (files, juce::File::findFiles, false, "*.tracktionedit");

    std::sort (files.begin(), files.end(), [] (const juce::File& a, const juce::File& b)
    {
        return a.getLastModificationTime() > b.getLastModificationTime();
    });

    QStringList out;
    for (auto& f : files)
        out << QString::fromStdString (f.getFileNameWithoutExtension().toStdString());
    return out;
}

bool AudioEngine::loadMostRecentProjectIfAny()
{
    auto marker = projectsFolder().getChildFile ("lastProject.txt");
    if (! marker.existsAsFile())
        return false;

    const auto name = QString::fromStdString (marker.loadFileAsString().toStdString()).trimmed();
    if (name.isEmpty())
        return false;

    return loadProject (name);
}

void AudioEngine::importFileAt (const QUrl& url, int trackIndex, double startSeconds)
{
    if (edit == nullptr)
        return;

    const QString path = url.isLocalFile() ? url.toLocalFile() : url.toString();
    const juce::File file (path.toStdString());

    if (! file.existsAsFile())
    {
        setStatus (QString ("Not a file: %1").arg (path));
        return;
    }

    te::AudioFile audioFile (edit->engine, file);
    if (! audioFile.isValid())
    {
        setStatus (QString ("Unsupported audio file: %1").arg (file.getFileName().toRawUTF8()));
        return;
    }

    edit->getUndoManager().beginNewTransaction ("Import audio");

    // Drop onto an existing track if one was targeted; otherwise make a new one
    // named after the file (so dropping three stems gives three tracks).
    te::AudioTrack* track = nullptr;
    auto audioTracks = te::getAudioTracks (*edit);

    if (trackIndex >= 0 && trackIndex < audioTracks.size())
    {
        track = audioTracks[trackIndex];
    }
    else
    {
        const int n = audioTracks.size();
        edit->ensureNumberOfAudioTracks (n + 1);
        track = te::getAudioTracks (*edit)[n];
        if (track != nullptr)
            track->setName (file.getFileNameWithoutExtension());
    }

    if (track == nullptr)
        return;

    startSeconds = juce::jmax (0.0, startSeconds);
    const auto start = tracktion::TimePosition::fromSeconds (startSeconds);
    const auto len   = tracktion::TimeDuration::fromSeconds (audioFile.getLength());

    auto clip = track->insertWaveClip (file.getFileNameWithoutExtension(), file,
                                       { { start, start + len }, {} },
                                       false);
    if (clip == nullptr)
    {
        setStatus ("Could not insert the clip.");
        return;
    }

    trimClipsUnder (*clip);

    lastClip = clip;
    rebuildTrackNames();
    setStatus (QString ("Imported %1 (%2s)")
                   .arg (file.getFileName().toRawUTF8())
                   .arg (audioFile.getLength(), 0, 'f', 1));
    emit transportChanged();
}

void AudioEngine::togglePlay()
{
    if (edit == nullptr)
        return;

    auto& transport = edit->getTransport();

    if (transport.isPlaying())
    {
        transport.stop (false, false);
        setStatus ("Stopped.");
    }
    else
    {
        // The transport rolls whether or not anything is loaded — an empty
        // timeline still has a playhead, same as any DAW.
        const double len = edit->getLength().inSeconds();

        // Restart from the top if we're sitting at the end of actual content.
        if (len > 0.0 && transport.getPosition().inSeconds() >= len - 0.05)
            transport.setPosition (tracktion::TimePosition());

        // Make sure the playback graph/context actually exists before starting.
        // Without this, play() can be issued against a context that isn't ready
        // yet — playback then either never starts or dies once the initially
        // buffered audio runs out.
        transport.ensureContextAllocated();

        transport.play (false);
        setStatus ("Playing.");
    }

    emit transportChanged();
}

void AudioEngine::seekSeconds (double s)
{
    if (edit != nullptr)
        edit->getTransport().setPosition (tracktion::TimePosition::fromSeconds (s));
}

double AudioEngine::getFileDurationSeconds (const QUrl& url)
{
    auto path = url.toLocalFile();
    auto& fmgr = engine.getAudioFileFormatManager().readFormatManager;
    juce::File f (path.toStdString());
    std::unique_ptr<juce::AudioFormatReader> reader (fmgr.createReaderFor (f));
    if (reader == nullptr)
        return 0.0;
    return static_cast<double> (reader->lengthInSamples) / reader->sampleRate;
}

void AudioEngine::setTrackVolume (int trackIndex, double db)
{
    if (edit == nullptr)
        return;

    auto tracks = te::getAudioTracks (*edit);
    if (trackIndex < 0 || trackIndex >= tracks.size())
        return;

    if (auto* vol = tracks[trackIndex]->getVolumePlugin())
        vol->setVolumeDb ((float) db);
}

void AudioEngine::setTrackPan (int trackIndex, double pan)
{
    if (edit == nullptr)
        return;

    auto tracks = te::getAudioTracks (*edit);
    if (trackIndex < 0 || trackIndex >= tracks.size())
        return;

    if (auto* vol = tracks[trackIndex]->getVolumePlugin())
        vol->setPan ((float) pan);
}

double AudioEngine::rawPositionSeconds() const
{
    return edit == nullptr ? 0.0 : edit->getTransport().getPosition().inSeconds();
}

// Silences output at THREE independent gain stages, so no single failure can
// let sound through: the track's own mute, the track's volume plugin, and the
// Edit's master volume (both the plugin and the master slider position).
void AudioEngine::applyStartupAudibility (bool audible, float dbIfAudible)
{
    sessionAudible = audible;
    sessionAudibleDb = dbIfAudible;

    if (audible) setSafeAudibleLevel (dbIfAudible);
    else         setSilentForTesting();
}

void AudioEngine::setSilentForTesting()
{
    if (edit == nullptr)
        return;

    for (auto* t : te::getAudioTracks (*edit))
    {
        t->setMute (true);                                  // 1. track mute
        if (auto* vol = t->getVolumePlugin())
            vol->setVolumeDb (-100.0f);                     // 2. track fader at -100 dB
    }

    if (auto master = edit->getMasterVolumePlugin())
        master->setVolumeDb (-100.0f);                      // 3a. master fader
    edit->setMasterVolumeSliderPos (0.0f);                  // 3b. master slider to zero

    setStatus ("SILENT TEST MODE — output muted at track + master.");
}

juce::String AudioEngine::deviceReport()
{
    juce::String s;
    auto& dm = engine.getDeviceManager().deviceManager;

    if (auto* dev = dm.getCurrentAudioDevice())
    {
        s << "OPEN DEVICE: '" << dev->getName() << "'"
          << "  rate=" << juce::String (dev->getCurrentSampleRate(), 0)
          << "  bufSize=" << dev->getCurrentBufferSizeSamples()
          << "  outChans=" << dev->getActiveOutputChannels().countNumberOfSetBits()
          << "  isOpen=" << (int) dev->isOpen()
          << "  isPlaying=" << (int) dev->isPlaying() << "\n";
    }
    else
    {
        s << "OPEN DEVICE: <none>\n";
    }

    s << "AVAILABLE OUTPUTS:\n";
    for (auto* type : dm.getAvailableDeviceTypes())
    {
        type->scanForDevices();
        for (auto& name : type->getDeviceNames (false)) // false = outputs
            s << "   [" << type->getTypeName() << "] " << name << "\n";
    }

    s << "TRACKTION WAVE OUTS:\n";
    for (auto* w : engine.getDeviceManager().getWaveOutputDevices())
        if (w != nullptr)
            s << "   '" << w->getName() << "' enabled=" << (int) w->isEnabled() << "\n";

    return s;
}

juce::String AudioEngine::readinessReport()
{
    if (lastClip == nullptr)
        return "no clip";

    auto playbackFile = lastClip->getPlaybackFile();
    auto& gen = engine.getAudioFileManager().proxyGenerator;
    const juce::File original { kTestAudio };

    juce::String s;
    s << "playbackFile='" << playbackFile.getFile().getFileName() << "'"
      << " isOriginal=" << (int) (playbackFile.getFile() == original)
      << " pfValid=" << (int) playbackFile.isValid()
      << " pfLen=" << juce::String (playbackFile.getLength(), 2)
      << " pfRate=" << juce::String (playbackFile.getSampleRate(), 0)
      << " proxyBeingGenerated=" << (int) gen.isProxyBeingGenerated (playbackFile)
      << " canUseProxy=" << (int) lastClip->canUseProxy()
      << " timestretchProxy=" << (int) lastClip->usesTimeStretchedProxy();

    return s;
}

void AudioEngine::setSafeAudibleLevel (float masterDb)
{
    if (edit == nullptr)
        return;

    for (auto* t : te::getAudioTracks (*edit))
    {
        t->setMute (false);
        if (auto* vol = t->getVolumePlugin())
            vol->setVolumeDb (0.0f);
    }

    if (auto master = edit->getMasterVolumePlugin())
        master->setVolumeDb (masterDb);

    setStatus (QString ("Audible, master attenuated to %1 dB.").arg (masterDb, 0, 'f', 0));
}

juce::String AudioEngine::silenceReport() const
{
    if (edit == nullptr)
        return "no edit";

    juce::String s;
    for (auto* t : te::getAudioTracks (*edit))
    {
        s << "trackMuted=" << (int) t->isMuted (true);
        if (auto* vol = t->getVolumePlugin())
            s << " trackDb=" << juce::String (vol->getVolumeDb(), 1);
    }
    if (auto master = edit->getMasterVolumePlugin())
        s << " masterDb=" << juce::String (master->getVolumeDb(), 1);

    return s;
}

int AudioEngine::deviceCallbackBlocks() const { return deviceCounter.blocks.load(); }

void AudioEngine::attachDeviceProbe()
{
    // Opt-in only, and it must stay that way. Registering this on every launch
    // put a callback that never writes to the output buffer into the device
    // chain; JUCE hands the first callback the real output buffer and expects
    // it to be filled, so an uninitialised buffer went out at full scale.
    engine.getDeviceManager().deviceManager.addAudioCallback (&deviceCounter);
}

juce::String AudioEngine::debugState() const
{
    if (edit == nullptr)
        return "no edit";

    auto& t = edit->getTransport();
    juce::String s;
    s << "pos=" << juce::String (t.getPosition().inSeconds(), 3)
      << " editLen=" << juce::String (edit->getLength().inSeconds(), 3)
      << " playing=" << (int) t.isPlaying()
      << " ctxActive=" << (int) t.isPlayContextActive()
      << " looping=" << (int) t.looping.get();
    s << " levelDb=" << juce::String (lastLevelDb, 1);
    s << " devBlocks=" << deviceCounter.blocks.load();

    if (auto* track = te::getAudioTracks (*edit)[0])
    {
        s << " clips=" << track->getClips().size();
        if (auto* c = track->getClips()[0])
            s << " clipStart=" << juce::String (c->getPosition().getStart().inSeconds(), 3)
              << " clipEnd=" << juce::String (c->getPosition().getEnd().inSeconds(), 3);
    }

    if (auto* dev = edit->engine.getDeviceManager().getDefaultWaveOutDevice())
        s << " outDev='" << dev->getName() << "' enabled=" << (int) dev->isEnabled();

    return s;
}

int AudioEngine::fileToken (const juce::File& f) const
{
    const auto path = QString::fromStdString (f.getFullPathName().toStdString());

    if (auto it = fileTokens.constFind (path); it != fileTokens.constEnd())
        return it.value();

    const int token = tokenFiles.size();
    tokenFiles.append (f);
    fileTokens.insert (path, token);
    return token;
}

std::unique_ptr<juce::AudioFormatReader> AudioEngine::openReaderFor (const juce::File& f) const
{
    auto& fmgr = engine.getAudioFileFormatManager().readFormatManager;
    return std::unique_ptr<juce::AudioFormatReader> (fmgr.createReaderFor (f));
}

juce::File AudioEngine::fileForToken (int token) const
{
    if (token < 0 || token >= tokenFiles.size())
        return {};

    return tokenFiles[token];
}

QVariantList AudioEngine::tracks() const
{
    QVariantList out;
    if (edit == nullptr)
        return out;

    for (auto* t : te::getAudioTracks (*edit))
    {
        if (t == nullptr)
            continue;

        QVariantMap track;
        track["name"] = QString::fromStdString (t->getName().toStdString());
        track["kind"] = trackKind (*t);
        track["instrument"] = instrumentNameOf (*t);

        const auto gid = t->state.getProperty (kSpikeGroupId).toString();
        track["groupId"] = gid.isEmpty() ? QString() : QString::fromStdString (gid.toStdString());
        track["groupName"] = QString::fromStdString (
            t->state.getProperty (kSpikeGroupName).toString().toStdString());

        QVariantList clips;

        if (isMovieTrack (*t))
        {
            // Not a real Tracktion clip — see importVideoFile for why. At
            // most one, always addressed as clipIndex 0, same (track,clip)
            // convention every other clip API already uses.
            auto node = movieClipNode (*t);

            if (node.isValid())
            {
                const double start  = (double) node.getProperty (kMovieStart, 0.0);
                const double length = (double) node.getProperty (kMovieLength, 0.0);
                const auto linkId   = node.getProperty (kSpikeLinkId).toString();

                QVariantMap clip;
                clip["name"]  = QString::fromStdString (node.getProperty (kMovieName).toString().toStdString());
                clip["start"] = start;
                clip["end"]   = start + length;
                clip["midi"]  = false;
                clip["notes"] = QVariantList();
                clip["kind"]  = "movie";
                clip["linkId"] = linkId.isEmpty() ? QString() : QString::fromStdString (linkId.toStdString());
                clip["fileToken"] = fileToken (juce::File (node.getProperty (kMovieFile).toString()));
                clips.append (clip);
            }
        }
        else
        {
            for (auto* c : t->getClips())
            {
                if (c == nullptr)
                    continue;

                QVariantMap clip;
                clip["name"]  = QString::fromStdString (c->getName().toStdString());
                clip["start"] = c->getPosition().getStart().inSeconds();
                clip["end"]   = c->getPosition().getEnd().inSeconds();

                const auto linkId = c->state.getProperty (kSpikeLinkId).toString();
                clip["linkId"] = linkId.isEmpty() ? QString() : QString::fromStdString (linkId.toStdString());

                // MIDI clips carry their notes, converted to edit seconds so the
                // timeline can draw them with the same seconds->pixels mapping it
                // uses for everything else.
                if (auto* mc = dynamic_cast<te::MidiClip*> (c))
                {
                    clip["midi"] = true;
                    clip["kind"] = "midi";

                    QVariantList notes;
                    int lowest = 127, highest = 0;

                    for (auto* note : mc->getSequence().getNotes())
                    {
                        if (note == nullptr)
                            continue;

                        QVariantMap n;
                        n["pitch"]    = note->getNoteNumber();
                        n["start"]    = mc->getTimeOfContentBeat (note->getStartBeat()).inSeconds();
                        n["end"]      = mc->getTimeOfContentBeat (note->getEndBeat()).inSeconds();
                        n["velocity"] = note->getVelocity();
                        notes.append (n);

                        lowest  = juce::jmin (lowest, note->getNoteNumber());
                        highest = juce::jmax (highest, note->getNoteNumber());
                    }

                    clip["notes"] = notes;
                    // The drawn pitch window. Anchored to two octaves (C3..C5) and
                    // only widened to fit notes outside it — a window that tracked
                    // the notes exactly would rescale every time one was added, so
                    // existing notes would jump around under the pointer.
                    clip["lowPitch"]  = notes.isEmpty() ? 48 : juce::jmin (48, lowest);
                    clip["highPitch"] = notes.isEmpty() ? 72 : juce::jmax (72, highest);
                }
                else
                {
                    clip["midi"] = false;
                    clip["kind"] = "wave";
                    clip["notes"] = QVariantList();

                    // Enough for the waveform image provider to find and slice the
                    // right part of the file: a token standing in for the path (so
                    // the provider's request id never carries a raw path), and how
                    // far into that file this clip's audible material begins.
                    if (auto* wave = dynamic_cast<te::WaveAudioClip*> (c))
                    {
                        clip["fileToken"]    = fileToken (wave->getOriginalFile());
                        clip["sourceOffset"] = wave->getPosition().getOffset().inSeconds();
                    }
                    else
                    {
                        clip["fileToken"] = -1;
                    }
                }

                clips.append (clip);
            }
        }

        track["clips"] = clips;

        out.append (track);
    }

    return out;
}

double AudioEngine::editLengthSeconds() const
{
    return edit == nullptr ? 0.0 : edit->getLength().inSeconds();
}

double AudioEngine::bpm() const
{
    if (edit == nullptr)
        return 120.0;

    if (auto* t = edit->tempoSequence.getTempo (0))
        return t->getBpm();

    return 120.0;
}

void AudioEngine::setBpm (double newBpm)
{
    if (edit == nullptr)
        return;

    newBpm = juce::jlimit (20.0, 300.0, newBpm);

    if (auto* t = edit->tempoSequence.getTempo (0))
    {
        if (std::abs (t->getBpm() - newBpm) < 0.001)
            return;

        t->setBpm (newBpm);
        emit tempoChanged();
    }
}

QString AudioEngine::barsBeats() const
{
    if (edit == nullptr)
        return "1|1|000";

    const auto pos = edit->getTransport().getPosition();
    const auto bb = edit->tempoSequence.toBarsAndBeats (pos);

    // Bars and beats are 1-based on screen, like every DAW.
    const double beatsInBar = bb.beats.inBeats();
    const int whole = (int) beatsInBar;
    const int ticks = (int) ((beatsInBar - whole) * 1000.0);

    return QString("%1|%2|%3")
        .arg (bb.bars + 1)
        .arg (whole + 1)
        .arg (ticks, 3, 10, QChar('0'));
}

QString AudioEngine::timecode() const
{
    const double s = rawPositionSeconds();
    const int mins = (int) (s / 60.0);
    const int secs = (int) s % 60;
    const int ms   = (int) ((s - std::floor (s)) * 1000.0);
    return QString("%1:%2.%3")
        .arg (mins, 2, 10, QChar('0'))
        .arg (secs, 2, 10, QChar('0'))
        .arg (ms,   3, 10, QChar('0'));
}

QStringList AudioEngine::outputDevices() const
{
    QStringList out;
    auto& dm = const_cast<AudioEngine*> (this)->engine.getDeviceManager().deviceManager;

    for (auto* type : dm.getAvailableDeviceTypes())
    {
        type->scanForDevices();
        for (auto& name : type->getDeviceNames (false))   // false = outputs
            out << QString::fromStdString (name.toStdString());
    }

    out.removeDuplicates();
    return out;
}

QString AudioEngine::currentOutputDevice() const
{
    auto& dm = const_cast<AudioEngine*> (this)->engine.getDeviceManager().deviceManager;
    if (auto* dev = dm.getCurrentAudioDevice())
        return QString::fromStdString (dev->getName().toStdString());
    return "<none>";
}

QStringList AudioEngine::inputDevices() const
{
    QStringList out;
    out << "";   // "None" — the default, see setInputDevice()

    auto& dm = const_cast<AudioEngine*> (this)->engine.getDeviceManager().deviceManager;
    for (auto* type : dm.getAvailableDeviceTypes())
    {
        type->scanForDevices();
        for (auto& name : type->getDeviceNames (true))    // true = inputs
            out << QString::fromStdString (name.toStdString());
    }

    out.removeDuplicates();
    return out;
}

QString AudioEngine::currentInputDevice() const
{
    auto& dm = const_cast<AudioEngine*> (this)->engine.getDeviceManager().deviceManager;
    return QString::fromStdString (dm.getAudioDeviceSetup().inputDeviceName.toStdString());
}

void AudioEngine::setInputDevice (const QString& name)
{
    auto& tdm = engine.getDeviceManager();
    auto& dm = tdm.deviceManager;

    auto setup = dm.getAudioDeviceSetup();
    setup.inputDeviceName = juce::String (name.toStdString());
    setup.useDefaultInputChannels = name.isEmpty() ? false : true;
    if (name.isEmpty())
        setup.inputChannels.clear();

    const auto error = dm.setAudioDeviceSetup (setup, true);

    if (error.isNotEmpty())
        setStatus (QString ("Could not open input %1: %2").arg (name, error.toRawUTF8()));
    else
        setStatus (name.isEmpty() ? "Input: none" : QString ("Input: %1").arg (name));

    tdm.rescanWaveDeviceList();
    emit deviceChanged();
}

QString AudioEngine::deviceSummary() const
{
    auto& dm = const_cast<AudioEngine*> (this)->engine.getDeviceManager().deviceManager;
    auto* dev = dm.getCurrentAudioDevice();
    if (dev == nullptr)
        return "no device open";

    return QString ("%1 Hz · %2 samples · %3 out ch")
        .arg (dev->getCurrentSampleRate(), 0, 'f', 0)
        .arg (dev->getCurrentBufferSizeSamples())
        .arg (dev->getActiveOutputChannels().countNumberOfSetBits());
}

void AudioEngine::setOutputDevice (const QString& name)
{
    auto& tdm = engine.getDeviceManager();
    auto& dm = tdm.deviceManager;

    auto setup = dm.getAudioDeviceSetup();
    setup.outputDeviceName = juce::String (name.toStdString());
    // Let the driver pick its own defaults for the new device rather than
    // forcing the previous device's rate/buffer onto it.
    setup.useDefaultOutputChannels = true;

    const auto error = dm.setAudioDeviceSetup (setup, true);

    if (error.isNotEmpty())
    {
        setStatus (QString ("Could not open %1: %2").arg (name, error.toRawUTF8()));
    }
    else
    {
        // Tracktion caches its own wave-device list on top of JUCE's, so it has
        // to be told the hardware changed or it keeps routing to the old one.
        tdm.rescanWaveDeviceList();
        ensureStereoOutput();
        setStatus (QString ("Output: %1").arg (name));
    }

    emit deviceChanged();
}

void AudioEngine::undo()
{
    if (edit == nullptr) return;
    edit->undo();
    rebuildTrackNames();
    emit tracksChanged();
    emit transportChanged();
    setStatus ("Undo");
}

void AudioEngine::redo()
{
    if (edit == nullptr) return;
    edit->redo();
    rebuildTrackNames();
    emit tracksChanged();
    emit transportChanged();
    setStatus ("Redo");
}

void AudioEngine::ensureStereoOutput()
{
    auto& tdm = engine.getDeviceManager();

    // Tracktion can present the hardware's output channels either as one stereo
    // device ("Output 1 + 2") or as separate mono devices ("Output 1",
    // "Output 2"). When it lands on the mono split, a track routed to the
    // default output only reaches the LEFT channel — or nothing at all if the
    // device is currently 1-channel. Pair them back up and enable the result.
    for (auto* w : tdm.getWaveOutputDevices())
    {
        if (w == nullptr)
            continue;

        if (! w->isStereoPair())
            w->setStereoPair (true);

        w->setEnabled (true);
    }

    tdm.rescanWaveDeviceList();

    if (auto* def = tdm.getDefaultWaveOutDevice())
        qInfo ("spike: default out '%s' stereo=%d enabled=%d",
               def->getName().toRawUTF8(), (int) def->isStereoPair(), (int) def->isEnabled());
}

void AudioEngine::refreshDevices()
{
    ensureStereoOutput();
    emit deviceChanged();
}

bool AudioEngine::clickEnabled() const
{
    return edit != nullptr && edit->clickTrackEnabled.get();
}

void AudioEngine::setClickEnabled (bool on)
{
    if (edit == nullptr || edit->clickTrackEnabled.get() == on)
        return;

    edit->clickTrackEnabled = on;
    emit clickChanged();
    setStatus (on ? "Click on" : "Click off");
}

void AudioEngine::addAudioTrack()
{
    if (edit == nullptr)
        return;

    edit->getUndoManager().beginNewTransaction ("Add track");

    const int n = te::getAudioTracks (*edit).size();
    edit->ensureNumberOfAudioTracks (n + 1);

    if (auto* t = te::getAudioTracks (*edit)[n])
        t->setName ("Track " + juce::String (n + 1));

    rebuildTrackNames();
    setStatus (QString ("Added track %1").arg (n + 1));
}

void AudioEngine::rebuildTrackNames()
{
    names.clear();

    // Every audio track, not just ones holding a clip — an empty track is still
    // a track, and the UI needs to show it the moment it's added.
    if (edit != nullptr)
        for (auto* t : te::getAudioTracks (*edit))
            names << QString::fromStdString (t->getName().toStdString());

    emit tracksChanged();
}

void AudioEngine::setStatus (const QString& s)
{
    statusText = s;
    emit statusChanged();
}
