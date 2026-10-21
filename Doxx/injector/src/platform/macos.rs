//! macOS agent injection via the HotSpot attach protocol.
//!
//! Mach-level injection (`task_for_pid` + a remote thread) is blocked by SIP
//! and hardened runtime on most processes, so this goes through the JVM's own
//! front door instead — the same mechanism `jcmd` and `jattach` use:
//!
//! 1. Create a `.attach_pid<pid>` trigger file and send the JVM `SIGQUIT`;
//!    HotSpot then opens a UNIX socket `.java_pid<pid>`.
//! 2. Send it a `load` command naming the agent library; the JVM `dlopen`s
//!    it, which runs the agent's `#[ctor]` exactly as on Linux and Windows.
//!
//! Only the same user is needed — no root. The one place this can fail is a
//! JVM whose hardened runtime enforces library validation, which refuses to
//! load an unsigned dylib.

use std::ffi::CStr;
use std::io::{Read, Write};
use std::net::TcpStream;
use std::os::unix::net::UnixStream;
use std::path::{Path, PathBuf};
use std::thread;
use std::time::{Duration, Instant};

use log::{info, warn};
use protocol::SOCKET_ADDR;

use super::{AgentInjector, InjectError};

/// How long to wait for the JVM to open its attach socket after `SIGQUIT`.
const SOCKET_DEADLINE: Duration = Duration::from_secs(5);
/// Pause between checks for the attach socket.
const SOCKET_POLL: Duration = Duration::from_millis(50);
/// Timeout when probing whether an agent already answers on its port.
const PROBE_TIMEOUT: Duration = Duration::from_millis(200);

/// Injects shared libraries into a JVM through the attach protocol.
#[derive(Debug, Default)]
pub struct PlatformInjector;

impl AgentInjector for PlatformInjector {
    /// An agent is "loaded" when something already answers on its command
    /// port — there is no cheap, permission-free way to list another
    /// process's mapped libraries on macOS.
    fn is_agent_loaded(&self, _pid: u32, _agent_file: &str) -> bool {
        TcpStream::connect_timeout(&SOCKET_ADDR, PROBE_TIMEOUT).is_ok()
    }

    fn inject(&self, pid: u32, agent_path: &Path) -> Result<(), InjectError> {
        if !process_exists(pid) {
            return Err(InjectError::ProcessGone(pid));
        }

        let socket = match find_socket(pid) {
            Some(socket) => socket,
            None => trigger_attach_listener(pid)?,
        };

        let agent = std::path::absolute(agent_path).map_err(InjectError::Path)?;
        send_load(&socket, &agent)?;
        info!("agent injected into pid {pid}");
        Ok(())
    }
}

/// Whether the attach protocol needs elevated rights here: it does not — a
/// JVM only accepts attaches from its own user, so any user can do it.
pub fn is_elevated() -> bool {
    true
}

fn process_exists(pid: u32) -> bool {
    // SAFETY: signal 0 only checks that the process exists and is signalable.
    let alive = unsafe { libc::kill(pid as libc::pid_t, 0) } == 0;
    alive || std::io::Error::last_os_error().raw_os_error() == Some(libc::EPERM)
}

/// Directories HotSpot may use for its attach files, most likely first: the
/// per-user temp directory, then `/tmp`.
fn attach_dirs() -> Vec<PathBuf> {
    let mut dirs = Vec::new();
    let mut buf = [0 as libc::c_char; libc::PATH_MAX as usize];
    // SAFETY: `buf` is valid for `buf.len()` bytes; `confstr` NUL-terminates.
    let written =
        unsafe { libc::confstr(libc::_CS_DARWIN_USER_TEMP_DIR, buf.as_mut_ptr(), buf.len()) };
    if written > 0 {
        // SAFETY: `confstr` wrote a NUL-terminated string into `buf`.
        let dir = unsafe { CStr::from_ptr(buf.as_ptr()) };
        dirs.push(PathBuf::from(dir.to_string_lossy().into_owned()));
    }
    dirs.push(PathBuf::from("/tmp"));
    dirs
}

/// The JVM's attach socket for `pid`, if it already exists.
fn find_socket(pid: u32) -> Option<PathBuf> {
    attach_dirs()
        .into_iter()
        .map(|dir| dir.join(format!(".java_pid{pid}")))
        .find(|path| path.exists())
}

/// Wakes the JVM's attach listener (trigger file + `SIGQUIT`) and waits for
/// its socket to appear.
fn trigger_attach_listener(pid: u32) -> Result<PathBuf, InjectError> {
    let attach_error = |reason: String| InjectError::Attach {
        pid,
        source: reason.into(),
    };

    // HotSpot looks for the trigger file in the target's working directory
    // and then its temp directory; we cannot read the former, so drop one in
    // each candidate temp directory.
    let triggers: Vec<PathBuf> = attach_dirs()
        .into_iter()
        .map(|dir| dir.join(format!(".attach_pid{pid}")))
        .filter(|path| std::fs::File::create(path).is_ok())
        .collect();
    if triggers.is_empty() {
        return Err(attach_error(
            "could not create the attach trigger file".into(),
        ));
    }

    // SAFETY: plain `kill(2)` on a pid we just verified exists.
    let signalled = unsafe { libc::kill(pid as libc::pid_t, libc::SIGQUIT) } == 0;
    let result = if signalled {
        wait_for_socket(pid)
    } else {
        Err(attach_error(format!(
            "could not signal the process: {}",
            std::io::Error::last_os_error()
        )))
    };

    for trigger in triggers {
        let _ = std::fs::remove_file(trigger);
    }
    result
}

fn wait_for_socket(pid: u32) -> Result<PathBuf, InjectError> {
    let deadline = Instant::now() + SOCKET_DEADLINE;
    while Instant::now() < deadline {
        if let Some(socket) = find_socket(pid) {
            return Ok(socket);
        }
        thread::sleep(SOCKET_POLL);
    }
    Err(InjectError::Attach {
        pid,
        source: "the JVM never opened its attach socket (is it a HotSpot JVM \
                 running without -XX:+DisableAttachMechanism?)"
            .into(),
    })
}

/// Sends the `load` command and checks the JVM's verdict.
fn send_load(socket: &Path, agent: &Path) -> Result<(), InjectError> {
    let fail = |reason: String| InjectError::Inject(reason.into());

    let mut stream = UnixStream::connect(socket)
        .map_err(|e| fail(format!("could not connect to {}: {e}", socket.display())))?;

    // Protocol: version, command, then three NUL-terminated arguments —
    // library, "is an absolute path", options.
    let request = format!("1\0load\0{}\0true\0\0", agent.display());
    stream
        .write_all(request.as_bytes())
        .map_err(|e| fail(format!("could not send the load command: {e}")))?;

    let mut response = String::new();
    stream
        .read_to_string(&mut response)
        .map_err(|e| fail(format!("could not read the JVM's reply: {e}")))?;

    let (status, message) = response.split_once('\n').unwrap_or((response.as_str(), ""));
    if status.trim() == "0" {
        Ok(())
    } else {
        warn!("JVM rejected the agent: {response:?}");
        Err(fail(format!(
            "the JVM refused to load the agent: {}",
            message.trim()
        )))
    }
}
