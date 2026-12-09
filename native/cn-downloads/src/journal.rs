use crate::model::{DownloadSpec, Intent, Job, Lease, Queue, Receipt, Stage, Task};
use fs2::FileExt;
use std::collections::{BTreeMap, BTreeSet};
use std::fs::{self, File, OpenOptions};
use std::io::{self, BufReader, Write};
use std::path::{Path, PathBuf};
use tempfile::NamedTempFile;
use thiserror::Error;

#[derive(Debug, Error)]
pub enum JournalError {
    #[error("could not access download journal: {0}")]
    Io(#[from] io::Error),
    #[error("could not decode download journal: {0}")]
    Json(#[from] serde_json::Error),
    #[error("invalid download metadata")]
    InvalidSpec,
    #[error("unsupported or inconsistent download record: {0}")]
    InvalidRecord(String),
    #[error("no journal entry owns this operation")]
    UnknownTask,
    #[error("this operation no longer owns the task")]
    StaleLease,
    #[error("the download journal must be reopened after a commit error")]
    Reopen,
    #[error("download journal counter exhausted")]
    CounterExhausted,
}

type Result<T> = std::result::Result<T, JournalError>;

/// One coordinator per journal. The lock can live on a different mount from the records.
pub struct Journal {
    root: PathBuf,
    directory: File,
    shared: bool,
    lock: File,
    jobs: BTreeMap<String, Job>,
    healthy: bool,
}

impl Journal {
    pub fn open(root: impl AsRef<Path>) -> Result<Self> {
        Self::open_at(root, None)
    }

    pub(crate) fn open_at(root: impl AsRef<Path>, external_lock: Option<&Path>) -> Result<Self> {
        let root = root.as_ref();
        fs::create_dir_all(root)?;
        let directory = File::open(root)?;
        let default_lock = root.join(".journal.lock");
        let lock = OpenOptions::new()
            .read(true)
            .write(true)
            .create(true)
            .truncate(false)
            .open(external_lock.unwrap_or(&default_lock))?;
        FileExt::try_lock_exclusive(&lock)?;

        let mut jobs = BTreeMap::new();
        let mut orders = BTreeSet::new();
        for entry in fs::read_dir(root)? {
            let entry = entry?;
            let path = entry.path();
            if path.extension().and_then(|part| part.to_str()) != Some("json") {
                continue;
            }
            let file_name = entry.file_name().to_string_lossy().into_owned();
            if !entry.file_type()?.is_file() || entry.metadata()?.len() > 1024 * 1024 {
                return Err(JournalError::InvalidRecord(file_name));
            }
            let job: Job = serde_json::from_reader(BufReader::new(File::open(path)?))?;
            let token = job.spec.identity.token();
            let bad_stage = job.tasks().any(|task| match job.stage(task) {
                Some(Stage::Running { attempt }) => *attempt == 0 || *attempt >= job.next_attempt,
                Some(Stage::Prepared { attempt, receipt }) => {
                    *attempt == 0 || *attempt >= job.next_attempt || !receipt.is_valid()
                }
                Some(Stage::Done { receipt }) => !receipt.is_valid(),
                _ => false,
            });
            if job.version != 1
                || file_name != format!("{token}.json")
                || !job.spec.is_valid()
                || job.next_attempt == 0
                || job.subtitles.len() != job.spec.subtitles.len()
                || job.omitted_subtitles.iter().any(|index| {
                    !matches!(job.subtitles.get(*index), Some(Stage::Failed | Stage::Done { .. }))
                })
                || job.mux.is_some() != job.spec.export_mkv
                || job.output.as_ref().is_some_and(|path| {
                    !crate::layout::Layout::new(&job.spec).valid_shared_mkv(path)
                })
                || !orders.insert(job.order)
                || bad_stage
            {
                return Err(JournalError::InvalidRecord(file_name));
            }
            jobs.insert(token, job);
        }
        let mut journal = Self {
            root: root.to_owned(),
            directory,
            shared: external_lock.is_some(),
            lock,
            jobs,
            healthy: true,
        };
        journal.requeue_interrupted()?;
        Ok(journal)
    }

    pub fn job(&self, token: &str) -> Option<&Job> {
        self.jobs.get(token)
    }

    pub(crate) fn reserves_output(&self, token: &str, path: &Path) -> bool {
        self.jobs.iter().any(|(owner, job)| {
            owner != token && job.output.as_deref() == Some(path)
                && matches!(job.mux, Some(Stage::Prepared { .. } | Stage::Done { .. }))
        })
    }

    /// Accept a stable identity once. Duplicate callbacks never replace the saved spec or intent.
    pub fn enqueue(&mut self, spec: DownloadSpec) -> Result<String> {
        self.check_health()?;
        if !spec.is_valid() {
            return Err(JournalError::InvalidSpec);
        }
        let token = spec.identity.token();
        if !self.jobs.contains_key(&token) {
            let order = self
                .jobs
                .values()
                .map(|job| job.order)
                .max()
                .unwrap_or(0)
                .checked_add(1)
                .ok_or(JournalError::CounterExhausted)?;
            self.save(&token, Job::new(spec, order))?;
        }
        Ok(token)
    }

    /// A prepared result occupies a slot until publication is acknowledged. This allows
    /// callers to lower a limit without cancelling already-running tasks.
    pub fn claim(&mut self, queue: Queue, limit: usize) -> Result<Option<Lease>> {
        self.check_health()?;
        let occupied = self
            .jobs
            .values()
            .flat_map(|job| job.tasks().filter_map(move |task| Some((task, job.intent, job.stage(task)?))))
            .filter(|(task, intent, stage)| {
                queue.includes(*task) && (matches!(stage, Stage::Running { .. })
                    || (*intent == Intent::Run && matches!(stage, Stage::Prepared { .. })))
            })
            .count();
        if occupied >= limit {
            return Ok(None);
        }

        let Some((token, job, task)) = self
            .jobs
            .iter()
            .filter_map(|(token, job)| {
                let task = job.tasks().find(|task| queue.includes(*task) && job.ready(*task))?;
                Some((token, job, task))
            })
            .min_by_key(|(_, job, _)| job.order)
        else {
            return Ok(None);
        };
        let lease = Lease { token: token.clone(), task, attempt: job.next_attempt };
        let mut next = job.clone();
        next.next_attempt = lease.attempt.checked_add(1).ok_or(JournalError::CounterExhausted)?;
        *next.stage_mut(task).expect("task chosen from this job") = Stage::Running { attempt: lease.attempt };
        self.save(&lease.token, next)?;
        Ok(Some(lease))
    }

    pub(crate) fn forget(&mut self, token: &str) -> Result<()> {
        self.check_health()?;
        if self.jobs.contains_key(token) {
            match fs::remove_file(self.root.join(format!("{token}.json"))) {
                Ok(()) => {}
                Err(error) if error.kind() == std::io::ErrorKind::NotFound => {}
                Err(error) => return Err(error.into()),
            }
            if let Err(error) = crate::publish::sync_directory(&self.directory, self.shared) {
                self.healthy = false;
                return Err(error.into());
            }
            self.jobs.remove(token);
        }
        Ok(())
    }

    pub(crate) fn claim_phase(&mut self, token: &str, task: Task) -> Result<Lease> {
        let mut job = self.jobs.get(token).cloned().ok_or(JournalError::UnknownTask)?;
        if !job.ready(task) {
            return Err(JournalError::StaleLease);
        }
        let attempt = job.next_attempt;
        job.next_attempt = attempt.checked_add(1).ok_or(JournalError::CounterExhausted)?;
        *job.stage_mut(task).ok_or(JournalError::UnknownTask)? = Stage::Running { attempt };
        self.save(token, job)?;
        Ok(Lease { token: token.to_owned(), task, attempt })
    }

    pub(crate) fn forget_missing_output(&mut self, token: &str, task: Task) -> Result<()> {
        let mut job = self.jobs.get(token).cloned().ok_or(JournalError::UnknownTask)?;
        let stage = job.stage_mut(task).ok_or(JournalError::UnknownTask)?;
        if !matches!(stage, Stage::Done { .. }) {
            return Err(JournalError::StaleLease);
        }
        *stage = Stage::Pending;
        self.save(token, job)
    }

    /// Call only after syncing and validating the staged file. Never publish before preparing.
    pub fn prepare(&mut self, lease: &Lease, receipt: Receipt) -> Result<()> {
        if !receipt.is_valid() {
            return Err(JournalError::InvalidSpec);
        }
        self.transition(lease, |stage| match stage {
            Stage::Running { attempt } if *attempt == lease.attempt => {
                Some(Stage::Prepared { attempt: *attempt, receipt })
            }
            _ => None,
        })
    }

    pub(crate) fn prepare_output(&mut self, lease: &Lease, receipt: Receipt, path: PathBuf) -> Result<()> {
        let mut job = self.jobs.get(&lease.token).cloned().ok_or(JournalError::UnknownTask)?;
        if !receipt.is_valid() || !crate::layout::Layout::new(&job.spec).valid_shared_mkv(&path) {
            return Err(JournalError::InvalidSpec);
        }
        if lease.task != Task::Mux || job.intent != Intent::Run
            || job.mux != Some(Stage::Running { attempt: lease.attempt })
        {
            return Err(JournalError::StaleLease);
        }
        job.mux = Some(Stage::Prepared { attempt: lease.attempt, receipt });
        job.output = Some(path);
        self.save(&lease.token, job)
    }

    /// Re-open and verify the final file against this receipt before calling acknowledge.
    pub fn acknowledge(&mut self, lease: &Lease, verified: &Receipt) -> Result<()> {
        self.transition(lease, |stage| match stage {
            Stage::Prepared { attempt, receipt } if *attempt == lease.attempt && receipt == verified => {
                Some(Stage::Done { receipt: receipt.clone() })
            }
            _ => None,
        })
    }

    /// Missing or invalid staged/final data after reconciliation goes back to its own queue.
    pub fn requeue_prepared(&mut self, lease: &Lease) -> Result<()> {
        self.transition(lease, |stage| match stage {
            Stage::Prepared { attempt, .. } if *attempt == lease.attempt => Some(Stage::Pending),
            _ => None,
        })
    }

    pub fn fail(&mut self, lease: &Lease) -> Result<()> {
        self.transition(lease, |stage| match stage {
            Stage::Running { attempt } if *attempt == lease.attempt => Some(Stage::Failed),
            _ => None,
        })
    }

    pub fn retry(&mut self, token: &str, task: Task) -> Result<()> {
        let mut job = self.jobs.get(token).cloned().ok_or(JournalError::UnknownTask)?;
        if job.intent != Intent::Run || job.stage(task) != Some(&Stage::Failed) {
            return Err(JournalError::StaleLease);
        }
        *job.stage_mut(task).ok_or(JournalError::UnknownTask)? = Stage::Pending;
        if let Task::Subtitle(index) = task {
            job.omitted_subtitles.remove(&index);
        }
        self.save(token, job)
    }

    pub(crate) fn omit_subtitle(&mut self, token: &str, index: usize) -> Result<()> {
        let mut job = self.jobs.get(token).cloned().ok_or(JournalError::UnknownTask)?;
        if job.intent != Intent::Run || !matches!(job.subtitles.get(index), Some(Stage::Failed | Stage::Done { .. })) {
            return Err(JournalError::StaleLease);
        }
        if job.omitted_subtitles.insert(index) {
            self.save(token, job)?;
        }
        Ok(())
    }

    /// Cancel is a durable tombstone. Pause retains prepared evidence for later reconciliation.
    /// Workers must check their lease at publish time under the same coordinator lock.
    pub fn set_intent(&mut self, token: &str, intent: Intent) -> Result<()> {
        let mut job = self.jobs.get(token).cloned().ok_or(JournalError::UnknownTask)?;
        if job.intent == Intent::Cancelled && intent != Intent::Cancelled {
            return Err(JournalError::StaleLease);
        }
        job.intent = intent;
        self.save(token, job)
    }

    /// Once a paused worker has stopped all I/O it can release its lease, even if resumed meanwhile.
    pub fn stop(&mut self, lease: &Lease) -> Result<()> {
        let mut job = self.jobs.get(&lease.token).cloned().ok_or(JournalError::UnknownTask)?;
        let stage = job.stage_mut(lease.task).ok_or(JournalError::UnknownTask)?;
        if *stage != (Stage::Running { attempt: lease.attempt }) {
            return Err(JournalError::StaleLease);
        }
        *stage = Stage::Pending;
        self.save(&lease.token, job)
    }

    pub fn publishable(&self, lease: &Lease) -> bool {
        self.healthy
            && self.jobs.get(&lease.token).is_some_and(|job| {
                job.intent == Intent::Run
                    && matches!(job.stage(lease.task), Some(Stage::Prepared { attempt, .. }) if *attempt == lease.attempt)
            })
    }

    pub fn prepared(&self) -> Vec<(Lease, Receipt)> {
        self.jobs
            .iter()
            .filter(|(_, job)| job.intent == Intent::Run)
            .flat_map(|(token, job)| {
                job.tasks().filter_map(move |task| match job.stage(task) {
                    Some(Stage::Prepared { attempt, receipt }) => {
                        Some((Lease { token: token.clone(), task, attempt: *attempt }, receipt.clone()))
                    }
                    _ => None,
                })
            })
            .collect()
    }

    fn transition(
        &mut self,
        lease: &Lease,
        update: impl FnOnce(&Stage) -> Option<Stage>,
    ) -> Result<()> {
        let mut job = self.jobs.get(&lease.token).cloned().ok_or(JournalError::UnknownTask)?;
        if job.intent != Intent::Run {
            return Err(JournalError::StaleLease);
        }
        let stage = job.stage_mut(lease.task).ok_or(JournalError::UnknownTask)?;
        *stage = update(stage).ok_or(JournalError::StaleLease)?;
        self.save(&lease.token, job)
    }

    fn requeue_interrupted(&mut self) -> Result<()> {
        let interrupted: Vec<_> = self
            .jobs
            .iter()
            .filter(|(_, job)| job.tasks().any(|task| matches!(job.stage(task), Some(Stage::Running { .. }))))
            .map(|(token, job)| (token.clone(), job.clone()))
            .collect();
        for (token, mut job) in interrupted {
            for task in job.tasks() {
                let stage = job.stage_mut(task).expect("task from this job");
                if matches!(stage, Stage::Running { .. }) {
                    *stage = Stage::Pending;
                }
            }
            self.save(&token, job)?;
        }
        Ok(())
    }

    fn check_health(&self) -> Result<()> {
        if self.healthy { Ok(()) } else { Err(JournalError::Reopen) }
    }

    fn save(&mut self, token: &str, job: Job) -> Result<()> {
        self.check_health()?;
        let mut tmp = NamedTempFile::new_in(&self.root)?;
        serde_json::to_writer(&mut tmp, &job)?;
        tmp.flush()?;
        tmp.as_file().sync_all()?;
        tmp.persist(self.root.join(format!("{token}.json")))
            .map_err(|error| error.error)?;
        if let Err(error) = crate::publish::sync_directory(&self.directory, self.shared) {
            self.healthy = false;
            return Err(error.into());
        }
        self.jobs.insert(token.to_owned(), job);
        Ok(())
    }
}

impl Drop for Journal {
    fn drop(&mut self) {
        // A concurrent FFmpeg fork can still hold a CLOEXEC copy for a moment.
        // Release the coordinator lock as soon as its owner is done.
        let _ = FileExt::unlock(&self.lock);
    }
}
