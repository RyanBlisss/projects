# CLAUDE.md

Guidance for Claude Code when working in this repository.

## Overview

Doxx is a cross-platform (Linux / Windows / macOS) injector written in Rust. It injects an agent library into a running Minecraft JVM, which then loads a user-supplied `.jar` through JNI and hot-reloads it on demand. There is deliberately **no client in this repo** — the jar is the client. It derives from DarkClient (GPL-3.0) with that project's native `client` crate removed.

Cargo workspace of three crates: `protocol`, `injector`, `agent_loader`.

## Build & Commands

```bash
cargo build --release      # runtime artifacts: always release (LTO, opt-level "s")
cargo check --workspace    # fast loop
cargo test --workspace     # unit tests (protocol codec, process-discovery filter); no JVM needed
cargo fmt --all
cargo clippy --workspace
```

- `agent_loader` is a `cdylib` whose JNI symbols come from the host JVM at load time. `agent_loader/build.rs` handles the per-OS linking: `jvm.lib` on Windows (via `JAVA_HOME` / `JVM_LIB_DIR`, nightly toolchain was DarkClient's CI choice), `-undefined dynamic_lookup` on macOS, nothing on Linux.
- Cargo names the library `libagent_loader.so` / `libagent_loader.dylib` / `agent_loader.dll` (no `lib` prefix on Windows); `injector/src/inject.rs::library_file_name` accounts for that. The injector looks for it, and the jar, in the working directory then next to its own executable.
- `agent_loader` has `test = false` (a test binary can't link JNI symbols), so it is only verifiable by injecting into a JVM — see *Testing by hand*.

## Crates

- **`protocol/`** — shared contract: `SOCKET_ADDR` (`127.0.0.1:7878`), the `Command` enum with `encode`/`decode`, `ENTRY_CLASS` (`doxx.Entrypoint`), and a non-panicking file-logger helper.
- **`injector/`** — binary. `app.rs` is the UI-agnostic state machine shared by `gui/` (egui) and `tui.rs` (crossterm); `inject.rs` orchestrates; `platform/` holds the `AgentInjector` trait with `linux.rs` (ptrace-inject), `windows.rs` (dll-syringe) and `macos.rs`. CLI: `--list`, `--inject <pid>`, `--tui`, `--jar <path>`.
- **`agent_loader/`** — injected `cdylib`. A `#[ctor]` starts the TCP command server and a JVM health monitor. Modules: `server` (accept loop), `command` (dispatch), `jar` (load / hot-reload), `loader` (game class-loader discovery), `jvm` (JVM handle + monitor), `logging`, `platform` (signal handlers). It also exports `Agent_OnAttach`, which the macOS path needs.

## Injection & hot-reload flow

1. The injector gets `agent_loader` into the JVM: ptrace (Linux), `dll-syringe` (Windows), or the HotSpot attach protocol (macOS: write `.attach_pid<pid>`, `SIGQUIT`, then send `load` over the `.java_pid<pid>` UNIX socket — same user, no root).
2. The agent's `#[ctor]` binds `SOCKET_ADDR`.
3. The injector sends `Command::Reload { jar, config_dir }` (one tab-separated line). The agent logs to `config_dir` and exports it as `DOXX_CONFIG_DIR`.
4. `jar::reload` copies the jar to a unique temp file (so the original can be rebuilt), builds a `URLClassLoader` for it, loads `ENTRY_CLASS`, and calls `initialize()`.
5. Injecting again repeats step 3; `jar::load` calls the previous jar's `shutdown()` *before* the new one's `initialize()`.

`initialize()` / `shutdown()` are optional static `()V` methods, looked up with `GetStaticMethodID` so a missing hook is skipped while one that throws is logged with its exception text.

**Class loader**: Fabric and Forge run the game in an isolated loader, so a native-thread `FindClass` would see a dead duplicate of `Minecraft`. `loader::discover_game_loader` scans every thread's context loader for the one whose `Minecraft.getInstance()` is non-null and the jar's `URLClassLoader` is parented to it (falling back to the system loader). This assumes unobfuscated names (Minecraft 26.1+).

**macOS agent detection** has no cheap way to list another process's libraries, so `is_agent_loaded` probes the command port. The agent ignores connections that send nothing.

## Testing by hand

Build, then run a stand-in JVM and inject into it:

```bash
javac --release 17 -d out example/doxx/Entrypoint.java && jar -cf client.jar -C out .
# any Java process whose command line contains "minecraft" shows up in --list
./injector --inject <pid> --jar client.jar    # then check agent_loader.log
```

Linux and Windows backends are carried over from DarkClient unchanged; only macOS has been exercised end to end here.

## Logs

Written to the injector's working directory, nothing in `.minecraft`: `app.log` (injector), `agent_loader.log` (agent, created on the first command once the directory is known).
