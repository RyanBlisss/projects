#pragma once

#include <juce_audio_processors/juce_audio_processors.h>
#include <juce_audio_utils/juce_audio_utils.h>

#include "BackgroundJobs.h"
#include <vector>

// One stem belonging to a song: its own decoded WAV, its own mastering
// settings, and simple mixer controls (gain/pan/mute/solo).
struct StemEntry
{
    juce::File originalFile;
    juce::File workingWavFile;
    enum class Status { Importing, Ready, Failed } status = Status::Importing;
    juce::String errorMessage;
    MasteringSettings settings;
    float gainDb = 0.0f;
    float pan = 0.0f; // -1 (left) .. +1 (right)
    bool mute = false;
    bool solo = false;

    // -1 = sums straight into the master mix; else index into Entry::groups.
    int groupIndex = -1;

    // Format info captured at import time, for display.
    double sampleRate = 0.0;
    double durationSeconds = 0.0;
    int numChannels = 0;
};

// A user-created group: a sub-mix that several stems get routed into. It has
// its own mastering settings (drive/air/ceiling) applied to the summed group
// signal, plus its own gain/mute/solo — so a group can be focused and shaped
// on its own, exactly like a stem or the main track. Groups are created on
// demand (select stems, then Group) rather than being a fixed set.
struct GroupDefinition
{
    juce::String name;
    MasteringSettings settings;
    float gainDb = 0.0f;
    bool mute = false;
    bool solo = false;
};

// Owns the queue of dropped songs: transcodes each (and each of its stems) to
// WAV in the background, tracks which song is "current" for playback, and
// drives both single-track and whole-queue offline mastering. No audio-thread
// state lives here — playback itself stays owned by the AudioProcessor.
class PlaylistManager
{
public:
    enum class InsertMode { ReplaceAll, AppendToEnd, InsertAfterCurrent };

    struct Entry
    {
        juce::File originalFile;
        juce::File workingWavFile;
        enum class Status { Importing, Ready, Failed, Mastering, Mastered } status = Status::Importing;
        juce::String errorMessage;
        juce::File masteredOutputFile;
        MasteringSettings settings;
        std::vector<StemEntry> stems;
        std::vector<GroupDefinition> groups;

        // Format info captured at import time (main file only — a stems-only
        // song has no single file to report this for).
        double sampleRate = 0.0;
        double durationSeconds = 0.0;
        int numChannels = 0;

        // Set once Master File/Master All succeeds, for display.
        double lastAchievedLufs = 0.0;
        float lastAchievedPeakDb = 0.0f;

        bool anyStemSoloed() const
        {
            for (auto& s : stems)
                if (s.solo)
                    return true;
            return false;
        }

        bool anyGroupSoloed() const
        {
            for (auto& b : groups)
                if (b.solo)
                    return true;
            return false;
        }
    };

    explicit PlaylistManager (juce::AudioFormatManager& afm);
    ~PlaylistManager();

    // Returns the index of the first newly-added entry, or -1 if files was empty.
    int addFiles (const juce::Array<juce::File>& files, InsertMode mode);

    int getNumEntries() const { return (int) entries.size(); }
    const Entry* getEntry (int index) const;
    Entry* getEntry (int index);
    int getCurrentIndex() const { return currentIndex; }
    const Entry* getCurrentEntry() const { return getEntry (currentIndex); }

    void removeEntry (int index);
    void setCurrentIndex (int index);
    bool selectNext();
    bool selectPrevious();

    // Creates a new song entry that has no single "main" file of its own —
    // used when a song is built entirely from stems dropped with nothing
    // loaded yet. `referenceFolder` is just where its eventual _Mastered.wav
    // will be written. Returns the new entry's index; caller should follow up
    // with addStemsToEntry().
    int addNamedSong (const juce::String& name, const juce::File& referenceFolder);

    // Renames a song (its display name + the base name its _Mastered.wav will
    // take). No-op for an empty name.
    void setSongName (int entryIndex, const juce::String& name);

    // ---- Stems (added to whichever song is at entryIndex) ----
    void addStemsToEntry (int entryIndex, const juce::Array<juce::File>& files);
    void removeStem (int entryIndex, int stemIndex);
    void setStemMute (int entryIndex, int stemIndex, bool mute);
    void setStemSolo (int entryIndex, int stemIndex, bool solo);
    void setStemGainPan (int entryIndex, int stemIndex, float gainDb, float pan);
    void setStemGroup (int entryIndex, int stemIndex, int groupIndex);

    // ---- Groups (user-created sub-mixes) ----
    // Creates a new group from the given stems (assigning each to it) and
    // returns its index. `name` is auto-generated ("Group N") if left empty.
    int createGroup (int entryIndex, const std::vector<int>& stemIndices, juce::String name = {});
    // Deletes a group; any stems routed to it fall back to no group, and stems
    // in higher-indexed groups shift down to stay valid.
    void removeGroup (int entryIndex, int groupIndex);
    void setGroupName (int entryIndex, int groupIndex, const juce::String& name);
    void setGroupMute (int entryIndex, int groupIndex, bool mute);
    void setGroupSolo (int entryIndex, int groupIndex, bool solo);
    void setGroupGainDb (int entryIndex, int groupIndex, float gainDb);

    // Called (possibly asynchronously, once transcoding finishes) with the
    // whole entry that should be loaded into the live preview playback engine.
    void setOnCurrentReady (std::function<void (int entryIndex)> cb) { onCurrentReady = std::move (cb); }
    // Called whenever entries/currentIndex/stems change, so the editor can repaint.
    void setOnChanged (std::function<void()> cb) { onChanged = std::move (cb); }
    // Called whenever a stem finishes importing for the CURRENT entry, so the
    // playback engine can add it to the live mix without a full reload.
    void setOnCurrentStemReady (std::function<void (int stemIndex)> cb) { onCurrentStemReady = std::move (cb); }
    // Called when the CURRENT song's structure changes in a way that needs the
    // playback engine rebuilt (a stem removed, a group created/removed) —
    // distinct from onChanged, which only needs mixer state re-applied.
    void setOnCurrentStructureChanged (std::function<void()> cb) { onCurrentStructureChanged = std::move (cb); }

    bool isImporting() const { return importJob != nullptr && importJob->isThreadRunning(); }
    float getImportProgress() const { return importJob != nullptr ? importJob->getProgress() : 0.0f; }

    // Per-stem/per-bus render specs for the given song (used both for offline
    // export and for the live mix-analysis/preview-loudness job) — the
    // 0-stem case returns one implicit stem spec wrapping the song's own file
    // and no groups.
    std::vector<StemRenderSpec> buildStemSpecs (int entryIndex) const;
    std::vector<GroupRenderSpec> buildGroupSpecs (int entryIndex) const;

    // ---- Offline mastering (uses each entry's own stored settings/stems) ----
    // onFinished: (success, error, achievedLufs, achievedPeakDb)
    void masterCurrent (double targetLufs, std::function<void (bool, juce::String, double, float)> onFinished);
    void masterAll (double targetLufs, std::function<void (int done, int total)> onProgress,
                    std::function<void()> onAllFinished);

    bool isMasteringAny() const { return renderJob != nullptr && renderJob->isThreadRunning(); }
    bool isMasteringAll() const { return masterAllActive; }
    float getMasterProgress() const { return renderJob != nullptr ? renderJob->getProgress() : 0.0f; }
    int getMasterAllDone() const { return masterAllCursor; }
    int getMasterAllTotal() const { return (int) masterAllQueue.size(); }

private:
    static bool hasValidWav (Entry::Status s)
    {
        return s != Entry::Status::Importing && s != Entry::Status::Failed;
    }

    static bool hasValidWav (StemEntry::Status s)
    {
        return s != StemEntry::Status::Importing && s != StemEntry::Status::Failed;
    }

    void importNextPending();
    void notifyCurrentIfReady();
    void masterAllStartNext();
    SongRenderSpec buildRenderSpec (int entryIndex, double targetLufs) const;
    // Fires onCurrentStructureChanged for the current song (falling back to
    // onChanged if no structure handler is wired), used after add/remove of a
    // stem or group.
    void notifyStructureChanged (int entryIndex);

    // Each pending import is identified by (entryIndex, stemIndex); stemIndex
    // -1 means the song's own main file.
    struct ImportKey { int entryIndex; int stemIndex; };

    juce::AudioFormatManager& formatManager;
    std::vector<Entry> entries;
    int currentIndex = -1;

    std::vector<ImportKey> pendingImportQueue;
    ImportKey activeImport { -1, -1 };
    std::unique_ptr<FileImportJob> importJob;

    std::unique_ptr<OfflineRenderJob> renderJob;
    std::vector<int> masterAllQueue;
    int masterAllCursor = 0;
    bool masterAllActive = false;
    double masterAllTargetLufs = -6.0;
    std::function<void (int, int)> masterAllProgressCb;
    std::function<void()> masterAllFinishedCb;

    std::function<void (int)> onCurrentReady;
    std::function<void (int)> onCurrentStemReady;
    std::function<void()> onChanged;
    std::function<void()> onCurrentStructureChanged;

    JUCE_DECLARE_NON_COPYABLE_WITH_LEAK_DETECTOR (PlaylistManager)
};
