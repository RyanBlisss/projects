//! Platform abstraction for process discovery and agent injection.
//!
//! Each OS provides an [`AgentInjector`] implementation: `ptrace` on Linux,
//! `dll-syringe` on Windows and the HotSpot attach protocol on macOS.

mod discovery;

#[cfg(target_os = "linux")]
#[path = "linux.rs"]
mod imp;
#[cfg(target_os = "windows")]
#[path = "windows.rs"]
mod imp;
#[cfg(not(any(target_os = "linux", target_os = "windows")))]
#[path = "macos.rs"]
mod imp;

pub use discovery::{find_minecraft_processes, ProcessInfo};
pub use imp::PlatformInjector;

use std::error::Error;
use std::net::SocketAddr;
use std::path::Path;

use thiserror::Error;

/// A boxed, thread-safe source error. Lets each platform funnel its own
/// backend error type (ptrace, dll-syringe, …) into [`InjectError`] without
/// the abstraction depending on those crates.
pub type BoxError = Box<dyn Error + Send + Sync>;

/// Everything that can go wrong while injecting the agent and triggering a
/// jar load. `Send + Sync` so it can be returned from a worker thread.
#[derive(Debug, Error)]
pub enum InjectError {
    /// The target process disappeared before injection could start.
    #[error("process {0} is no longer running")]
    ProcessGone(u32),
    /// Attaching to the target process failed.
    #[error("could not attach to process {pid}: {source}")]
    Attach { pid: u32, source: BoxError },
    /// The platform backend failed to map the agent library in.
    #[error("agent injection failed: {0}")]
    Inject(BoxError),
    /// The agent library could not be found on disk.
    #[error("library not found next to the injector or in the working directory: {0}")]
    LibraryMissing(String),
    /// The jar to load could not be found on disk.
    #[error("jar not found: {}", .0.display())]
    JarMissing(std::path::PathBuf),
    /// The agent's command server could not be reached.
    #[error("could not reach the agent on {addr}: {source}")]
    Connect {
        addr: SocketAddr,
        source: std::io::Error,
    },
    /// Writing the command to the agent failed.
    #[error("failed to send the reload command: {0}")]
    Send(std::io::Error),
    /// An absolute path could not be resolved.
    #[error("could not resolve an absolute library path: {0}")]
    Path(std::io::Error),
}

/// Platform-specific agent injection. One implementation per OS.
pub trait AgentInjector {
    /// Whether a shared library named `agent_file` is already mapped into
    /// the process `pid`.
    fn is_agent_loaded(&self, pid: u32, agent_file: &str) -> bool;

    /// Injects the agent shared library at `agent_path` into `pid`.
    fn inject(&self, pid: u32, agent_path: &Path) -> Result<(), InjectError>;
}

/// Whether the current process holds the privileges injection requires.
pub fn is_elevated() -> bool {
    imp::is_elevated()
}
