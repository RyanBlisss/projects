//! Shared IPC contract between the `injector` and the `agent_loader`.
//!
//! The two processes speak a tiny line-based protocol over a localhost TCP
//! socket. Keeping the wire format, the socket address and the logger setup
//! in a single crate stops the two ends from silently drifting apart.

mod command;
mod logging;

pub use command::{Command, ProtocolError};
pub use logging::{init_file_logger, LoggerError};

use std::net::{IpAddr, Ipv4Addr, SocketAddr};

/// Address the `agent_loader` command server binds and the `injector`
/// connects to. Localhost-only by design — the channel is never exposed off
/// the machine.
pub const SOCKET_ADDR: SocketAddr = SocketAddr::new(IpAddr::V4(Ipv4Addr::LOCALHOST), 7878);

/// Binary name of the jar's entry point class. The jar `agent_loader` loads
/// must declare a class with this exact name, exposing two optional static
/// methods:
///
/// - `public static void initialize()` — called right after the jar loads.
/// - `public static void shutdown()` — called before the jar is dropped,
///   either on hot-reload (before the next jar loads) or on agent teardown.
///
/// Both are optional: a missing method is skipped rather than treated as an
/// error (checked with a plain `GetStaticMethodID` lookup, not reflection).
///
/// Dotted (`ClassLoader.loadClass` form), not slash-separated — the loader
/// looks this class up through `URLClassLoader.loadClass`, a Java-level call
/// that takes a binary name with dots, not a JNI internal name.
pub const ENTRY_CLASS: &str = "doxx.Entrypoint";
