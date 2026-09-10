#pragma once

#include <QHash>
#include <QObject>
#include <QString>
#include <QStringList>
#include <QTimer>
#include <QUrl>
#include <QVariantList>
#include <QVariantMap>

#include <tracktion_engine/tracktion_engine.h>

namespace te = tracktion::engine;

// The bridge: a QObject on the Qt side that owns a Tracktion (JUCE) engine on
// the other. It also inherits juce::Timer purely as an instrument — if
// timerCallback() never fires, JUCE's message loop is dead under Qt's event
// loop, which is the single risk this spike exists to measure.
class AudioEngine : public QObject,
                    private juce::Timer
{
    Q_OBJECT
    Q_PROPERTY (int juceTicks READ juceTicks NOTIFY juceTicksChanged)
    Q_PROPERTY (bool playing READ playing NOTIFY transportChanged)
    Q_PROPERTY (double positionFraction READ positionFraction NOTIFY transportChanged)
    Q_PROPERTY (QString status READ status NOTIFY statusChanged)
    Q_PROPERTY (QStringList trackNames READ trackNames NOTIFY tracksChanged)
    // Full track model incl. clips, so the timeline can actually draw them.
    Q_PROPERTY (QVariantList tracks READ tracks NOTIFY tracksChanged)
    // Absolute transport position + content length, in seconds. The timeline
    // maps seconds->pixels itself; a fraction-of-length is useless when the
    // edit is empty (length 0 => the playhead could never move).
    Q_PROPERTY (double positionSeconds READ rawPositionSeconds NOTIFY transportChanged)
    Q_PROPERTY (double editLengthSeconds READ editLengthSeconds NOTIFY tracksChanged)
    // Real output level straight from Tracktion's master level measurer, in dB.
    // Proves whether audio is actually being produced, independent of speakers.
    Q_PROPERTY (double outputLevelDb READ outputLevelDb NOTIFY transportChanged)
    // ---- basic DAW transport info ----
    Q_PROPERTY (double bpm READ bpm WRITE setBpm NOTIFY tempoChanged)
    Q_PROPERTY (QString barsBeats READ barsBeats NOTIFY transportChanged)
    Q_PROPERTY (QString timecode READ timecode NOTIFY transportChanged)
    Q_PROPERTY (bool clickEnabled READ clickEnabled WRITE setClickEnabled NOTIFY clickChanged)
    // ---- musical regions (BPM on/off per section of the timeline) ----
    Q_PROPERTY (double frameRate READ frameRate WRITE setFrameRate NOTIFY frameRateChanged)
    Q_PROPERTY (QVariantList musicalRegions READ musicalRegions NOTIFY musicalRegionsChanged)
    // True while the audio device is actually producing callbacks. Transport
    // controls key off this, so play can't be pressed at a moment when the
    // device isn't running — most usefully right after switching output device.
    Q_PROPERTY (bool engineReady READ engineReady NOTIFY engineReadyChanged)
    // When false, a clip placed on a track cuts away whatever it lands on:
    // the thing you just put down has priority. When true (the default) clips
    // simply layer, which is what Tracktion does natively.
    Q_PROPERTY (bool allowOverlappingClips READ allowOverlappingClips
                    WRITE setAllowOverlappingClips NOTIFY overlapPolicyChanged)
    // ---- export/bounce ----
    Q_PROPERTY (int exportBitDepth READ exportBitDepth WRITE setExportBitDepth NOTIFY exportSettingsChanged)
    Q_PROPERTY (bool exportNormalizeToCeiling READ exportNormalizeToCeiling
                    WRITE setExportNormalizeToCeiling NOTIFY exportSettingsChanged)
    Q_PROPERTY (double exportCeilingDb READ exportCeilingDb WRITE setExportCeilingDb NOTIFY exportSettingsChanged)
    // In-memory for now — becomes the save/load filename and window title once
    // persistence exists. Real today in that it already drives the window
    // title, not a decorative placeholder.
    Q_PROPERTY (QString projectName READ projectName WRITE setProjectName NOTIFY projectNameChanged)
    // ---- audio device settings ----
    Q_PROPERTY (QStringList outputDevices READ outputDevices NOTIFY deviceChanged)
    Q_PROPERTY (QString currentOutputDevice READ currentOutputDevice NOTIFY deviceChanged)
    Q_PROPERTY (QString deviceSummary READ deviceSummary NOTIFY deviceChanged)
    Q_PROPERTY (QStringList inputDevices READ inputDevices NOTIFY deviceChanged)
    Q_PROPERTY (QString currentInputDevice READ currentInputDevice NOTIFY deviceChanged)

public:
    explicit AudioEngine (QObject* parent = nullptr);
    ~AudioEngine() override;

    int juceTicks() const { return ticks; }
    bool playing() const;
    double positionFraction() const;
    QString status() const { return statusText; }
    QStringList trackNames() const { return names; }
    QVariantList tracks() const;
    double editLengthSeconds() const;
    double outputLevelDb() const { return lastLevelDb; }

    double bpm() const;
    void setBpm (double newBpm);
    QString barsBeats() const;
    QString timecode() const;
    bool clickEnabled() const;
    // Frames per second for timecode display in non-musical stretches of the
    // ruler (HH:MM:SS:FF). Stored on the edit itself so it round-trips through
    // save/load like everything else here — defaults to 30 for a project that
    // never set it.
    double frameRate() const;
    void setFrameRate (double fps);
    // Merged, sorted [{start,end}, ...] in seconds. A project with NO region
    // node at all (saved before this feature existed) returns an empty list
    // here too, but isMusical() treats that absence differently — see below.
    QVariantList musicalRegions() const;
    // Marks (musical=true) or clears (musical=false) [startSeconds,endSeconds)
    // as a musical section. Marking merges with any adjacent/overlapping
    // region already there; clearing can split one region into two. Creates
    // the region-list node on first use if a legacy project doesn't have one.
    Q_INVOKABLE void setMusicalRegion (double startSeconds, double endSeconds, bool musical);
    // Whether `seconds` falls inside a musical region. Two different defaults
    // by design: a project with NO region-list node at all (legacy — saved
    // before this feature existed) reads as fully musical, so nothing already
    // built silently changes appearance on load. A project WITH the node
    // (even empty) has opted into "visual by default" — only listed regions
    // count as musical. The constructor creates this node empty on every
    // brand-new edit specifically to get that second default.
    Q_INVOKABLE bool isMusical (double seconds) const;
    bool engineReady() const { return deviceStreaming; }
    QStringList outputDevices() const;
    QString currentOutputDevice() const;
    QString deviceSummary() const;
    QStringList inputDevices() const;
    QString currentInputDevice() const;
    Q_INVOKABLE void setOutputDevice (const QString& name);
    // "" selects no input at all — important on Bluetooth, where opening the
    // mic drops the headphones into 16kHz mono HFP mode and kills playback.
    Q_INVOKABLE void setInputDevice (const QString& name);
    Q_INVOKABLE void refreshDevices();
    Q_INVOKABLE void undo();
    Q_INVOKABLE void redo();
    void setClickEnabled (bool on);

    Q_INVOKABLE void addAudioTrack();
    // A MIDI track is an audio track with one instrument at the head of its
    // plugin chain. Tracktion has no separate track class for this — what makes
    // it a MIDI track is the synth and how we draw it.
    Q_INVOKABLE void addMidiTrack();
    // Empty MIDI clip on a MIDI track.
    Q_INVOKABLE void addMidiClip (int trackIndex, double startSeconds, double lengthSeconds);
    // Notes are addressed in edit seconds and MIDI pitch, so the UI never has
    // to think in beats.
    Q_INVOKABLE void addNote (int trackIndex, int clipIndex, int pitch,
                              double startSeconds, double lengthSeconds, int velocity = 100);
    Q_INVOKABLE void removeNote (int trackIndex, int clipIndex, int noteIndex);
    // Drag a note: pitch and/or start time. Length/velocity untouched, and the
    // note's identity/index is preserved (mutates the existing MidiNote rather
    // than remove+re-add, so it stays the same note across an undo step and
    // doesn't shuffle other notes' indices).
    Q_INVOKABLE void moveNote (int trackIndex, int clipIndex, int noteIndex,
                               int newPitch, double newStartSeconds);
    // Drag a note's right edge: newEndSeconds is absolute, matching
    // resizeClip's own convention. Start/pitch/velocity untouched. No left-edge
    // resize — dragging a MIDI note's start is a move, not a trim; there's no
    // "source material" on the other side of the edge the way an audio clip has.
    Q_INVOKABLE void resizeNote (int trackIndex, int clipIndex, int noteIndex, double newEndSeconds);
    // Velocity lane: a direct 1-127 set, no relative drag math needed since
    // the lane already shows/computes the absolute target value.
    Q_INVOKABLE void setNoteVelocity (int trackIndex, int clipIndex, int noteIndex, int velocity);

    // ---- movie/video reference tracks ----
    // Imports a video as a REFERENCE, not something this app edits: this DAW
    // never cuts/trims/re-arranges picture (that stays in DaVinci Resolve) —
    // it just needs to show it and let the audio be scored/mixed alongside.
    // Tracktion Engine has no video decode of its own (TrackItem::Type::video
    // is explicitly unimplemented upstream), so:
    //  - the movie track is a real, empty te::AudioTrack tagged
    //    spikeKind="movie", giving it track-level reorder/delete/rename for
    //    free; its one clip is custom ValueTree metadata (file path, start,
    //    length), never a real Tracktion Clip.
    //  - the video's audio is demuxed once via ffmpeg into a cached WAV and
    //    imported through the ALREADY-EXISTING importFileAt() as a completely
    //    normal wave clip on a second, real audio track — that's why the
    //    linked audio gets full mixing/effects/trim/waveform support for free.
    // Async (ffmpeg runs as a QProcess): returns immediately, `status`
    // reports progress, `tracksChanged` fires once the tracks actually exist.
    // trackIndex<0 (like importFileAt) means "make new tracks".
    Q_INVOKABLE void importVideoFile (const QUrl& url, int trackIndex = -1, double startSeconds = 0.0);
    // A movie track holds at most one clip (index 0) in this version — no
    // trim/resize/duplicate, so unlike a real clip it only ever needs a start
    // position, not a length or trim limits.
    Q_INVOKABLE void moveMovieClip (int trackIndex, double newStartSeconds);
    // A real file:// QUrl for the viewport's MediaPlayer.source — built here
    // with QUrl::fromLocalFile rather than in QML, so nothing has to manually
    // string-concatenate a URL (a path with a space in it is exactly the kind
    // of thing that already went wrong once this session, in the waveform
    // image provider's id string). Invalid/empty if trackIndex isn't a movie
    // track or has no clip yet.
    Q_INVOKABLE QUrl movieFileUrl (int trackIndex) const;

    // ---- clip linking (movie <-> its demuxed audio, by default) ----
    // Tags both clips with a shared id, mirroring the existing track-grouping
    // API (groupTracks/ungroupTracks/groupMembersOf) one level down at clip
    // scope. Addressed uniformly as (track,clip) pairs — a movie track's one
    // clip is always clipIndex 0, same convention tracks() already uses.
    Q_INVOKABLE void linkClips (int trackA, int clipA, int trackB, int clipB);
    Q_INVOKABLE void unlinkClips (int trackIndex, int clipIndex);
    // [partnerTrack, partnerClip], or an empty list if unlinked.
    Q_INVOKABLE QVariantList linkedPartnerOf (int trackIndex, int clipIndex) const;

    // ---- device chain (the bottom panel) ----
    // The visible chain: the plugins on a track MINUS the volume/meter pair
    // Tracktion puts on every track, which are the fader, not devices.
    Q_INVOKABLE QVariantList trackDevices (int trackIndex) const;
    // Parameters of one device, normalised 0..1 plus the formatted text the
    // plugin itself would show.
    Q_INVOKABLE QVariantList deviceParameters (int trackIndex, int deviceIndex) const;
    Q_INVOKABLE void setDeviceParameter (int trackIndex, int deviceIndex,
                                         int paramIndex, double normalised);
    // What can be added, split into instruments and effects.
    Q_INVOKABLE QVariantList availableDevices() const;
    // slot is a position in the VISIBLE chain: 0 = front, count = end.
    Q_INVOKABLE void addDevice (int trackIndex, const QString& type, int slot);
    Q_INVOKABLE void removeDevice (int trackIndex, int deviceIndex);
    Q_INVOKABLE void moveDevice (int trackIndex, int fromIndex, int toIndex);

    // ---- third-party plugin hosting (VST3/AU) ----
    // Scanning is in-process and blocking (a personal-DAW-scale plugin folder
    // scans in a few seconds; out-of-process scanning is the "safe against a
    // crashing plugin" answer but is real infrastructure this doesn't need
    // yet). Results merge into a persistent cache on disk (pluginCacheFile())
    // via KnownPluginList's own XML round trip, so a normal launch never
    // rescans — only an explicit call does.
    Q_PROPERTY (int scannedPluginCount READ scannedPluginCount NOTIFY pluginScanChanged)
    int scannedPluginCount() const;
    Q_INVOKABLE void scanForPlugins();
    // Opens the plugin's OWN native editor UI in its own real OS window (a
    // juce::DocumentWindow via Tracktion's existing PluginWindowState, which
    // already runs its own message loop under this app's JUCE pump) — not
    // embedded in the Qt window. Internal Tracktion devices (4OSC, Reverb,
    // etc.) have no such editor; their parameters stay on the QML fader UI,
    // which keeps working for external plugins too, as a fallback. Returns
    // false if the device at that index isn't an external plugin, doesn't
    // have an editor, or isn't loaded yet.
    Q_INVOKABLE bool openPluginEditor (int trackIndex, int deviceIndex);
    Q_INVOKABLE void closePluginEditor (int trackIndex, int deviceIndex);
    // Diagnostic: load error text, async-init state, and whether the wrapped
    // juce::AudioPluginInstance actually exists yet. Not used by the normal
    // UI — for tracking down "why does this specific plugin show 0 params".
    Q_INVOKABLE QString pluginDebugInfo (int trackIndex, int deviceIndex) const;

    // ---- track / group naming ----
    Q_INVOKABLE void setTrackName (int trackIndex, const QString& name);

    // ---- track grouping ----
    // A group is metadata, not a Tracktion track type: member tracks are
    // tagged with a shared id on their own ValueTree (so it survives save/
    // load once that exists) and moved to sit contiguously so the visual
    // bracket in the header column has something contiguous to span.
    // Returns the members' track indices after the reorder.
    Q_INVOKABLE QVariantList groupTracks (const QVariantList& trackIndices, const QString& name);
    Q_INVOKABLE void ungroupTracks (const QVariantList& trackIndices);
    Q_INVOKABLE void renameGroupAt (int trackIndex, const QString& name);
    // Every track index currently sharing a group with this one (including
    // itself), so the UI can select/drag/rename the whole group from any
    // member.
    Q_INVOKABLE QVariantList groupMembersOf (int trackIndex) const;

signals:
    void devicesChanged();

public:
    Q_INVOKABLE void loadTestAudio();
    // Drag-and-drop import: each dropped file lands on its own new track.
    Q_INVOKABLE void importFile (const QUrl& url);
    // trackIndex < 0 means "make a new track". startSeconds places the clip.
    Q_INVOKABLE void importFileAt (const QUrl& url, int trackIndex, double startSeconds);
    // Move an existing clip in time and/or to another track.
    Q_INVOKABLE void moveClip (int fromTrack, int clipIndex, int toTrack, double newStartSeconds);
    // Move a whole set of clips by the same amount, keeping their relative
    // positions. Returns the moved clips' new [track, clip, ...] pairs.
    Q_INVOKABLE QVariantList moveClipsBy (const QVariantList& trackClipPairs,
                                          double deltaSeconds, int trackDelta);
    // The clips a time range covers, as [track, clip, ...] pairs.
    Q_INVOKABLE QVariantList clipsInRange (int trackFrom, int trackTo,
                                           double startSeconds, double endSeconds) const;
    // Option-drag: copy rather than move.
    Q_INVOKABLE void duplicateClip (int fromTrack, int clipIndex, int toTrack, double newStartSeconds);
    // Selection-driven delete. Pairs are [trackIndex, clipIndex, ...] and are
    // applied back-to-front so earlier deletions don't invalidate later indices.
    Q_INVOKABLE void deleteClips (const QVariantList& trackClipPairs);
    // Reorder tracks (drag a track header).
    Q_INVOKABLE void moveTrack (int fromIndex, int toIndex);
    // Drag one header of a multi-track selection and the whole selection moves
    // by the same amount, keeping its internal order. Returns the tracks' new
    // indices so the selection can follow them.
    Q_INVOKABLE QVariantList moveTracksBy (const QVariantList& trackIndices, int delta);
    // Delete whole tracks, clips and all. Indices are applied back-to-front.
    Q_INVOKABLE void deleteTracks (const QVariantList& trackIndices);

    // ---- trimming ----
    // Drag either edge of a clip. The audio underneath stays where it is in
    // time: moving the left edge changes what part of the file you hear, it
    // doesn't slide the material along.
    Q_INVOKABLE void resizeClip (int trackIndex, int clipIndex,
                                 double newStartSeconds, double newEndSeconds);
    // How far each edge of a clip can travel before it runs out of source
    // material. Returns { minStart, maxEnd } in seconds, for live clamping
    // while dragging. maxEnd is -1 when the clip can grow indefinitely.
    Q_INVOKABLE QVariantMap clipTrimLimits (int trackIndex, int clipIndex) const;
    // The same, for a whole set: how far the shared start/end deltas can travel
    // before ANY member runs out of source material or gets too short.
    Q_INVOKABLE QVariantMap clipSetTrimLimits (const QVariantList& trackClipPairs) const;
    // Trim every clip in the set by the same amount on each edge.
    Q_INVOKABLE void resizeClipsBy (const QVariantList& trackClipPairs,
                                    double startDelta, double endDelta);

    // ---- clipboard ----
    Q_INVOKABLE void copyClips (const QVariantList& trackClipPairs);
    // Copy just the material inside a time range, across a span of tracks.
    Q_INVOKABLE void copyRange (int trackFrom, int trackTo, double startSeconds, double endSeconds);
    // Paste at a position. trackIndex is where the topmost copied item lands;
    // anything copied from tracks below it keeps its relative offset.
    // Returns the [track, clip, ...] pairs it created, so the caller can make
    // the new material the selection — the way Ableton does.
    Q_INVOKABLE QVariantList paste (int trackIndex, double startSeconds);
    // An empty range still counts: pasting it clears the destination.
    // How wide the clipboard is on the timeline. For a range that's the
    // selection's full span (silence included); for clips it's first start to
    // last end. Lets the caller park the playhead after a paste.
    Q_INVOKABLE double clipboardSpanSeconds() const { return clipboardSpan; }
    Q_INVOKABLE bool hasClipboard() const
    {
        return ! clipboard.isEmpty() || (clipboardIsRange && clipboardSpan > 0.0);
    }
    // Cmd+D on clips: a copy immediately after each one, on its own track.
    Q_INVOKABLE QVariantList duplicateClipsAfter (const QVariantList& trackClipPairs);
    // Cmd+D on a time range: the range repeated immediately after itself.
    Q_INVOKABLE void duplicateRange (int trackFrom, int trackTo, double startSeconds, double endSeconds);
    // Delete on a time range: cut that region out of every clip it touches.
    Q_INVOKABLE void deleteRange (int trackFrom, int trackTo, double startSeconds, double endSeconds);

    bool allowOverlappingClips() const { return allowOverlaps; }
    void setAllowOverlappingClips (bool on);

    int exportBitDepth() const { return exportBitDepthValue; }
    void setExportBitDepth (int bits);
    bool exportNormalizeToCeiling() const { return exportNormalizeToCeilingValue; }
    void setExportNormalizeToCeiling (bool on);
    double exportCeilingDb() const { return exportCeilingDbValue; }
    void setExportCeilingDb (double db);
    // Renders the whole edit — or [startSeconds,endSeconds) when both are >= 0
    // — to a WAV file at `path`, using the export settings above. Blocking:
    // fine for the bounce lengths this app deals with today; a background
    // render with progress is a natural follow-up, not built here.
    Q_INVOKABLE bool renderToFile (const QString& path, double startSeconds = -1.0, double endSeconds = -1.0);

    QString projectName() const { return projName; }
    void setProjectName (const QString& name);
    Q_INVOKABLE void togglePlay();

    // ---- recording ----
    // Arms/disarms a track against the first available real input device
    // (device SELECTION — which physical input feeds that slot — is the
    // existing setInputDevice()/inputDevices system-wide picker; per-track,
    // per-channel routing to a specific input is more scope than this needs
    // yet, so v1 always uses input device 0). Persists as a real assignment
    // even when disarmed (only recordEnabled toggles) — same "the source
    // stays picked, arming is separate" behaviour most DAWs use.
    Q_INVOKABLE bool setRecordArmed (int trackIndex, bool armed);
    Q_INVOKABLE bool isRecordArmed (int trackIndex) const;
    Q_PROPERTY (bool recording READ isRecording NOTIFY transportChanged)
    bool isRecording() const;
    // Starts recording on whatever's armed (also starts playback, per
    // Tracktion's own record()). startSeconds/endSeconds >= 0 both punch: the
    // transport seeks to startSeconds before recording begins (a real
    // punch-IN), and a poll on the existing uiPoll timer calls
    // stopRecording() once playback reaches endSeconds (an approximated
    // punch-OUT — driven from here, not Tracktion's own internal
    // RecordingParameters.punchRange machinery, which needs a lower-level
    // integration this phase didn't need to reach for). -1/-1 means no
    // punch: record from wherever transport is until an explicit
    // stopRecording() call.
    Q_INVOKABLE void startRecording (double startSeconds = -1.0, double endSeconds = -1.0);
    Q_INVOKABLE void stopRecording();

    Q_INVOKABLE void setTrackVolume (int trackIndex, double db);
    Q_INVOKABLE void setTrackPan (int trackIndex, double pan);
    Q_INVOKABLE void seekSeconds (double s);
    Q_INVOKABLE double getFileDurationSeconds (const QUrl& url);

    // ---- waveform image provider support ----
    // Small integer handles standing in for file paths, so the image
    // provider's request id never has to carry a raw path (spaces, unicode,
    // and "/" inside the id string would all be ambiguous with the id's own
    // "|"-separated fields otherwise).
    int fileToken (const juce::File&) const;   // memoized cache, logically const
    juce::File fileForToken (int token) const;
    // Opens a reader for an arbitrary file, the same way getFileDurationSeconds
    // does. Used by the waveform image provider, which lives outside the
    // QObject/QML boundary and has no other way to reach the engine's format
    // manager (kept private, so this is the one deliberate crack in it).
    std::unique_ptr<juce::AudioFormatReader> openReaderFor (const juce::File&) const;

    // Raw engine state, printed rather than inferred.
    juce::String debugState() const;
    double rawPositionSeconds() const;

    // Silences output at three independent gain stages. Default for all
    // automated runs — never make noise unless explicitly asked to.
    Q_INVOKABLE void setSilentForTesting();
    // Audible but attenuated: enough to hear whether playback cuts out, without
    // full-scale output going straight into someone's headphones.
    Q_INVOKABLE void setSafeAudibleLevel (float masterDb = -18.0f);
    // Records how THIS SESSION was told to sound, so a project load can
    // reapply it. The master volume is part of the saved Edit state — without
    // this, opening a file saved during a muted run would silently override
    // whatever this launch asked for, and there'd be no code path to notice.
    Q_INVOKABLE void applyStartupAudibility (bool audible, float dbIfAudible);

    // ---- project persistence ----
    Q_PROPERTY (bool projectDirty READ projectDirty NOTIFY projectDirtyChanged)
    bool projectDirty() const { return dirty; }
    Q_INVOKABLE bool saveProject();
    Q_INVOKABLE bool saveProjectAs (const QString& name);
    Q_INVOKABLE bool loadProject (const QString& name);
    // Most-recently-modified first.
    Q_INVOKABLE QStringList recentProjects() const;
    // Called once from main.cpp after construction. Returns true if it found
    // and loaded something, so main.cpp knows not to leave the default track.
    Q_INVOKABLE bool loadMostRecentProjectIfAny();
    // Public so a save-path UI (or a test cleaning up after itself) can find
    // where a project actually lives without duplicating the naming rule.
    static juce::File projectsFolder();
    juce::File projectFileFor (const QString& name) const;
    // Same shape as projectsFolder/projectFileFor, one folder over: exports
    // don't share a directory with saved projects so "export a WAV" and "save
    // a project" can never collide on the same filename.
    static juce::File exportsFolder();
    // A suggested export path for the current project name, so the UI doesn't
    // have to duplicate the sanitisation rule — call this to prefill a
    // filename field, not to force it.
    Q_INVOKABLE QString defaultExportPath() const;
    juce::String silenceReport() const;
    // Reports what the clip would actually play from right now (original file vs
    // a proxy still being rendered) — used to find the real readiness signal.
    juce::String readinessReport();
    juce::String deviceReport();
    int deviceCallbackBlocks() const;
    void attachDeviceProbe();

signals:
    void juceTicksChanged();
    void transportChanged();
    void tempoChanged();
    void clickChanged();
    void frameRateChanged();
    void musicalRegionsChanged();
    void pluginScanChanged();
    void engineReadyChanged();
    void overlapPolicyChanged();
    void exportSettingsChanged();
    void projectNameChanged();
    void projectDirtyChanged();
    void deviceChanged();
    void statusChanged();
    void tracksChanged();

private:
    void timerCallback() override; // juce::Timer — the liveness probe
    void setStatus (const QString&);
    void rebuildTrackNames();
    void ensureStereoOutput();
    // Our own marker on the track's ValueTree, so a MIDI track is still a MIDI
    // track after a save/load round trip.
    static bool isMidiTrack (te::AudioTrack&);
    static QString instrumentNameOf (te::AudioTrack&);
    // "audio", "midi", or "movie" — generalizes isMidiTrack's rule (absence of
    // the marker, or any value other than "midi"/"movie", reads as "audio").
    static QString trackKind (te::AudioTrack&);
    static bool isMovieTrack (te::AudioTrack&);
    // The one clip a movie track carries, as a custom ValueTree child of the
    // track's own state — NOT a real Tracktion Clip (Tracktion has no video
    // decode; see the class-level notes above importVideoFile). Returns an
    // invalid ValueTree if the track has none yet.
    static juce::ValueTree movieClipNode (te::AudioTrack&);
    // Shifts a linked partner's start by `deltaSeconds` after that same delta
    // has already been applied to whatever was actually dragged. Scans every
    // track (movie tracks included) for a clip/movie-node carrying `linkId`,
    // skipping `excludeClip`/`excludeMovieTrack` (whichever identifies the
    // clip that was already moved, so it can't also match itself). No-op if
    // `linkId` is empty. Scoped to single-clip moves only — a multi-select/
    // range move does not drag a linked partner along in this version.
    void propagateLinkedMove (const QString& linkId, double deltaSeconds,
                              te::Clip* excludeClip, te::AudioTrack* excludeMovieTrack);
    // (track,clip) addressed, uniform across wave/midi/movie — reads/writes
    // spikeLinkId wherever it actually lives (a movie node's own property, or
    // a real clip's own state).
    QString getClipLinkId (int trackIndex, int clipIndex) const;
    void setClipLinkId (int trackIndex, int clipIndex, const QString& linkId);
    // Cuts every other clip on the track out of the winner's time range.
    // No-op while overlapping is allowed.
    void trimClipsUnder (te::Clip& winner);
    // Applies the no-overlap rule to material that is already laid down:
    // whichever clip starts later wins.
    void flattenExistingOverlaps();
    // Shared by paste/duplicate: lays the clipboard down at a track and time.
    QVariantList stampClipboard (int baseTrack, double baseSeconds);
    // Cuts every clip out of a track/time rectangle. Shared by deleteRange and
    // by pasting a range over existing material.
    int clearRegion (int trackLo, int trackHi, double startSeconds, double endSeconds);
    // Where a clip currently sits in its track's list. -1 if it isn't there.
    static int indexOfClip (te::ClipTrack&, te::Clip*);
    // Shared by moveNote/resizeNote/setNoteVelocity: the (track,clip,note)
    // lookup those three all start with, plus the clip itself (needed for
    // beat<->time conversion). Null on any bad index.
    te::MidiNote* findMidiNote (int trackIndex, int clipIndex, int noteIndex, te::MidiClip*& outClip);

    // Constructed with a custom UIBehaviour (see SpikeUIBehaviour in the .cpp)
    // so createPluginWindow() actually creates a window — the base
    // UIBehaviour's default is a no-op stub returning nullptr, the same class
    // of gotcha that silently broke Renderer::renderToFile's convenience path
    // in Phase 1 (that one depends on runTaskWithProgressBar, also stubbed by
    // default). Assigned in the constructor body, not here, so the subclass
    // (defined in the .cpp) doesn't have to be visible from this header.
    te::Engine engine;
    std::unique_ptr<te::Edit> edit;
    te::WaveAudioClip::Ptr lastClip;
    te::LevelMeasurer::Client levelClient;
    bool levelClientAttached = false;
    te::EditPlaybackContext* attachedContext = nullptr;  // re-attach when it changes
    double lastLevelDb = -100.0;
    bool allowOverlaps = true;
    int exportBitDepthValue = 24;
    bool exportNormalizeToCeilingValue = false;
    double exportCeilingDbValue = -1.0;
    QString projName = "Untitled";
    bool sessionAudible = false;
    float sessionAudibleDb = 0.0f;
    bool dirty = false;
    void markDirty() { if (! dirty) { dirty = true; emit projectDirtyChanged(); } }
    bool deviceStreaming = false;   // audio callbacks seen since the last poll
    int lastCallbackCount = 0;

    // What a copy holds: enough to rebuild the clip somewhere else. Offsets are
    // relative to the top-left corner of the copied selection, so a paste keeps
    // the shape of whatever was copied.
    struct ClipboardItem
    {
        juce::File file;
        QString name;
        int trackOffset = 0;
        double startOffset = 0.0;   // seconds from the start of the selection
        double length = 0.0;
        double sourceOffset = 0.0;  // where in the file the clip begins
    };
    QList<ClipboardItem> clipboard;
    double clipboardSpan = 0.0;     // full width of the copied selection
    // A range copy is a rectangle of time, not a bag of clips: it includes the
    // empty space inside it, and stamping it down replaces whatever is in the
    // destination. A clip copy just adds clips and leaves the rest alone.
    bool clipboardIsRange = false;
    int  clipboardTrackSpan = 1;

    mutable QHash<QString, int> fileTokens;
    mutable QList<juce::File> tokenFiles;

    // Third-party plugin hosting. Deliberately NOT a KnownPluginList member of
    // our own — engine.getPluginManager().knownPluginList is the list
    // ExternalPlugin::findMatchingPlugin() actually reads internally when a
    // plugin initialises (via PluginManager::knownPluginList.getTypeForIdentifierString,
    // not anything AudioEngine owns). A separate, independent KnownPluginList
    // here would mean addDevice() creates the right ExternalPlugin, but that
    // plugin's own internal lookup, at initialiseFully() time, finds nothing —
    // exactly the bug this comment is here to stop from being reintroduced:
    // every scanned plugin loaded with an empty pluginFormatName and failed
    // with "No compatible plug-in format exists for this plug-in", even
    // though addDevice() itself had the correct PluginDescription in hand.
    // scanForPlugins() populates PluginManager's list directly and persists
    // it via KnownPluginList's own XML round trip; the constructor reloads
    // that file into the same list so a normal launch never rescans.
    static juce::File pluginCacheFile();
    void loadPluginCache();
    void savePluginCache();
    // "external:<PluginDescription::createIdentifierString()>" is the `type`
    // string availableDevices() hands out for scanned plugins — addDevice()
    // recognises the prefix and looks the description back up here rather
    // than needing a second lookup table.
    static QString externalDeviceType (const juce::PluginDescription&);
    // getTypes() returns its Array<PluginDescription> BY VALUE, so a pointer
    // into it would dangle the instant this returned — an out-param copy
    // sidesteps that entirely. Returns false (outDesc untouched) if no
    // scanned plugin matches.
    bool findScannedPlugin (const QString& identifier, juce::PluginDescription& outDesc) const;

    // < 0 = no punch-out pending. Checked on every uiPoll tick; set by
    // startRecording(start,end), cleared by stopRecording() (explicit or
    // triggered by reaching this point).
    double punchOutSeconds = -1.0;

    QTimer uiPoll;          // Qt-side transport polling for the playhead
    QString statusText { "Ready." };
    QStringList names;
    int ticks = 0;
};
