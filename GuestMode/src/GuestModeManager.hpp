#pragma once

#include <Geode/Geode.hpp>
#include <filesystem>
#include <string>
#include <vector>

namespace guestmode {

enum class ProtectionState {
    Normal,           // Guest Mode off, nothing weird going on
    GuestActive,       // Guest Mode currently on, real data is snapshotted and protected
    RecoveryRequired    // Something failed verification; do NOT trust current disk state blindly
};

// One thing we protect: either a single file or a whole directory tree.
struct ProtectedTarget {
    std::string label;             // human readable, for logs/UI
    std::filesystem::path realPath; // the live path GD/mods read & write
    bool isDirectory = false;
    bool required = true;          // if true and missing at snapshot time, that's still OK (means nothing to protect yet)
};

// Result of trying to snapshot or restore.
struct OpResult {
    bool ok = false;
    std::string message; // human-readable summary, safe to show in a popup
};

class GuestModeManager {
public:
    static GuestModeManager& get();

    // Called as early as possible on every game launch, before we trust anything.
    // If a previous guest session wasn't cleanly closed, this restores real data
    // from the last verified snapshot before anything else touches it.
    void onEarlyLaunch();

    // Called whenever Geode broadcasts that some mod's data was just saved to disk.
    // Used as a defense-in-depth hook: if we're in "pending restart" state, re-apply
    // the restore in case a guest-tainted autosave slipped through after we restored.
    void onDataSaved();

    // Attempts to enable Guest Mode: forces a save, snapshots + verifies all protected
    // data, and only then marks Guest Mode as active. Returns ok=false (and does NOT
    // enable) if anything can't be safely verified.
    OpResult enableGuestMode();

    // Attempts to disable Guest Mode: restores all protected data from the last
    // verified snapshot and verifies the restore on disk. If attemptLiveReset is true
    // (the normal user-triggered "turn Guest Mode off" case, called while GD is fully
    // booted), it also resets GD's own core save singletons (GameManager,
    // GameStatsManager, GameLevelManager) live in memory via their real dataLoaded()
    // routines, so no restart is required for vanilla progression. If the live reset
    // can't be verified, this falls back to asking for a restart (fail-safe) rather
    // than silently leaving stale in-memory state. Pass attemptLiveReset=false for
    // early-boot / crash-recovery restores, where GD's cocos2d/GD subsystems aren't
    // initialized yet and touching those APIs would be unsafe - in that case, GD will
    // simply load the (already-correct) files fresh during its own normal boot.
    OpResult disableGuestMode(bool attemptLiveReset);

    ProtectionState currentState();
    std::string currentStateDescription();

    bool isPendingRestart();

    // Read-only diagnostic: never calls dataLoaded() or touches any real file, only
    // tries parsing a couple of DS_Dictionary loads and logs what happened. Safe to
    // run at any time, including with no snapshot present. Returns a human-readable
    // summary safe to show in a popup.
    std::string runSaveFormatDiagnostics();

private:
    GuestModeManager() = default;

    std::filesystem::path stateFilePath();
    std::filesystem::path snapshotDir();

    std::vector<ProtectedTarget> buildTargetList();

    // Forces GD + Geode + any mod listening for the DataSaved event (e.g. BetterInfo)
    // to flush their current in-memory state to disk right now.
    void forceSaveNow();

    matjson::Value loadState();
    bool saveState(matjson::Value const& state);

    // Copies target -> snapshotDir()/<index>, records a hash manifest entry.
    // Returns false on any failure (nothing partial is left claiming success).
    bool snapshotOne(ProtectedTarget const& target, size_t index, matjson::Value& manifestOut, std::string& errOut);

    // Recursively hashes a whole directory into a stable manifest (path -> sha256),
    // sorted so it's deterministic.
    matjson::Value hashDirectory(std::filesystem::path const& dir, std::string& errOut);

    bool directoryMatchesManifest(std::filesystem::path const& dir, matjson::Value const& manifest, std::string& errOut);

    // Resets GameManager, GameStatsManager and GameLevelManager's LIVE in-memory state
    // (not just the on-disk files) from the just-restored snapshot files for targets
    // [0] (CCGameManager.dat) and [1] (CCLocalLevels.dat), using GD's own real
    // DS_Dictionary + dataLoaded() load routine - the same mechanism GD itself uses to
    // load a save file. Only safe to call once GD's cocos2d/GD subsystems are up.
    // Returns false (without crashing or partially applying anything unrecoverable) if
    // either snapshot file can't be parsed.
    bool liveResetCoreManagers(matjson::Value const& manifest, std::string& errOut);

    bool m_recoveryRequired = false;
};

}
