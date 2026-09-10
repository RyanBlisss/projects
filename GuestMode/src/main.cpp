#include "GuestModeManager.hpp"

#include <Geode/Geode.hpp>
#include <Geode/loader/SettingV3.hpp>
#include <Geode/modify/AppDelegate.hpp>
#include <Geode/ui/GeodeUI.hpp>

using namespace geode::prelude;
using namespace guestmode;

// Reentrancy guard so that when we programmatically flip the "guest-mode" setting back
// to its previous value after a failure, we don't trigger our own listener again.
static bool g_applyingSettingProgrammatically = false;

static void showResultPopup(std::string const& title, OpResult const& result) {
    FLAlertLayer::create(
        title.c_str(),
        result.message,
        "OK"
    )->show();
}

// NOTE: the crash-recovery / pending-restart file check used to run here, in
// AppDelegate::applicationDidFinishLaunching. That's too late: by the time GD's own
// applicationDidFinishLaunching fires, Geode has already loaded and initialized every
// other mod (e.g. BetterInfo/DeathTracker), which may have already read their own
// still-guest-tainted files into memory before we ever got a chance to restore them.
// It now runs in $on_mod(Loaded) below instead: since this mod is "early-load": true
// in mod.json, that handler runs before non-early mods are loaded at all, so the pure
// file-IO restore there is guaranteed to finish before anything else can read a stale
// file. See $on_mod(Loaded) below.
struct GuestModeEarlyHook : Modify<GuestModeEarlyHook, AppDelegate> {
    void trySaveGame(bool p0) {
        AppDelegate::trySaveGame(p0);
        // Defense-in-depth: if we're still waiting on the user to restart after a
        // Guest Mode OFF, re-apply the restore after every save so a late guest-tainted
        // autosave can't silently creep back in before the restart happens.
        GuestModeManager::get().onDataSaved();
    }
};

$on_mod(Loaded) {
    // This mod is "early-load": true, so this runs before Geode loads non-early mods
    // like BetterInfo/DeathTracker. Do the crash-recovery / pending-restart file check
    // FIRST, before anything else, so those mods can never read a stale, guest-tainted
    // file. This is pure filesystem work only - GD's own cocos2d/GD subsystems aren't
    // initialized yet at this point, so nothing here may touch GameManager and friends.
    log::info("[GuestMode] Mod loaded (early). Running crash-safety check before any other mod loads.");
    GuestModeManager::get().onEarlyLaunch();

    listenForSettingChanges<bool>("guest-mode", [](bool value) {
        if (g_applyingSettingProgrammatically) return;

        if (value) {
            auto proceed = [](){
                auto result = GuestModeManager::get().enableGuestMode();
                if (!result.ok) {
                    g_applyingSettingProgrammatically = true;
                    Mod::get()->setSettingValue("guest-mode", false);
                    g_applyingSettingProgrammatically = false;
                }
                showResultPopup(result.ok ? "Guest Mode Enabled" : "Guest Mode NOT Enabled", result);
            };

            geode::createQuickPopup(
                "Enable Guest Mode?",
                "Guest Mode creates a protected snapshot of your current data. "
                "Changes made during the guest session will be discarded the instant "
                "you turn Guest Mode back off.",
                "Cancel", "Enable",
                [proceed](auto, bool btn2) {
                    if (btn2) {
                        proceed();
                    } else {
                        g_applyingSettingProgrammatically = true;
                        Mod::get()->setSettingValue("guest-mode", false);
                        g_applyingSettingProgrammatically = false;
                    }
                }
            );
        } else {
            // true: this fires from a live, fully-booted game (the user just flipped
            // the setting in the mod menu), so it's safe to attempt the in-memory
            // live reset and skip requiring a restart.
            auto result = GuestModeManager::get().disableGuestMode(true);
            showResultPopup(result.ok ? "Guest Mode Disabled" : "Guest Mode Restore FAILED", result);
            if (!result.ok) {
                // Force the setting back to "on" to make it visually obvious something
                // is wrong rather than silently pretending we're back to normal.
                g_applyingSettingProgrammatically = true;
                Mod::get()->setSettingValue("guest-mode", true);
                g_applyingSettingProgrammatically = false;
            }
        }
    });

    ButtonSettingPressedEventV3(Mod::get(), "guest-mode-actions").listen([](std::string_view key) {
        if (key == "check-status") {
            FLAlertLayer::create(
                "Guest Mode Status",
                GuestModeManager::get().currentStateDescription(),
                "OK"
            )->show();
        } else if (key == "run-diagnostics") {
            // Read-only: never touches a real file or calls dataLoaded(). Safe to run
            // any time, in any state. Full detail also goes to the Geode log.
            FLAlertLayer::create(
                "Save-Format Diagnostics",
                GuestModeManager::get().runSaveFormatDiagnostics(),
                "OK"
            )->show();
        }
        return ListenerResult::Propagate;
    }).leak();
}
