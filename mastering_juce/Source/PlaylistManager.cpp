#include "PlaylistManager.h"
#include <algorithm>

PlaylistManager::PlaylistManager (juce::AudioFormatManager& afm) : formatManager (afm)
{
}

PlaylistManager::~PlaylistManager()
{
    if (importJob != nullptr && importJob->isThreadRunning())
        importJob->stopThread (2000);

    if (renderJob != nullptr && renderJob->isThreadRunning())
        renderJob->stopThread (2000);
}

int PlaylistManager::addFiles (const juce::Array<juce::File>& files, InsertMode mode)
{
    if (files.isEmpty())
        return -1;

    if (mode == InsertMode::ReplaceAll)
    {
        entries.clear();
        pendingImportQueue.clear();
        currentIndex = -1;
    }

    int insertPos = (int) entries.size();
    if (mode == InsertMode::InsertAfterCurrent && currentIndex >= 0)
        insertPos = currentIndex + 1;

    int firstNewIndex = insertPos;

    for (int i = 0; i < files.size(); ++i)
    {
        Entry e;
        e.originalFile = files[i];
        entries.insert (entries.begin() + insertPos + i, e);
    }

    // Shift any indices that referenced entries at/after the insertion point.
    auto shift = [insertPos, count = files.size()] (int idx)
    {
        return idx >= insertPos ? idx + count : idx;
    };

    for (auto& p : pendingImportQueue)
        p.entryIndex = shift (p.entryIndex);
    if (activeImport.entryIndex >= insertPos)
        activeImport.entryIndex = shift (activeImport.entryIndex);
    if (currentIndex >= insertPos)
        currentIndex = shift (currentIndex);

    for (int i = 0; i < files.size(); ++i)
        pendingImportQueue.push_back ({ firstNewIndex + i, -1 });

    if (currentIndex == -1)
        currentIndex = firstNewIndex;

    importNextPending();

    if (onChanged)
        onChanged();

    notifyCurrentIfReady();

    return firstNewIndex;
}

int PlaylistManager::addNamedSong (const juce::String& name, const juce::File& referenceFolder)
{
    Entry e;
    e.originalFile = referenceFolder.getChildFile (name).withFileExtension (".wav");
    e.status = Entry::Status::Ready; // no main file to import -- stems carry the audio

    entries.push_back (e);
    int idx = (int) entries.size() - 1;

    if (currentIndex == -1)
        currentIndex = idx;

    if (onChanged)
        onChanged();

    return idx;
}

void PlaylistManager::setSongName (int entryIndex, const juce::String& name)
{
    auto trimmed = juce::File::createLegalFileName (name.trim());
    if (trimmed.isEmpty())
        return;

    if (auto* e = getEntry (entryIndex))
    {
        e->originalFile = e->originalFile.getParentDirectory().getChildFile (trimmed).withFileExtension ("wav");
        if (onChanged)
            onChanged();
    }
}

const PlaylistManager::Entry* PlaylistManager::getEntry (int index) const
{
    if (index < 0 || index >= (int) entries.size())
        return nullptr;
    return &entries[(size_t) index];
}

PlaylistManager::Entry* PlaylistManager::getEntry (int index)
{
    if (index < 0 || index >= (int) entries.size())
        return nullptr;
    return &entries[(size_t) index];
}

void PlaylistManager::removeEntry (int index)
{
    if (index < 0 || index >= (int) entries.size())
        return;

    auto& e = entries[(size_t) index];
    if (e.status == Entry::Status::Importing || e.status == Entry::Status::Mastering)
        return; // don't remove something a background job is actively using
    for (auto& s : e.stems)
        if (s.status == StemEntry::Status::Importing)
            return;

    entries.erase (entries.begin() + index);

    auto shift = [index] (int idx)
    {
        if (idx == index) return -1;
        return idx > index ? idx - 1 : idx;
    };

    for (auto& p : pendingImportQueue)
        p.entryIndex = shift (p.entryIndex);
    pendingImportQueue.erase (std::remove_if (pendingImportQueue.begin(), pendingImportQueue.end(),
                                              [] (const ImportKey& k) { return k.entryIndex == -1; }),
                              pendingImportQueue.end());

    activeImport.entryIndex = shift (activeImport.entryIndex);

    for (auto& m : masterAllQueue)
        m = shift (m);
    masterAllQueue.erase (std::remove (masterAllQueue.begin(), masterAllQueue.end(), -1), masterAllQueue.end());

    if (currentIndex == index)
        currentIndex = juce::jmin (currentIndex, (int) entries.size() - 1);
    else
        currentIndex = shift (currentIndex);

    if (onChanged)
        onChanged();

    notifyCurrentIfReady();
}

void PlaylistManager::setCurrentIndex (int index)
{
    if (index < -1 || index >= (int) entries.size())
        return;

    currentIndex = index;

    if (onChanged)
        onChanged();

    notifyCurrentIfReady();
}

bool PlaylistManager::selectNext()
{
    if (currentIndex < 0 || currentIndex + 1 >= (int) entries.size())
        return false;

    setCurrentIndex (currentIndex + 1);
    return true;
}

bool PlaylistManager::selectPrevious()
{
    if (currentIndex <= 0)
        return false;

    setCurrentIndex (currentIndex - 1);
    return true;
}

void PlaylistManager::notifyCurrentIfReady()
{
    auto* e = getCurrentEntry();
    if (e != nullptr && hasValidWav (e->status) && onCurrentReady)
        onCurrentReady (currentIndex);
}

void PlaylistManager::addStemsToEntry (int entryIndex, const juce::Array<juce::File>& files)
{
    auto* e = getEntry (entryIndex);
    if (e == nullptr || files.isEmpty())
        return;

    int firstNewStem = (int) e->stems.size();

    for (auto& f : files)
    {
        StemEntry s;
        s.originalFile = f;
        e->stems.push_back (s);
    }

    for (int i = 0; i < files.size(); ++i)
        pendingImportQueue.push_back ({ entryIndex, firstNewStem + i });

    importNextPending();

    if (onChanged)
        onChanged();
}

void PlaylistManager::removeStem (int entryIndex, int stemIndex)
{
    auto* e = getEntry (entryIndex);
    if (e == nullptr || stemIndex < 0 || stemIndex >= (int) e->stems.size())
        return;

    if (e->stems[(size_t) stemIndex].status == StemEntry::Status::Importing)
        return;

    e->stems.erase (e->stems.begin() + stemIndex);

    auto shift = [entryIndex, stemIndex] (const ImportKey& k) -> ImportKey
    {
        if (k.entryIndex != entryIndex || k.stemIndex < 0)
            return k;
        if (k.stemIndex == stemIndex)
            return { entryIndex, -2 }; // mark for removal
        return { entryIndex, k.stemIndex > stemIndex ? k.stemIndex - 1 : k.stemIndex };
    };

    for (auto& p : pendingImportQueue)
        p = shift (p);
    pendingImportQueue.erase (std::remove_if (pendingImportQueue.begin(), pendingImportQueue.end(),
                                              [] (const ImportKey& k) { return k.stemIndex == -2; }),
                              pendingImportQueue.end());

    // A song built entirely from stems (no main file of its own) that has just
    // lost its last stem is no longer a song — remove it so nothing keeps
    // playing. A song that has its own main file keeps existing (it falls back
    // to that file when it has no stems).
    bool stemsBuilt = ! e->workingWavFile.existsAsFile();
    if (stemsBuilt && e->stems.empty())
    {
        removeEntry (entryIndex);
        return;
    }

    notifyStructureChanged (entryIndex);
}

void PlaylistManager::setStemMute (int entryIndex, int stemIndex, bool mute)
{
    if (auto* e = getEntry (entryIndex))
        if (stemIndex >= 0 && stemIndex < (int) e->stems.size())
        {
            e->stems[(size_t) stemIndex].mute = mute;
            if (onChanged)
                onChanged();
        }
}

void PlaylistManager::setStemSolo (int entryIndex, int stemIndex, bool solo)
{
    if (auto* e = getEntry (entryIndex))
        if (stemIndex >= 0 && stemIndex < (int) e->stems.size())
        {
            e->stems[(size_t) stemIndex].solo = solo;
            if (onChanged)
                onChanged();
        }
}

void PlaylistManager::setStemGainPan (int entryIndex, int stemIndex, float gainDb, float pan)
{
    if (auto* e = getEntry (entryIndex))
        if (stemIndex >= 0 && stemIndex < (int) e->stems.size())
        {
            e->stems[(size_t) stemIndex].gainDb = gainDb;
            e->stems[(size_t) stemIndex].pan = pan;
        }
}

void PlaylistManager::setStemGroup (int entryIndex, int stemIndex, int groupIndex)
{
    if (auto* e = getEntry (entryIndex))
        if (stemIndex >= 0 && stemIndex < (int) e->stems.size()
            && groupIndex >= -1 && groupIndex < (int) e->groups.size())
        {
            e->stems[(size_t) stemIndex].groupIndex = groupIndex;
            if (onChanged)
                onChanged();
        }
}

void PlaylistManager::setGroupMute (int entryIndex, int groupIndex, bool mute)
{
    if (auto* e = getEntry (entryIndex))
        if (groupIndex >= 0 && groupIndex < (int) e->groups.size())
        {
            e->groups[(size_t) groupIndex].mute = mute;
            if (onChanged)
                onChanged();
        }
}

void PlaylistManager::setGroupSolo (int entryIndex, int groupIndex, bool solo)
{
    if (auto* e = getEntry (entryIndex))
        if (groupIndex >= 0 && groupIndex < (int) e->groups.size())
        {
            e->groups[(size_t) groupIndex].solo = solo;
            if (onChanged)
                onChanged();
        }
}

void PlaylistManager::setGroupGainDb (int entryIndex, int groupIndex, float gainDb)
{
    if (auto* e = getEntry (entryIndex))
        if (groupIndex >= 0 && groupIndex < (int) e->groups.size())
        {
            e->groups[(size_t) groupIndex].gainDb = gainDb;
            if (onChanged)
                onChanged();
        }
}

int PlaylistManager::createGroup (int entryIndex, const std::vector<int>& stemIndices, juce::String name)
{
    auto* e = getEntry (entryIndex);
    if (e == nullptr)
        return -1;

    GroupDefinition g;
    if (name.trim().isEmpty())
        name = "Group " + juce::String ((int) e->groups.size() + 1);
    g.name = name.trim();
    e->groups.push_back (g);

    int newIndex = (int) e->groups.size() - 1;

    for (int si : stemIndices)
        if (si >= 0 && si < (int) e->stems.size())
            e->stems[(size_t) si].groupIndex = newIndex;

    notifyStructureChanged (entryIndex);
    return newIndex;
}

void PlaylistManager::removeGroup (int entryIndex, int groupIndex)
{
    auto* e = getEntry (entryIndex);
    if (e == nullptr || groupIndex < 0 || groupIndex >= (int) e->groups.size())
        return;

    e->groups.erase (e->groups.begin() + groupIndex);

    // Stems that were in the removed group become ungrouped; stems in
    // higher-indexed groups shift down by one so their indices stay valid.
    for (auto& s : e->stems)
    {
        if (s.groupIndex == groupIndex)
            s.groupIndex = -1;
        else if (s.groupIndex > groupIndex)
            s.groupIndex -= 1;
    }

    notifyStructureChanged (entryIndex);
}

void PlaylistManager::setGroupName (int entryIndex, int groupIndex, const juce::String& name)
{
    if (auto* e = getEntry (entryIndex))
        if (groupIndex >= 0 && groupIndex < (int) e->groups.size())
        {
            e->groups[(size_t) groupIndex].name = name;
            if (onChanged)
                onChanged();
        }
}

void PlaylistManager::notifyStructureChanged (int entryIndex)
{
    // Only the current song lives in the playback engine, so only a structural
    // change to it needs the engine rebuilt. Other entries just need a repaint.
    if (entryIndex == currentIndex && onCurrentStructureChanged)
        onCurrentStructureChanged();
    else if (onChanged)
        onChanged();
}

void PlaylistManager::importNextPending()
{
    if (activeImport.entryIndex != -1 || pendingImportQueue.empty())
        return;

    ImportKey key = pendingImportQueue.front();
    pendingImportQueue.erase (pendingImportQueue.begin());
    activeImport = key;

    auto* e = getEntry (key.entryIndex);
    if (e == nullptr)
    {
        activeImport = { -1, -1 };
        importNextPending();
        return;
    }

    juce::File sourceFile = key.stemIndex == -1 ? e->originalFile : e->stems[(size_t) key.stemIndex].originalFile;

    importJob = std::make_unique<FileImportJob> (formatManager);
    importJob->start (sourceFile,
        [this, key] (ImportResult result)
        {
            auto* entry = getEntry (key.entryIndex);
            if (entry != nullptr)
            {
                if (key.stemIndex == -1)
                {
                    entry->status = result.success ? Entry::Status::Ready : Entry::Status::Failed;
                    entry->workingWavFile = result.wavFile;
                    entry->errorMessage = result.errorMessage;
                    entry->sampleRate = result.sampleRate;
                    entry->durationSeconds = result.durationSeconds;
                    entry->numChannels = result.numChannels;
                }
                else if (key.stemIndex < (int) entry->stems.size())
                {
                    auto& stem = entry->stems[(size_t) key.stemIndex];
                    stem.status = result.success ? StemEntry::Status::Ready : StemEntry::Status::Failed;
                    stem.workingWavFile = result.wavFile;
                    stem.errorMessage = result.errorMessage;
                    stem.sampleRate = result.sampleRate;
                    stem.durationSeconds = result.durationSeconds;
                    stem.numChannels = result.numChannels;
                }
            }

            activeImport = { -1, -1 };

            if (onChanged)
                onChanged();

            if (key.entryIndex == currentIndex)
            {
                if (key.stemIndex == -1)
                    notifyCurrentIfReady();
                else if (onCurrentStemReady)
                    onCurrentStemReady (key.stemIndex);
            }

            importNextPending();
        });
}

std::vector<StemRenderSpec> PlaylistManager::buildStemSpecs (int entryIndex) const
{
    std::vector<StemRenderSpec> specs;
    auto* e = getEntry (entryIndex);
    if (e == nullptr)
        return specs;

    if (e->stems.empty())
    {
        StemRenderSpec s;
        s.wavFile = e->workingWavFile;
        s.applyStemDsp = false; // single source — main chain alone reproduces the original algorithm
        specs.push_back (s);
    }
    else
    {
        bool anySolo = e->anyStemSoloed();

        for (auto& stem : e->stems)
        {
            if (! hasValidWav (stem.status))
                continue;

            StemRenderSpec s;
            s.wavFile = stem.workingWavFile;
            s.settings = stem.settings;
            s.gainDb = stem.gainDb;
            s.pan = stem.pan;
            s.effectiveMute = stem.mute || (anySolo && ! stem.solo);
            s.applyStemDsp = true;
            s.groupIndex = stem.groupIndex;
            specs.push_back (s);
        }
    }

    return specs;
}

std::vector<GroupRenderSpec> PlaylistManager::buildGroupSpecs (int entryIndex) const
{
    std::vector<GroupRenderSpec> specs;
    auto* e = getEntry (entryIndex);
    if (e == nullptr)
        return specs;

    bool anySolo = e->anyGroupSoloed();
    for (auto& group : e->groups)
    {
        GroupRenderSpec g;
        g.settings = group.settings;
        g.gainDb = group.gainDb;
        g.effectiveMute = group.mute || (anySolo && ! group.solo);
        specs.push_back (g);
    }
    return specs;
}

SongRenderSpec PlaylistManager::buildRenderSpec (int entryIndex, double targetLufs) const
{
    SongRenderSpec spec;
    auto* e = getEntry (entryIndex);
    if (e == nullptr)
        return spec;

    spec.mainSettings = e->settings;
    spec.outputFile = e->originalFile.getSiblingFile (e->originalFile.getFileNameWithoutExtension() + "_Mastered.wav");
    spec.targetLufs = targetLufs;
    spec.stems = buildStemSpecs (entryIndex);
    spec.groups = buildGroupSpecs (entryIndex);

    return spec;
}

void PlaylistManager::masterCurrent (double targetLufs, std::function<void (bool, juce::String, double, float)> onFinished)
{
    if (isMasteringAny() || masterAllActive)
    {
        if (onFinished)
            onFinished (false, "Already mastering.", 0.0, 0.0f);
        return;
    }

    auto* e = getCurrentEntry();
    if (e == nullptr || ! hasValidWav (e->status))
    {
        if (onFinished)
            onFinished (false, "No track ready to master.", 0.0, 0.0f);
        return;
    }

    int idx = currentIndex;
    auto spec = buildRenderSpec (idx, targetLufs);

    entries[(size_t) idx].status = Entry::Status::Mastering;
    if (onChanged)
        onChanged();

    renderJob = std::make_unique<OfflineRenderJob> (formatManager);
    renderJob->start (spec,
        [this, idx, outputFile = spec.outputFile, onFinished] (bool success, juce::String error,
                                                                double achievedLufs, float achievedPeakDb)
        {
            if (idx < (int) entries.size())
            {
                entries[(size_t) idx].status = success ? Entry::Status::Mastered : Entry::Status::Ready;
                if (success)
                {
                    entries[(size_t) idx].masteredOutputFile = outputFile;
                    entries[(size_t) idx].lastAchievedLufs = achievedLufs;
                    entries[(size_t) idx].lastAchievedPeakDb = achievedPeakDb;
                }
            }

            if (onChanged)
                onChanged();

            if (onFinished)
                onFinished (success, error, achievedLufs, achievedPeakDb);
        });
}

void PlaylistManager::masterAll (double targetLufs, std::function<void (int, int)> onProgress,
                                 std::function<void()> onAllFinished)
{
    if (isMasteringAny() || masterAllActive)
        return;

    masterAllQueue.clear();
    for (int i = 0; i < (int) entries.size(); ++i)
        if (hasValidWav (entries[(size_t) i].status))
            masterAllQueue.push_back (i);

    if (masterAllQueue.empty())
    {
        if (onAllFinished)
            onAllFinished();
        return;
    }

    masterAllActive = true;
    masterAllCursor = 0;
    masterAllTargetLufs = targetLufs;
    masterAllProgressCb = std::move (onProgress);
    masterAllFinishedCb = std::move (onAllFinished);

    masterAllStartNext();
}

void PlaylistManager::masterAllStartNext()
{
    if (masterAllCursor >= (int) masterAllQueue.size())
    {
        masterAllActive = false;
        if (masterAllFinishedCb)
            masterAllFinishedCb();
        return;
    }

    int idx = masterAllQueue[(size_t) masterAllCursor];
    auto spec = buildRenderSpec (idx, masterAllTargetLufs);

    entries[(size_t) idx].status = Entry::Status::Mastering;
    if (onChanged)
        onChanged();

    renderJob = std::make_unique<OfflineRenderJob> (formatManager);
    renderJob->start (spec,
        [this, idx, outputFile = spec.outputFile] (bool success, juce::String, double achievedLufs, float achievedPeakDb)
        {
            if (idx < (int) entries.size())
            {
                entries[(size_t) idx].status = success ? Entry::Status::Mastered : Entry::Status::Ready;
                if (success)
                {
                    entries[(size_t) idx].masteredOutputFile = outputFile;
                    entries[(size_t) idx].lastAchievedLufs = achievedLufs;
                    entries[(size_t) idx].lastAchievedPeakDb = achievedPeakDb;
                }
            }

            if (onChanged)
                onChanged();

            ++masterAllCursor;
            if (masterAllProgressCb)
                masterAllProgressCb (masterAllCursor, (int) masterAllQueue.size());

            masterAllStartNext();
        });
}
