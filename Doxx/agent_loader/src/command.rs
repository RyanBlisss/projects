//! Command parsing and dispatch for a single client connection.

use std::io::{BufRead, BufReader};
use std::net::TcpStream;
use std::time::Duration;

use log::{error, info};
use protocol::Command;

use crate::{jar, logging};

/// Maximum time spent waiting for a command line before giving up.
const READ_TIMEOUT: Duration = Duration::from_secs(5);

/// Reads one command off `stream` and executes it. Runs on its own thread,
/// so a slow reload never blocks later connections.
pub fn handle_connection(stream: TcpStream) {
    let _ = stream.set_read_timeout(Some(READ_TIMEOUT));

    let mut reader = BufReader::new(stream);
    let mut line = String::new();
    if let Err(e) = reader.read_line(&mut line) {
        error!("failed to read command: {e}");
        return;
    }

    // A connection that sends nothing is the injector probing whether the
    // agent is already present — not an error.
    if line.trim().is_empty() {
        return;
    }

    match Command::decode(&line) {
        Ok(Command::Reload {
            jar: path,
            config_dir,
        }) => {
            // The injector's working directory is where this agent keeps its
            // own files — set up logging there (keeping `.minecraft` clean)
            // and hand it to the jar, in case it wants to keep a config file
            // outside the game directory too.
            if !config_dir.as_os_str().is_empty() {
                logging::init(&config_dir);
                std::env::set_var("DOXX_CONFIG_DIR", &config_dir);
            }
            info!("reload command received: {}", path.display());
            if let Err(e) = jar::reload(&path) {
                error!("reload failed: {e}");
            }
        }
        Err(e) => error!("ignoring invalid command {:?}: {e}", line.trim()),
    }
}
