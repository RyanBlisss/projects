//! High-level injection orchestration.
//!
//! Injects the agent into the target process (platform-specific) and then
//! tells it, over the localhost TCP channel, to load or hot-reload the jar.

use std::io::Write;
use std::net::TcpStream;
use std::path::{Path, PathBuf};
use std::thread;
use std::time::{Duration, Instant};

use log::info;
use protocol::{Command, SOCKET_ADDR};

use crate::platform::{AgentInjector, InjectError, PlatformInjector};

/// Base name of the agent library shipped alongside the injector.
const AGENT_BASE: &str = "libagent_loader";

/// Total time to keep retrying the connection to the freshly started agent.
const CONNECT_DEADLINE: Duration = Duration::from_secs(5);
/// Timeout of a single connection attempt within that deadline.
const CONNECT_ATTEMPT_TIMEOUT: Duration = Duration::from_millis(500);
/// Pause between connection attempts.
const CONNECT_RETRY_PAUSE: Duration = Duration::from_millis(100);
/// Timeout for writing the command once connected.
const WRITE_TIMEOUT: Duration = Duration::from_secs(2);

/// Injects the agent into `pid` (unless already present) and tells it to
/// (re)load `jar`. Blocking — callers run it off the UI thread.
pub fn inject(pid: u32, jar: &Path) -> Result<(), InjectError> {
    let injector = PlatformInjector;

    let agent_file = library_file_name(AGENT_BASE);
    let agent_path = locate_file(Path::new(&agent_file))
        .ok_or_else(|| InjectError::LibraryMissing(agent_file.clone()))?;
    let jar_path = locate_file(jar).ok_or_else(|| InjectError::JarMissing(jar.to_path_buf()))?;

    if injector.is_agent_loaded(pid, &agent_file) {
        info!("agent already present in pid {pid}; reloading jar only");
    } else {
        injector.inject(pid, &agent_path)?;
    }

    send_reload(&jar_path)
}

/// Connects to the agent's command server and sends a [`Command::Reload`].
fn send_reload(jar: &Path) -> Result<(), InjectError> {
    let absolute = std::path::absolute(jar).map_err(InjectError::Path)?;
    // The agent keeps its log in the directory the injector runs from.
    let config_dir = std::env::current_dir().map_err(InjectError::Path)?;

    let mut stream = connect_with_retry()?;
    let _ = stream.set_write_timeout(Some(WRITE_TIMEOUT));

    let command = Command::Reload {
        jar: absolute,
        config_dir,
    }
    .encode();
    info!("sending command: {command}");
    stream
        .write_all(command.as_bytes())
        .map_err(InjectError::Send)?;
    Ok(())
}

/// Repeatedly tries to connect until [`CONNECT_DEADLINE`] elapses — this
/// covers the short window between injecting the agent and its TCP server
/// becoming reachable, without a blind fixed sleep.
fn connect_with_retry() -> Result<TcpStream, InjectError> {
    let deadline = Instant::now() + CONNECT_DEADLINE;
    loop {
        match TcpStream::connect_timeout(&SOCKET_ADDR, CONNECT_ATTEMPT_TIMEOUT) {
            Ok(stream) => return Ok(stream),
            Err(source) => {
                if Instant::now() >= deadline {
                    return Err(InjectError::Connect {
                        addr: SOCKET_ADDR,
                        source,
                    });
                }
                thread::sleep(CONNECT_RETRY_PAUSE);
            }
        }
    }
}

/// `libfoo` → `libfoo.so` / `libfoo.dll` / `libfoo.dylib` for the host OS.
///
/// Rust's `cdylib` output name is `libfoo.so` / `libfoo.dylib` on Unix but
/// plain `foo.dll` on Windows, hence the prefix is only kept off Windows.
fn library_file_name(base: &str) -> String {
    let base = if cfg!(windows) {
        base.strip_prefix("lib").unwrap_or(base)
    } else {
        base
    };
    format!("{base}.{}", std::env::consts::DLL_EXTENSION)
}

/// Resolves `path` to an existing file: as given (absolute, or relative to
/// the working directory) first, then next to the injector executable.
fn locate_file(path: &Path) -> Option<PathBuf> {
    if path.is_file() {
        return Some(path.to_path_buf());
    }
    if path.is_absolute() {
        return None;
    }
    let beside_exe = std::env::current_exe().ok()?.parent()?.join(path);
    beside_exe.is_file().then_some(beside_exe)
}
