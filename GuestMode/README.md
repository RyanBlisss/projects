# Guest Mode

A Geode mod for Geometry Dash 2.2 (macOS) that lets a guest play normally on your
computer, then discards everything from that session the instant Guest Mode is turned
back off.

## What it protects

- `CCGameManager.dat` (stars, moons, diamonds, orbs, coins, icon unlocks, most global
  progression)
- `CCLocalLevels.dat` (local level list, practice progress, official-level caching)
- The whole `cvolton.betterinfo` mod save folder, if that mod is installed (completion
  history, attempt counts, first/last-played timestamps, plus its UI cache files)
- The whole `elohmrow.death_tracker` mod save folder, if that mod is installed
  (per-level deaths/runs/sessions/backups), including its custom "Save Path" setting
  location if the user has pointed it somewhere else

## How it works

1. **Enable**: forces `AppDelegate::trySaveGame()`, which is Geode's own hook point
   that flushes GD's core save AND any mod listening for the `DataSaved` event
   (BetterInfo does) to disk right now - capturing the true *live* state, not a stale
   on-disk copy, even if real play already happened earlier in the session. It then
   copies every protected file/folder into `<mod save dir>/protected_snapshot/`,
   re-reads every copy back and SHA-256-verifies it against the source before
   considering Guest Mode "on". If anything fails, nothing is enabled.
2. **Guest plays normally.** No interception, no frozen stats - real gameplay,
   real autosaves.
3. **Disable**: copies every protected file/folder back from the snapshot,
   verifies the restore with SHA-256 hashes, and only then reports success. GD keeps
   the core save managers in memory for the whole process, so a game **restart is
   required** to guarantee nothing guest-tainted gets saved again - the mod says so
   explicitly and keeps re-applying the restore defensively (via the same `DataSaved`
   hook) until you do.
4. **Crash safety**: a small `guardian_state.json` marker in this mod's own save
   folder records whether a guest session was left open. It's checked before anything
   else on every launch; if GD crashed or was force-quit while Guest Mode was on, the
   restore runs immediately, before any other code can read the tainted files.
5. If anything can't be verified at any step, the mod refuses to proceed and marks
   itself "Recovery Required" rather than guessing.

## Known limitations (be aware of these)

- Toggling Guest Mode off does **not** instantly reset GD's in-memory state - a
  restart is required, and is enforced through repeated warnings/re-restores rather
  than silently trusting memory.
- DeathTracker's own in-progress "current session" object is only written to disk on
  its own schedule (not necessarily every single frame); an extremely small window
  around the very instant you flip Guest Mode on could in theory miss the last few ms
  of that mod's own live session bookkeeping. Everything already flushed to its
  per-level files is protected. This was not something that could be fully eliminated
  without either restarting GD before every toggle-on, or making guesses about
  DeathTracker's private internals - it was left as a known, minor, explicitly
  documented gap rather than papered over.
- This was built, statically investigated, and tested against disposable data and unit
  logic. It has **not** been exercised against a live, running GD session - that needs
  to be done by hand. See the completion report for the exact test plan.
