use crate::Task;
use crate::layout::LOG_DIRECTORY;
use std::fs::{self, File, OpenOptions};
use std::io::{self, Write};
use std::path::{Path, PathBuf};
use std::sync::Mutex;
use std::time::{SystemTime, UNIX_EPOCH};

const LIMIT: u64 = 64 * 1024;

/// Diagnostics are best-effort. Only stage, event and the shortened content
/// identity are recorded; no private paths, URLs, headers or user names.
pub(crate) struct Trace {
    directory: PathBuf,
    lock: Mutex<()>,
}

impl Trace {
    pub(crate) fn new(root: &Path) -> Self {
        Self { directory: root.join(LOG_DIRECTORY), lock: Mutex::new(()) }
    }

    pub(crate) fn write(&self, token: &str, task: Task, event: &'static str) {
        if let Ok(_guard) = self.lock.lock() {
            let _ = self.append(token, task, event);
        }
    }

    pub(crate) fn write_failure(&self, token: &str, task: Task, event: &'static str, errno: Option<i32>) {
        if let Ok(_guard) = self.lock.lock() {
            match errno {
                Some(code) => {
                    let _ = self.append(token, task, &format!("{event} errno={code}"));
                }
                None => {
                    let _ = self.append(token, task, event);
                }
            }
        }
    }

    fn append(&self, token: &str, task: Task, event: &str) -> io::Result<()> {
        fs::create_dir_all(&self.directory)?;
        let path = self.directory.join("cn-downloads.log");
        if fs::metadata(&path).is_ok_and(|meta| meta.len() >= LIMIT) {
            fs::rename(&path, self.directory.join("cn-downloads.previous.log"))?;
        }
        let mut file: File = OpenOptions::new().create(true).append(true).open(path)?;
        let now = SystemTime::now().duration_since(UNIX_EPOCH).unwrap_or_default().as_secs();
        writeln!(file, "{now} {} {task:?} {event}", &token[..16])
    }
}
