#include "GuestModeManager.hpp"
#include "sha256.hpp"

#include <Geode/loader/Dirs.hpp>
#include <Geode/loader/Loader.hpp>
#include <Geode/modify/AppDelegate.hpp>
#include <Geode/utils/file.hpp>
#include <Geode/binding/GameManager.hpp>
#include <Geode/binding/GameStatsManager.hpp>
#include <Geode/binding/GameLevelManager.hpp>

#include <fstream>
#include <sstream>
#include <system_error>

using namespace geode::prelude;
namespace fs = std::filesystem;

namespace guestmode {

GuestModeManager& GuestModeManager::get() {
    static GuestModeManager instance;
    return instance;
}

std::filesystem::path GuestModeManager::stateFilePath() {
    return Mod::get()->getSaveDir() / "guardian_state.json";
}

std::filesystem::path GuestModeManager::snapshotDir() {
    return Mod::get()->getSaveDir() / "protected_snapshot";
}

matjson::Value GuestModeManager::loadState() {
    auto path = stateFilePath();
    if (!fs::exists(path)) {
        auto obj = matjson::Value::object();
        obj["guest_active"] = false;
        obj["pending_restart"] = false;
        obj["recovery_required"] = false;
        return obj;
    }
    auto res = file::readJson(path);
    if (!res) {
        log::error("[GuestMode] guardian_state.json exists but could not be parsed: {}. Treating this as RECOVERY REQUIRED.", res.unwrapErr());
        auto obj = matjson::Value::object();
        obj["guest_active"] = false;
        obj["pending_restart"] = false;
        obj["recovery_required"] = true;
        return obj;
    }
    return res.unwrap();
}

bool GuestModeManager::saveState(matjson::Value const& state) {
    auto path = stateFilePath();
    std::error_code ec;
    fs::create_directories(path.parent_path(), ec);
    auto res = file::writeString(path, state.dump(4));
    if (!res) {
        log::error("[GuestMode] FAILED to write guardian_state.json: {}", res.unwrapErr());
        return false;
    }
    return true;
}

std::vector<ProtectedTarget> GuestModeManager::buildTargetList() {
    std::vector<ProtectedTarget> targets;

    targets.push_back({
        "GD core save (stars, moons, coins, unlocks, settings)",
        dirs::getSaveDir() / "CCGameManager.dat",
        false, true
    });
    targets.push_back({
        "GD local levels (local level list, practice progress, official-level cache)",
        dirs::getSaveDir() / "CCLocalLevels.dat",
        false, true
    });

    if (auto* bi = Loader::get()->getInstalledMod("cvolton.betterinfo")) {
        targets.push_back({
            "BetterInfo mod data (completion history, attempts, play timestamps)",
            bi->getSaveDir(),
            true, false
        });
    } else {
        log::info("[GuestMode] cvolton.betterinfo is not installed, skipping.");
    }

    if (auto* dt = Loader::get()->getInstalledMod("elohmrow.death_tracker")) {
        targets.push_back({
            "DeathTracker mod data (per-level deaths, runs, sessions, backups)",
            dt->getSaveDir(),
            true, false
        });

        // DeathTracker's per-level data can live outside its own save dir if the user
        // configured a custom "Save Path". Detect that and protect it separately too.
        std::error_code ec;
        auto dtSettings = dt->getSaveDir() / "settings.json";
        if (fs::exists(dtSettings, ec)) {
            auto res = file::readJson(dtSettings);
            if (res) {
                auto json = res.unwrap();
                if (json.isObject() && json.contains("save-path-new")) {
                    auto sp = json["save-path-new"];
                    if (sp.isString()) {
                        fs::path customPath = sp.asString().unwrapOrDefault();
                        auto normalizedCustom = fs::weakly_canonical(customPath, ec);
                        auto normalizedDefault = fs::weakly_canonical(dt->getSaveDir(), ec);
                        bool isInsideDefault = !ec &&
                            normalizedCustom.native().rfind(normalizedDefault.native(), 0) == 0;
                        if (!customPath.empty() && !isInsideDefault) {
                            targets.push_back({
                                "DeathTracker custom save path (" + customPath.string() + ")",
                                customPath,
                                true, false
                            });
                            log::info("[GuestMode] DeathTracker uses a custom save path outside its mod folder, protecting it separately: {}", customPath.string());
                        }
                    }
                }
            } else {
                log::warn("[GuestMode] Could not read DeathTracker settings.json to check for a custom save path: {}", res.unwrapErr());
            }
        }
    } else {
        log::info("[GuestMode] elohmrow.death_tracker is not installed, skipping.");
    }

    return targets;
}

void GuestModeManager::forceSaveNow() {
    log::info("[GuestMode] Forcing AppDelegate::trySaveGame() to flush current in-memory state (GD core + any mod listening for DataSaved, e.g. BetterInfo) to disk before snapshotting...");
    if (auto* ad = AppDelegate::get()) {
        ad->trySaveGame(false);
    } else {
        log::error("[GuestMode] AppDelegate::get() returned null, could not force a save! Snapshot will be taken from whatever is currently on disk, which may be stale.");
    }
}

matjson::Value GuestModeManager::hashDirectory(std::filesystem::path const& dir, std::string& errOut) {
    auto result = matjson::Value::object();
    std::error_code ec;
    if (!fs::exists(dir, ec)) {
        // Nothing there yet is a legitimate state (e.g. mod never wrote anything).
        return result;
    }
    std::vector<fs::path> files;
    for (auto it = fs::recursive_directory_iterator(dir, fs::directory_options::skip_permission_denied, ec);
         it != fs::recursive_directory_iterator(); it.increment(ec)) {
        if (ec) { errOut = "directory iteration error: " + ec.message(); return result; }
        if (it->is_regular_file(ec)) {
            files.push_back(it->path());
        }
    }
    std::sort(files.begin(), files.end());
    for (auto& f : files) {
        auto rel = fs::relative(f, dir, ec).generic_string();
        auto hash = sha256::hashFile(f);
        if (hash.empty()) { errOut = "failed to hash file: " + f.string(); return result; }
        result[rel] = hash;
    }
    return result;
}

bool GuestModeManager::directoryMatchesManifest(std::filesystem::path const& dir, matjson::Value const& manifest, std::string& errOut) {
    std::string err;
    auto actual = hashDirectory(dir, err);
    if (!err.empty()) { errOut = err; return false; }

    if (!manifest.isObject()) { errOut = "manifest is not an object"; return false; }

    // Every manifest entry must be present with a matching hash, and there must be no
    // extra files that shouldn't be there.
    size_t manifestCount = 0;
    for (auto [key, value] : manifest) {
        manifestCount++;
        if (!actual.contains(key)) { errOut = "missing file after copy: " + key; return false; }
        if (actual[key].asString().unwrapOrDefault() != value.asString().unwrapOrDefault()) {
            errOut = "hash mismatch for file: " + key;
            return false;
        }
    }
    size_t actualCount = 0;
    for (auto [k, v] : actual) { (void)k; (void)v; actualCount++; }
    if (actualCount != manifestCount) {
        errOut = "extra or missing files: expected " + std::to_string(manifestCount) + ", found " + std::to_string(actualCount);
        return false;
    }
    return true;
}

static bool copyDirectoryRecursive(fs::path const& from, fs::path const& to, std::string& errOut) {
    std::error_code ec;
    fs::remove_all(to, ec); // to is always a fresh staging path, safe to clear
    fs::create_directories(to, ec);
    if (ec) { errOut = "could not create staging dir: " + ec.message(); return false; }

    if (!fs::exists(from, ec)) {
        // Source doesn't exist yet - that's fine, "to" just stays empty.
        return true;
    }

    fs::copy(from, to, fs::copy_options::recursive | fs::copy_options::copy_symlinks, ec);
    if (ec) { errOut = "recursive copy failed: " + ec.message(); return false; }
    return true;
}

bool GuestModeManager::snapshotOne(ProtectedTarget const& target, size_t index, matjson::Value& manifestOut, std::string& errOut) {
    auto entry = matjson::Value::object();
    entry["label"] = target.label;
    entry["real_path"] = target.realPath.string();
    entry["is_directory"] = target.isDirectory;

    auto myStagingPath = snapshotDir() / (std::to_string(index) + (target.isDirectory ? "_dir" : "_file"));

    std::error_code ec;
    if (!target.isDirectory) {
        fs::remove(myStagingPath, ec);
        if (!fs::exists(target.realPath, ec)) {
            // Nothing to protect yet (e.g. very first launch ever). Record that explicitly.
            entry["existed"] = false;
            manifestOut[std::to_string(index)] = entry;
            log::info("[GuestMode] Snapshot target '{}' does not exist on disk yet, recording as absent.", target.label);
            return true;
        }
        auto beforeHash = sha256::hashFile(target.realPath);
        if (beforeHash.empty()) { errOut = "could not hash source file: " + target.realPath.string(); return false; }

        fs::copy_file(target.realPath, myStagingPath, fs::copy_options::overwrite_existing, ec);
        if (ec) { errOut = "copy_file failed for " + target.realPath.string() + ": " + ec.message(); return false; }

        // Guard against the source changing mid-copy: re-hash the source now and require
        // it still matches what we hashed before copying, AND that the copy matches too.
        auto afterHash = sha256::hashFile(target.realPath);
        auto copyHash = sha256::hashFile(myStagingPath);
        if (beforeHash != afterHash) {
            errOut = "source file changed while snapshotting (race), aborting for safety: " + target.realPath.string();
            return false;
        }
        if (copyHash != beforeHash) {
            errOut = "copied snapshot does not match source hash: " + target.realPath.string();
            return false;
        }
        entry["existed"] = true;
        entry["sha256"] = copyHash;
    } else {
        if (!copyDirectoryRecursive(target.realPath, myStagingPath, errOut)) return false;
        std::string hashErr;
        auto manifest = hashDirectory(myStagingPath, hashErr);
        if (!hashErr.empty()) { errOut = hashErr; return false; }
        // Verify the staging copy against a fresh hash of the source directory taken now.
        std::string srcHashErr;
        auto srcManifest = hashDirectory(target.realPath, srcHashErr);
        if (!srcHashErr.empty()) { errOut = srcHashErr; return false; }
        if (srcManifest.dump(matjson::NO_INDENTATION) != manifest.dump(matjson::NO_INDENTATION)) {
            errOut = "source directory changed while snapshotting (race), aborting for safety: " + target.realPath.string();
            return false;
        }
        entry["existed"] = true;
        entry["files"] = manifest;
    }

    manifestOut[std::to_string(index)] = entry;
    return true;
}

OpResult GuestModeManager::enableGuestMode() {
    log::info("[GuestMode] ===== ENABLE requested: creating protected snapshot of current real data =====");

    std::error_code ec;
    fs::remove_all(snapshotDir(), ec); // clear any stale previous snapshot before making a fresh one
    fs::create_directories(snapshotDir(), ec);
    if (ec) {
        log::error("[GuestMode] Could not create snapshot directory: {}", ec.message());
        return { false, "Guest Mode could not safely protect all required data. Guest Mode has NOT been enabled." };
    }

    forceSaveNow();

    auto targets = buildTargetList();
    auto manifest = matjson::Value::object();
    auto targetsJson = matjson::Value::array();

    for (size_t i = 0; i < targets.size(); i++) {
        std::string err;
        log::info("[GuestMode] Snapshotting [{}] {} <- {}", i, targets[i].label, targets[i].realPath.string());
        if (!snapshotOne(targets[i], i, manifest, err)) {
            log::error("[GuestMode] SNAPSHOT FAILED for '{}': {}", targets[i].label, err);
            fs::remove_all(snapshotDir(), ec);
            return { false, "Guest Mode could not safely protect all required data. Guest Mode has NOT been enabled." };
        }
        auto t = matjson::Value::object();
        t["label"] = targets[i].label;
        t["real_path"] = targets[i].realPath.string();
        t["is_directory"] = targets[i].isDirectory;
        targetsJson.push(t);
    }

    // Re-read every staged file/dir back and verify hashes match what the manifest claims -
    // an actual read-back verification pass, not just trusting the copy step above.
    for (size_t i = 0; i < targets.size(); i++) {
        auto& entry = manifest[std::to_string(i)];
        if (!entry.contains("existed") || !entry["existed"].asBool().unwrapOr(false)) continue;

        auto stagingPath = snapshotDir() / (std::to_string(i) + (targets[i].isDirectory ? "_dir" : "_file"));
        if (!targets[i].isDirectory) {
            auto rehash = sha256::hashFile(stagingPath);
            if (rehash != entry["sha256"].asString().unwrapOrDefault()) {
                log::error("[GuestMode] VERIFICATION FAILED reading back snapshot for '{}'", targets[i].label);
                fs::remove_all(snapshotDir(), ec);
                return { false, "Guest Mode could not safely protect all required data. Guest Mode has NOT been enabled." };
            }
        } else {
            std::string err;
            if (!directoryMatchesManifest(stagingPath, entry["files"], err)) {
                log::error("[GuestMode] VERIFICATION FAILED reading back snapshot dir for '{}': {}", targets[i].label, err);
                fs::remove_all(snapshotDir(), ec);
                return { false, "Guest Mode could not safely protect all required data. Guest Mode has NOT been enabled." };
            }
        }
    }

    auto state = matjson::Value::object();
    state["guest_active"] = true;
    state["pending_restart"] = false;
    state["recovery_required"] = false;
    state["targets"] = targetsJson;
    state["manifest"] = manifest;
    state["snapshot_taken_at_unix"] = double(std::time(nullptr));

    if (!saveState(state)) {
        fs::remove_all(snapshotDir(), ec);
        return { false, "Guest Mode could not safely protect all required data. Guest Mode has NOT been enabled." };
    }

    m_recoveryRequired = false;
    log::info("[GuestMode] Snapshot created and verified successfully. Guest Mode is now ACTIVE.");
    return { true, "Guest Mode is now ON. Your real data is protected and will be restored automatically the instant you turn Guest Mode back OFF." };
}

// Loads target [index]'s staged snapshot file (already pre-restore-verified by the
// caller) into `dict` via GD's own DS_Dictionary compressed-save-file parser.
// Returns 1 = loaded, 0 = target didn't exist before Guest Mode (nothing to load,
// not an error), -1 = the file exists but failed to parse.
//
// IMPORTANT: DS_Dictionary::loadRootSubDictFromCompressedFile does NOT take an
// absolute path. Internally (confirmed against GD's own decompiled source) it does
// `CCFileUtils::sharedFileUtils()->getWritablePath() + path` before opening the file -
// i.e. it only ever accepts a path *relative to GD's save directory*. Passing our
// snapshot's absolute path made it concatenate into a garbled, nonexistent path,
// which is exactly why this failed (safely - it just returned false, no crash, no
// corruption). Our mod's own save dir happens to live inside GD's save dir
// (~/Library/Application Support/GeometryDash/geode/mods/<id>/...), so we can always
// express the snapshot path relative to dirs::getSaveDir() and it resolves correctly.
static int loadSnapshotDict(std::filesystem::path const& snapshotDir, matjson::Value const& manifest, size_t index, DS_Dictionary& dict) {
    auto& entry = manifest[std::to_string(index)];
    bool existed = entry.contains("existed") && entry["existed"].asBool().unwrapOr(false);
    if (!existed) return 0;
    auto stagingPath = snapshotDir / (std::to_string(index) + "_file");

    std::error_code ec;
    auto relPath = fs::relative(stagingPath, dirs::getSaveDir(), ec).generic_string();
    if (ec || relPath.empty() || relPath.rfind("..", 0) == 0) {
        // Should never happen given our mod's save dir is nested under GD's save dir,
        // but if it ever isn't (e.g. a future Geode change), fail safe rather than
        // pass a path we're not sure resolves correctly.
        log::error("[GuestMode] Could not express snapshot path relative to GD's save dir (got '{}') - refusing to attempt a live in-memory load.", relPath);
        return -1;
    }

    log::info("[GuestMode] Loading snapshot [{}] into a DS_Dictionary via relative path '{}' (base: {})", index, relPath, dirs::getSaveDir().string());
    if (!dict.loadRootSubDictFromCompressedFile(relPath.c_str())) {
        return -1;
    }
    return 1;
}

bool GuestModeManager::liveResetCoreManagers(matjson::Value const& manifest, std::string& errOut) {
    // Index 0 is always "GD core save (CCGameManager.dat)" and index 1 is always
    // "GD local levels (CCLocalLevels.dat)" - buildTargetList() always constructs
    // them in that fixed order, both at snapshot time and here at restore time.
    DS_Dictionary gmDict;
    int gmStatus = loadSnapshotDict(snapshotDir(), manifest, 0, gmDict);
    if (gmStatus == -1) {
        errOut = "could not parse the protected CCGameManager.dat snapshot as a save dictionary";
        return false;
    }
    if (gmStatus == 1) {
        log::info("[GuestMode] Live-resetting GameManager + GameStatsManager in-memory state from the protected snapshot (no restart needed)...");
        GameManager::sharedState()->dataLoaded(&gmDict);
        GameStatsManager::sharedState()->dataLoaded(&gmDict);
    }

    DS_Dictionary llDict;
    int llStatus = loadSnapshotDict(snapshotDir(), manifest, 1, llDict);
    if (llStatus == -1) {
        errOut = "could not parse the protected CCLocalLevels.dat snapshot as a save dictionary";
        return false;
    }
    if (llStatus == 1) {
        log::info("[GuestMode] Live-resetting GameLevelManager in-memory state from the protected snapshot (no restart needed)...");
        GameLevelManager::sharedState()->dataLoaded(&llDict);
    }

    log::info("[GuestMode] Live in-memory reset of GD's core save singletons completed successfully.");
    return true;
}

OpResult GuestModeManager::disableGuestMode(bool attemptLiveReset) {
    log::info("[GuestMode] ===== DISABLE requested: restoring protected data from snapshot =====");

    auto state = loadState();
    if (!state.contains("targets") || !state.contains("manifest")) {
        log::error("[GuestMode] No valid snapshot recorded in guardian_state.json - cannot safely restore!");
        m_recoveryRequired = true;
        state["recovery_required"] = true;
        saveState(state);
        return { false, "Guest Mode could not find a valid protected snapshot to restore from. Your data has NOT been touched, but manual recovery may be required. Please check the GuestMode save folder before playing further." };
    }

    auto targetsJson = state["targets"];
    auto manifest = state["manifest"];

    std::vector<ProtectedTarget> targets;
    for (auto& t : targetsJson) {
        ProtectedTarget pt;
        pt.label = t["label"].asString().unwrapOrDefault();
        pt.realPath = fs::path(t["real_path"].asString().unwrapOrDefault());
        pt.isDirectory = t["is_directory"].asBool().unwrapOr(false);
        targets.push_back(pt);
    }

    // First pass: verify every staged snapshot piece still matches its recorded hash
    // BEFORE we touch a single real file. If anything here is off, we abort completely.
    for (size_t i = 0; i < targets.size(); i++) {
        auto& entry = manifest[std::to_string(i)];
        if (!entry.contains("existed") || !entry["existed"].asBool().unwrapOr(false)) continue;

        auto stagingPath = snapshotDir() / (std::to_string(i) + (targets[i].isDirectory ? "_dir" : "_file"));
        if (!targets[i].isDirectory) {
            auto rehash = sha256::hashFile(stagingPath);
            if (rehash.empty() || rehash != entry["sha256"].asString().unwrapOrDefault()) {
                log::error("[GuestMode] Pre-restore verification FAILED for '{}': snapshot file is missing or corrupted. Aborting restore, keeping snapshot for manual recovery.", targets[i].label);
                m_recoveryRequired = true;
                state["recovery_required"] = true;
                saveState(state);
                return { false, "Guest Mode could not verify the protected snapshot before restoring. Nothing has been overwritten. Manual recovery required - the protected snapshot has been preserved." };
            }
        } else {
            std::string err;
            if (!directoryMatchesManifest(stagingPath, entry["files"], err)) {
                log::error("[GuestMode] Pre-restore verification FAILED for '{}': {}. Aborting restore, keeping snapshot for manual recovery.", targets[i].label, err);
                m_recoveryRequired = true;
                state["recovery_required"] = true;
                saveState(state);
                return { false, "Guest Mode could not verify the protected snapshot before restoring. Nothing has been overwritten. Manual recovery required - the protected snapshot has been preserved." };
            }
        }
    }

    // Second pass: actually restore each target, using an atomic swap where possible.
    std::error_code ec;
    for (size_t i = 0; i < targets.size(); i++) {
        auto& entry = manifest[std::to_string(i)];
        bool existed = entry.contains("existed") && entry["existed"].asBool().unwrapOr(false);
        auto stagingPath = snapshotDir() / (std::to_string(i) + (targets[i].isDirectory ? "_dir" : "_file"));
        auto& real = targets[i].realPath;

        log::info("[GuestMode] Restoring [{}] {} -> {}", i, targets[i].label, real.string());

        if (!targets[i].isDirectory) {
            if (!existed) {
                // It didn't exist before Guest Mode was turned on; remove it if guest play created it.
                fs::remove(real, ec);
                continue;
            }
            auto tmpPath = real;
            tmpPath += ".guestmode_restoring";
            fs::copy_file(stagingPath, tmpPath, fs::copy_options::overwrite_existing, ec);
            if (ec) {
                log::error("[GuestMode] RESTORE FAILED copying to temp for '{}': {}", targets[i].label, ec.message());
                m_recoveryRequired = true;
                state["recovery_required"] = true;
                saveState(state);
                return { false, "Guest Mode restore failed partway through. Manual recovery required - do not trust your current save file. The protected snapshot has been preserved." };
            }
            fs::rename(tmpPath, real, ec);
            if (ec) {
                log::error("[GuestMode] RESTORE FAILED renaming into place for '{}': {}", targets[i].label, ec.message());
                m_recoveryRequired = true;
                state["recovery_required"] = true;
                saveState(state);
                return { false, "Guest Mode restore failed partway through. Manual recovery required - do not trust your current save file. The protected snapshot has been preserved." };
            }
        } else {
            auto tmpDir = real;
            tmpDir += ".guestmode_restoring";
            std::string cpErr;
            if (!existed) {
                fs::remove_all(real, ec);
                continue;
            }
            if (!copyDirectoryRecursive(stagingPath, tmpDir, cpErr)) {
                log::error("[GuestMode] RESTORE FAILED staging directory for '{}': {}", targets[i].label, cpErr);
                m_recoveryRequired = true;
                state["recovery_required"] = true;
                saveState(state);
                return { false, "Guest Mode restore failed partway through. Manual recovery required - do not trust your current save file. The protected snapshot has been preserved." };
            }
            fs::remove_all(real, ec);
            fs::rename(tmpDir, real, ec);
            if (ec) {
                log::error("[GuestMode] RESTORE FAILED swapping directory into place for '{}': {}", targets[i].label, ec.message());
                m_recoveryRequired = true;
                state["recovery_required"] = true;
                saveState(state);
                return { false, "Guest Mode restore failed partway through. Manual recovery required - do not trust your current save file. The protected snapshot has been preserved." };
            }
        }
    }

    // Third pass: verify the real files now actually match the manifest.
    for (size_t i = 0; i < targets.size(); i++) {
        auto& entry = manifest[std::to_string(i)];
        bool existed = entry.contains("existed") && entry["existed"].asBool().unwrapOr(false);
        if (!existed) continue;

        if (!targets[i].isDirectory) {
            auto h = sha256::hashFile(targets[i].realPath);
            if (h != entry["sha256"].asString().unwrapOrDefault()) {
                log::error("[GuestMode] POST-RESTORE VERIFICATION FAILED for '{}'", targets[i].label);
                m_recoveryRequired = true;
                state["recovery_required"] = true;
                saveState(state);
                return { false, "Guest Mode restore completed but failed final verification. Manual recovery required - do not trust your current save file." };
            }
        } else {
            std::string err;
            if (!directoryMatchesManifest(targets[i].realPath, entry["files"], err)) {
                log::error("[GuestMode] POST-RESTORE VERIFICATION FAILED for '{}': {}", targets[i].label, err);
                m_recoveryRequired = true;
                state["recovery_required"] = true;
                saveState(state);
                return { false, "Guest Mode restore completed but failed final verification. Manual recovery required - do not trust your current save file." };
            }
        }
    }

    log::info("[GuestMode] Restore verified successfully. Files on disk now match the pre-Guest-Mode snapshot.");

    // Files are correct on disk at this point no matter what. Now try to also reset
    // GD's own live in-memory state so the user doesn't have to restart. This is only
    // attempted (and only safe) when the game is fully booted and running (the normal
    // user-triggered "turn Guest Mode off" case) - not during early-boot/crash recovery.
    bool liveResetOk = false;
    if (attemptLiveReset) {
        std::string liveErr;
        liveResetOk = liveResetCoreManagers(manifest, liveErr);
        if (!liveResetOk) {
            log::error("[GuestMode] Live in-memory reset FAILED ({}). Files on disk are still correct and safe, but falling back to requiring a restart so stale in-memory state can't leak back out.", liveErr);
        }
    }

    state["guest_active"] = false;
    state["pending_restart"] = !liveResetOk;
    state["recovery_required"] = false;
    saveState(state);
    m_recoveryRequired = false;

    if (liveResetOk) {
        return { true,
            "Guest Mode is OFF. Your stars, moons, orbs, diamonds, coins, level progress and attempts have been "
            "restored immediately - no restart needed.\n\n"
            "Note: BetterInfo/DeathTracker's on-screen numbers for a level you were just viewing may still show "
            "guest values until you leave and re-enter that level. Their underlying data files ARE already restored. "
            "If their displayed numbers still look wrong after re-entering a level, restart Geometry Dash to be safe." };
    }

    return { true,
        "Guest Mode has been turned OFF and your data has been restored and verified on disk.\n\n"
        "IMPORTANT: Geometry Dash keeps some of that data in memory while it's running, and it could not be safely "
        "reset live this time. Please FULLY QUIT and RESTART Geometry Dash now so the restored data is the only "
        "thing that ever gets saved again. Guest Mode will keep re-protecting your files in the meantime, but "
        "don't play until you've restarted." };
}

void GuestModeManager::onEarlyLaunch() {
    auto state = loadState();
    bool guestActive = state.contains("guest_active") && state["guest_active"].asBool().unwrapOr(false);
    bool recoveryRequired = state.contains("recovery_required") && state["recovery_required"].asBool().unwrapOr(false);

    if (recoveryRequired) {
        log::error("[GuestMode] guardian_state.json says RECOVERY REQUIRED from a previous session. Not touching real files automatically. User must resolve manually.");
        m_recoveryRequired = true;
        return;
    }

    if (guestActive) {
        log::warn("[GuestMode] guardian_state.json shows Guest Mode was ACTIVE when the game last closed (crash or force-quit while guest session was running). Restoring real data from the protected snapshot NOW, before anything else loads.");
        // false: this runs from $on_mod(Loaded), before GD's cocos2d/GD subsystems are
        // initialized - only pure file IO is safe here. GD will load these (now
        // correct) files fresh during its own normal boot right after this.
        auto result = disableGuestMode(false);
        if (!result.ok) {
            log::error("[GuestMode] Crash-recovery restore FAILED: {}", result.message);
            m_recoveryRequired = true;
        } else {
            log::info("[GuestMode] Crash-recovery restore succeeded. Real data is safe.");
        }
        return;
    }

    // pending_restart from a previous clean disable: this fresh launch IS the restart
    // that was asked for. Do a defense-in-depth re-verify/re-apply, then clear it.
    bool pendingRestart = state.contains("pending_restart") && state["pending_restart"].asBool().unwrapOr(false);
    if (pendingRestart) {
        log::info("[GuestMode] Fresh launch detected while 'pending_restart' was set. Re-applying restore once more as a safety net, then clearing the flag.");
        // false: same reasoning as above - this is early-boot, pure file IO only.
        auto result = disableGuestMode(false);
        if (!result.ok) {
            m_recoveryRequired = true;
        } else {
            state = loadState();
            state["pending_restart"] = false;
            saveState(state);
        }
    }
}

void GuestModeManager::onDataSaved() {
    auto state = loadState();
    bool pendingRestart = state.contains("pending_restart") && state["pending_restart"].asBool().unwrapOr(false);
    if (!pendingRestart) return;

    log::warn("[GuestMode] A save just happened while Guest Mode is OFF but pending a required restart. Re-applying the restore defensively in case that save re-introduced guest data.");
    // false: we're already in the "live reset didn't work, restart is required" fallback
    // state here - just keep the files safe defensively, don't retry the live reset.
    auto result = disableGuestMode(false);
    if (!result.ok) {
        log::error("[GuestMode] Defensive re-restore after a late save FAILED: {}", result.message);
    }
}

ProtectionState GuestModeManager::currentState() {
    if (m_recoveryRequired) return ProtectionState::RecoveryRequired;
    auto state = loadState();
    if (state.contains("recovery_required") && state["recovery_required"].asBool().unwrapOr(false)) {
        return ProtectionState::RecoveryRequired;
    }
    if (state.contains("guest_active") && state["guest_active"].asBool().unwrapOr(false)) {
        return ProtectionState::GuestActive;
    }
    return ProtectionState::Normal;
}

bool GuestModeManager::isPendingRestart() {
    auto state = loadState();
    return state.contains("pending_restart") && state["pending_restart"].asBool().unwrapOr(false);
}

// Tries a candidate filename against DS_Dictionary::loadRootSubDictFromCompressedFile.
// Pure read-only parse attempt - never calls dataLoaded(), never touches game state.
static void tryVariant(std::ostringstream& out, std::string const& label, std::string const& candidate) {
    DS_Dictionary dict;
    bool ok = dict.loadRootSubDictFromCompressedFile(candidate.c_str());
    unsigned int numKeys = ok ? dict.getNumKeys() : 0;
    log::info("[GuestMode][diag] {} = '{}': {}{}", label, candidate, ok ? "SUCCESS" : "FAILED",
        ok ? (", " + std::to_string(numKeys) + " keys") : "");
    out << label << " = '" << candidate << "': " << (ok ? "SUCCESS" : "FAILED");
    if (ok) out << " (" << numKeys << " keys)";
    out << "\n";
}

std::string GuestModeManager::runSaveFormatDiagnostics() {
    std::ostringstream out;

    // Ground truth: ask cocos2d itself what its writable path actually is, rather than
    // assuming it matches Geode's dirs::getSaveDir(). This is the authoritative value
    // DS_Dictionary::loadRootSubDictFromCompressedFile prefixes onto whatever filename
    // we pass it.
    auto cocosWritablePath = cocos2d::CCFileUtils::sharedFileUtils()->getWritablePath();
    auto geodeSaveDir = dirs::getSaveDir();
    log::info("[GuestMode][diag] cocos2d::CCFileUtils::getWritablePath() = '{}'", std::string(cocosWritablePath));
    log::info("[GuestMode][diag] Geode dirs::getSaveDir()               = '{}'", geodeSaveDir.string());
    out << "cocos2d writable path: '" << std::string(cocosWritablePath) << "'\n";
    out << "Geode save dir:        '" << geodeSaveDir.string() << "'\n\n";

    // Control tests: several filename variants against the REAL, live CCGameManager.dat
    // (known to exist and load fine at every normal boot). Whichever variant succeeds
    // tells us exactly how the prefixing actually works on this build.
    tryVariant(out, "Control 'CCGameManager.dat'", "CCGameManager.dat");
    tryVariant(out, "Control '/CCGameManager.dat'", "/CCGameManager.dat");
    tryVariant(out, "Control './CCGameManager.dat'", "./CCGameManager.dat");

    out << "\n";

    // Snapshot test: only if a snapshot currently exists on disk.
    std::error_code ec;
    auto stagingPath = snapshotDir() / "0_file";
    if (!fs::exists(stagingPath, ec)) {
        out << "No protected snapshot currently exists (Guest Mode hasn't been turned on since the last restore), so the snapshot-path tests were skipped.";
        log::info("[GuestMode][diag] No snapshot present at {}, skipping snapshot-path tests.", stagingPath.string());
        return out.str();
    }
    out << "Snapshot staging file: " << stagingPath.string() << "\n";

    auto relFromGeodeDir = fs::relative(stagingPath, geodeSaveDir, ec).generic_string();
    tryVariant(out, "Snapshot rel-to-Geode-dir", relFromGeodeDir);
    tryVariant(out, "Snapshot rel-to-Geode-dir w/ leading /", "/" + relFromGeodeDir);

    if (std::string(cocosWritablePath) != geodeSaveDir.string() && !std::string(cocosWritablePath).empty()) {
        std::error_code ec2;
        fs::path cocosDir{std::string(cocosWritablePath)};
        auto relFromCocosDir = fs::relative(stagingPath, cocosDir, ec2).generic_string();
        if (!ec2) {
            tryVariant(out, "Snapshot rel-to-cocos-dir", relFromCocosDir);
            tryVariant(out, "Snapshot rel-to-cocos-dir w/ leading /", "/" + relFromCocosDir);
        }
    }

    return out.str();
}

std::string GuestModeManager::currentStateDescription() {
    switch (currentState()) {
        case ProtectionState::Normal:
            if (isPendingRestart()) {
                return "Normal Mode (restored, but please restart Geometry Dash to fully apply it if you haven't yet)";
            }
            return "Normal Mode - your real data is being used directly.";
        case ProtectionState::GuestActive:
            return "Guest Mode ACTIVE - your real data is protected in a snapshot and will be restored the instant you turn Guest Mode off.";
        case ProtectionState::RecoveryRequired:
            return "RECOVERY REQUIRED - Guest Mode could not verify your data is safe. Do not assume your save is correct. Check the GuestMode save folder (Mods -> Guest Mode -> open save folder) and the Geode console log for details before playing further.";
    }
    return "Unknown";
}

}
