//! Agent loader — a `cdylib` injected into the Minecraft JVM.
//!
//! On load it starts a JVM health monitor and a TCP command server, and it
//! owns the lifecycle of the loaded jar (load / hot-reload / unload).

mod command;
mod jar;
mod jvm;
mod loader;
mod logging;
mod platform;
mod server;

use std::sync::atomic::{AtomicBool, Ordering};

use ctor::{ctor, dtor};
use log::info;

/// Cleared on shutdown; every background loop watches it to know when to stop.
static RUNNING: AtomicBool = AtomicBool::new(true);

/// Whether the agent is still running.
pub(crate) fn is_running() -> bool {
    RUNNING.load(Ordering::SeqCst)
}

/// Runs automatically when the agent library is loaded into the JVM process.
#[ctor]
fn agent_onload() {
    // File logging is set up once the first command reveals where to write it
    // (the injector's directory) — see `command::handle_connection`.
    info!("agent loader initialized");

    platform::install_signal_handlers();
    jvm::start_monitor();
    server::start();
}

/// JVMTI attach entry point. The HotSpot attach protocol (used on macOS) calls
/// this after `dlopen`ing the library; all real work already started in the
/// `#[ctor]`, so it only has to report success.
#[no_mangle]
pub extern "C" fn Agent_OnAttach(
    _vm: *mut std::ffi::c_void,
    _options: *const std::ffi::c_char,
    _reserved: *mut std::ffi::c_void,
) -> i32 {
    0 // JNI_OK
}

/// Runs automatically when the agent library is unloaded.
#[dtor]
fn agent_onunload() {
    shutdown();
}

/// Idempotent shutdown: stops the background loops and drops the loaded jar.
/// Safe to call from a signal handler, the JVM monitor or the dtor.
pub(crate) fn shutdown() {
    if !RUNNING.swap(false, Ordering::SeqCst) {
        return; // already shut down
    }
    info!("agent loader shutting down");
    jar::shutdown();
}
