//! Jar lifecycle: load, hot-reload and drop.
//!
//! Where DarkClient's original `library` module `dlopen`'d a native
//! `cdylib` and called its two `extern "C"` lifecycle symbols, this loads a
//! plain `.jar` through JNI instead: a fresh `URLClassLoader` is built for
//! it, parented to the live game class loader (see [`crate::loader`]) so the
//! jar can resolve `net.minecraft.*` / Fabric classes exactly as it would
//! running inside Fabric Loader itself, and its [`protocol::ENTRY_CLASS`]
//! entry point is loaded and (optionally) initialized.

use std::error::Error;
use std::path::{Path, PathBuf};
use std::sync::{Mutex, MutexGuard, OnceLock};
use std::thread;
use std::time::{Duration, SystemTime, UNIX_EPOCH};

use jni::objects::{GlobalRef, JClass, JObject, JString, JValue};
use jni::JNIEnv;
use log::{error, info, warn};
use protocol::ENTRY_CLASS;

use crate::{jvm, loader};

/// Internal result type — agent-side errors are only ever logged.
type Result<T> = std::result::Result<T, Box<dyn Error>>;

/// The currently loaded jar's entry class, if any. Keeping a `GlobalRef` to
/// the class also keeps its `URLClassLoader` alive (a class holds a strong
/// reference to the loader that defined it), so the jar stays resolvable
/// right up until the next one replaces it.
struct LoadedJar {
    entry_class: GlobalRef,
}

static LOADED_JAR: OnceLock<Mutex<Option<LoadedJar>>> = OnceLock::new();

/// How long a temporary jar copy is kept before deletion.
const TEMP_CLEANUP_DELAY: Duration = Duration::from_secs(5);

/// Locks the loaded-jar slot, recovering from a poisoned mutex rather than
/// panicking — a poisoned lock here would otherwise wedge the agent.
fn lock() -> MutexGuard<'static, Option<LoadedJar>> {
    LOADED_JAR
        .get_or_init(|| Mutex::new(None))
        .lock()
        .unwrap_or_else(|poisoned| {
            error!("loaded-jar mutex was poisoned; recovering");
            poisoned.into_inner()
        })
}

/// Hot-reloads the jar from `source`.
///
/// The file is copied to a uniquely named temporary path first, so the
/// original can be rebuilt on disk while this copy stays loaded.
pub fn reload(source: &Path) -> Result<()> {
    info!("reloading jar from {}", source.display());
    let temp = copy_to_temp(source)?;
    schedule_temp_cleanup(temp.clone());
    load(&temp)
}

/// Calls `shutdown()` on the loaded jar's entry class, if any, without
/// loading a replacement. Used during agent teardown, where the JVM is
/// already going away.
pub fn shutdown() {
    let Some(jar) = lock().take() else {
        return;
    };
    info!("jar dropped");
    let Some(vm) = jvm::current() else {
        return;
    };
    if let Ok(mut env) = vm.attach_current_thread_as_daemon() {
        call_optional(&mut env, &jar.entry_class, "shutdown");
    }
}

/// Replaces the loaded jar with the one at `path`.
///
/// The previous jar's `shutdown()` is called *before* the new one's
/// `initialize()`, so the old jar's hooks are gone before the new jar
/// installs its own. The whole swap holds the lock, so concurrent reloads
/// serialize safely.
fn load(path: &Path) -> Result<()> {
    if !path.exists() {
        return Err(format!("jar not found at {}", path.display()).into());
    }

    let vm = jvm::current().ok_or("no JVM detected in this process")?;
    let mut env = vm.attach_current_thread_as_daemon()?;

    let mut slot = lock();

    if let Some(old) = slot.take() {
        call_optional(&mut env, &old.entry_class, "shutdown");
        info!("previous jar unloaded");
    }

    info!("loading jar {}", path.display());
    let entry_class = match load_entry_class(&mut env, path) {
        Ok(class) => class,
        Err(e) => {
            // A failed JNI call leaves its Java exception pending; surface it
            // and clear it so later calls on this thread stay valid.
            let detail = take_exception(&mut env).unwrap_or_else(|| e.to_string());
            return Err(format!(
                "could not load {ENTRY_CLASS} from {}: {detail}",
                path.display()
            )
            .into());
        }
    };
    call_optional(&mut env, &entry_class, "initialize");

    *slot = Some(LoadedJar { entry_class });
    info!("jar loaded");
    Ok(())
}

/// Builds a `URLClassLoader` for `path` — parented to the live game class
/// loader when [`loader::discover_game_loader`] finds one, the system class
/// loader otherwise — and loads [`ENTRY_CLASS`] from it.
fn load_entry_class(env: &mut JNIEnv, path: &Path) -> Result<GlobalRef> {
    let url: JObject = file_url(env, path)?;
    let url_array: JObject = env.new_object_array(1, "java/net/URL", &url)?.into();

    let parent = match loader::discover_game_loader(env) {
        Some(loader) => loader,
        None => {
            let system = env
                .call_static_method(
                    "java/lang/ClassLoader",
                    "getSystemClassLoader",
                    "()Ljava/lang/ClassLoader;",
                    &[],
                )?
                .l()?;
            env.new_global_ref(system)?
        }
    };
    let parent_local: JObject = env.new_local_ref(parent.as_obj())?;

    let loader_class = env.find_class("java/net/URLClassLoader")?;
    let class_loader = env.new_object(
        loader_class,
        "([Ljava/net/URL;Ljava/lang/ClassLoader;)V",
        &[JValue::Object(&url_array), JValue::Object(&parent_local)],
    )?;

    let name: JObject = env.new_string(ENTRY_CLASS)?.into();
    let entry = env
        .call_method(
            &class_loader,
            "loadClass",
            "(Ljava/lang/String;)Ljava/lang/Class;",
            &[JValue::Object(&name)],
        )?
        .l()?;

    Ok(env.new_global_ref(entry)?)
}

/// `path` as a `java.net.URL`, via `new File(path).toURI().toURL()` — this
/// handles escaping correctly, unlike hand-building a `file:` string.
fn file_url<'local>(env: &mut JNIEnv<'local>, path: &Path) -> Result<JObject<'local>> {
    let path_str: JObject = env.new_string(path.to_string_lossy())?.into();
    let file_class = env.find_class("java/io/File")?;
    let file = env.new_object(
        file_class,
        "(Ljava/lang/String;)V",
        &[JValue::Object(&path_str)],
    )?;
    let uri = env
        .call_method(&file, "toURI", "()Ljava/net/URI;", &[])?
        .l()?;
    Ok(env
        .call_method(&uri, "toURL", "()Ljava/net/URL;", &[])?
        .l()?)
}

/// Calls a no-arg, `void`-returning static method on `class` by name,
/// tolerating its absence — the two lifecycle hooks on [`ENTRY_CLASS`] are
/// both optional, exactly like the native `initialize_client`/
/// `cleanup_client` symbols this replaces.
fn call_optional(env: &mut JNIEnv, class: &GlobalRef, method: &str) {
    let Ok(local) = env.new_local_ref(class.as_obj()) else {
        return;
    };
    let class = JClass::from(local);

    // A missing hook is fine; one that throws is not, so look it up first to
    // tell the two apart.
    if env.get_static_method_id(&class, method, "()V").is_err() {
        let _ = env.exception_clear();
        info!("{method} not found on entry class; skipping");
        return;
    }
    match env.call_static_method(&class, method, "()V", &[]) {
        Ok(_) => info!("called {method}"),
        Err(e) => {
            let detail = take_exception(env).unwrap_or_else(|| e.to_string());
            error!("{method} threw: {detail}");
        }
    }
}

/// Takes the pending Java exception, if any, returning its `toString()`.
fn take_exception(env: &mut JNIEnv) -> Option<String> {
    let exception = env.exception_occurred().ok().filter(|e| !e.is_null())?;
    let _ = env.exception_clear();
    let text = env
        .call_method(&exception, "toString", "()Ljava/lang/String;", &[])
        .ok()?
        .l()
        .ok()?;
    let text = JString::from(text);
    let java_str = env.get_string(&text).ok()?;
    Some(java_str.into())
}

/// Copies `source` to a uniquely named file in the system temp directory.
fn copy_to_temp(source: &Path) -> Result<PathBuf> {
    let file_name = source
        .file_name()
        .ok_or("jar path has no file name")?
        .to_string_lossy()
        .into_owned();

    // Nanosecond stamp keeps reloads within the same second from colliding.
    let stamp = SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_nanos())
        .unwrap_or(0);

    let mut temp = std::env::temp_dir();
    temp.push(format!("doxx_{stamp}_{file_name}"));

    std::fs::copy(source, &temp)?;
    info!("jar copied to {}", temp.display());
    Ok(temp)
}

/// Spawns a thread that deletes a temporary jar copy after a short delay.
fn schedule_temp_cleanup(temp: PathBuf) {
    thread::spawn(move || {
        thread::sleep(TEMP_CLEANUP_DELAY);
        if let Err(e) = std::fs::remove_file(&temp) {
            warn!("could not remove temporary jar {}: {e}", temp.display());
        }
    });
}
