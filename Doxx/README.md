# Doxx

A cross-platform injector that loads a `.jar` into a running Minecraft (Java Edition) JVM and hot-reloads it on demand. It is the injection half of DarkClient with the native client removed — what runs inside the game is whatever jar you point it at.

| Platform | How the agent gets into the JVM |
|----------|---------------------------------|
| Linux    | `ptrace` (needs root) |
| Windows  | `dll-syringe` (needs Administrator) |
| macOS    | HotSpot attach protocol (same user, no root) |

## Build

Needs a recent Rust toolchain and a JDK (Windows also needs `jvm.lib`, found through `JAVA_HOME` or `JVM_LIB_DIR`).

```bash
cargo build --release
```

This produces `target/release/injector` and `target/release/libagent_loader.{so,dylib}` (`agent_loader.dll` on Windows). Keep the two together.

## Use

```bash
./injector                     # GUI
./injector --tui               # terminal UI
./injector --list              # list Minecraft processes
./injector --inject <pid>      # headless
./injector --jar path/to/client.jar ...   # which jar to load (default: client.jar)
```

Start Minecraft, run the injector (`sudo` on Linux, as Administrator on Windows), pick the process and inject. Injecting again hot-reloads the jar.

The jar may be given as an absolute path, relative to the working directory, or placed next to the injector. Logs (`app.log`, `agent_loader.log`) go to the injector's working directory, never into `.minecraft`.

## Writing the jar

The jar must contain a class named `doxx.Entrypoint` with two optional static methods:

```java
package doxx;

public final class Entrypoint {
    public static void initialize() { /* jar just loaded */ }
    public static void shutdown()   { /* jar is being replaced or the agent is stopping */ }
}
```

The jar runs in its own `URLClassLoader`, parented to the loader that owns the live game (Fabric's `KnotClassLoader`, Forge's `TransformingClassLoader`, or vanilla's), so it can reference `net.minecraft.*` directly. `initialize()` runs on an agent thread, not the render thread. `DOXX_CONFIG_DIR` is set to the injector's working directory.

[`example/`](example) is a minimal jar. Build it with:

```bash
javac --release 17 -d out example/doxx/Entrypoint.java && jar -cf client.jar -C out .
```

## Layout

- `protocol/` — the injector ⇆ agent contract: command wire format, socket address, entry class name.
- `injector/` — the GUI / TUI / CLI and the per-OS injection backends.
- `agent_loader/` — the library injected into the JVM: command server, JVM monitor, jar loader.

## Caveats

- macOS: if the JVM's hardened runtime enforces library validation, it will refuse an unsigned dylib. A locally built, ad-hoc-signed dylib works with Homebrew and most distributed JDKs.
- Only one JVM at a time can host the agent (the command port, `127.0.0.1:7878`, is fixed).

Derived from [DarkClient](https://github.com/TheDarkSword/DarkClient) and licensed GPL-3.0.
