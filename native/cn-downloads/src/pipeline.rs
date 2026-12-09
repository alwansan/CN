use crate::lane::{Lane, Permit};
use crate::layout::Layout;
use crate::mux::{Ffmpeg, MuxError, Sidecar};
use crate::publish::{PublishError, link_verified_at, proof};
use crate::trace::Trace;
use crate::transfer::{TransferError, TransferEvent, TransferRequest, Transport, Validator};
use crate::{DownloadSpec, Identity, Journal, JournalError, Lease, Receipt, Stage, Task};
use futures_util::future::join_all;
use reqwest::Url;
use reqwest::header::{HeaderMap, HeaderName, HeaderValue};
use serde::{Deserialize, Serialize};
use std::collections::{BTreeMap, BTreeSet};
use std::fs::{self, File};
use std::io::{self, Write};
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex, MutexGuard};
use tempfile::NamedTempFile;
use thiserror::Error;
use tokio_util::sync::CancellationToken;

#[derive(Debug, Error)]
pub enum PipelineError {
    #[error("download cancelled")]
    Cancelled,
    #[error("this download is already running")]
    Busy,
    #[error("the download source or subtitle plan is invalid")]
    InvalidPlan,
    #[error("download state could not be read")]
    State,
    #[error("subtitle source failed: {0}")]
    SubtitleSource(TransferError),
    #[error("the downloaded subtitle has no readable cues")]
    InvalidSubtitle,
    #[error("the video source stopped answering after data was saved: HTTP {0}")]
    EstablishedVideoHttp(reqwest::StatusCode),
    #[error(transparent)]
    Journal(#[from] JournalError),
    #[error(transparent)]
    Transfer(#[from] TransferError),
    #[error(transparent)]
    Publish(#[from] PublishError),
    #[error(transparent)]
    Mux(#[from] MuxError),
    #[error("download storage could not be accessed: {0}")]
    Storage(#[from] io::Error),
}

#[cfg(feature = "android-jni")]
impl PipelineError {
    pub(crate) fn recoverable(&self) -> bool {
        match self {
            Self::EstablishedVideoHttp(status) | Self::Transfer(TransferError::Http(status)) =>
                matches!(status.as_u16(), 408 | 429 | 500..=599)
                    || matches!(self, Self::EstablishedVideoHttp(_)) && matches!(status.as_u16(), 401 | 403 | 404 | 410 | 416),
            Self::Transfer(TransferError::Incomplete | TransferError::InvalidRange |
                TransferError::Network(_) | TransferError::ResumeUnconfirmed) => true,
            Self::Busy | Self::Mux(MuxError::ConversionFailed | MuxError::VerificationFailed) => true,
            _ => false,
        }
    }
}

#[derive(Clone, Copy, Deserialize)]
pub struct Limits {
    pub video: usize,
    pub mux: usize,
}

impl Default for Limits {
    fn default() -> Self {
        Self { video: 2, mux: 3 }
    }
}

#[derive(Deserialize)]
pub struct Source {
    pub url: String,
    #[serde(default)]
    pub headers: BTreeMap<String, String>,
}

#[derive(Deserialize)]
pub struct Input {
    pub spec: DownloadSpec,
    pub video: Source,
    /// Same order and exact track ids as spec.subtitles. URLs are private
    /// request material and are never serialized into the Rust journal.
    pub subtitles: Vec<SubtitleInput>,
}

#[derive(Deserialize)]
pub struct SubtitleInput {
    pub source: Source,
    pub format: SubtitleFormat,
    #[serde(default)]
    pub label: Option<String>,
}

#[derive(Clone, Copy, Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum SubtitleFormat {
    Srt,
    Ass,
    Ssa,
    Vtt,
}

impl SubtitleFormat {
    fn extension(self) -> &'static str {
        match self {
            Self::Srt => "srt",
            Self::Ass => "ass",
            Self::Ssa => "ssa",
            Self::Vtt => "vtt",
        }
    }
}

#[derive(Debug, Serialize)]
pub struct Finished {
    pub path: PathBuf,
    pub relative_path: PathBuf,
    pub receipt: Receipt,
    pub omitted_subtitles: usize,
}

#[derive(Default)]
pub(crate) struct StageOptions {
    pub prepare_only: bool,
    pub allow_missing_subtitles: bool,
}

pub struct Pipeline {
    root: PathBuf,
    shared: bool,
    legacy: Option<PathBuf>,
    journal: Mutex<Journal>,
    publication: Mutex<()>,
    trace: Trace,
    active: Mutex<BTreeSet<String>>,
    video: Arc<Lane>,
    subtitle: Arc<Lane>,
    mux: Arc<Lane>,
}

struct Running<'a> {
    active: &'a Mutex<BTreeSet<String>>,
    token: String,
}

impl Drop for Running<'_> {
    fn drop(&mut self) {
        if let Ok(mut active) = self.active.lock() {
            active.remove(&self.token);
        }
    }
}

impl Pipeline {
    pub fn open(root: PathBuf) -> Result<Self, PipelineError> {
        Self::open_at(root, false, None)
    }

    #[cfg(feature = "android-jni")]
    pub(crate) fn open_shared(root: PathBuf, legacy: PathBuf) -> Result<Self, PipelineError> {
        Self::open_at(root, true, Some(legacy))
    }

    fn open_at(root: PathBuf, shared: bool, legacy: Option<PathBuf>) -> Result<Self, PipelineError> {
        fs::create_dir_all(&root)?;
        let root = root.canonicalize()?;
        let work = Self::directory(&root, Path::new("work"))?;
        let directory = Self::directory(&work, Path::new("data/cnm_recovery"))?;
        // CP and CN use different recovery schemas, even inside the same tree.
        let directory = if shared { Self::directory(&directory, Path::new("cn"))? } else { directory };
        // Android's FUSE mount can store records but return ENOSYS for flock.
        // Keep just the coordinator lock on the app-private filesystem.
        let lock = if let Some(private) = &legacy {
            fs::create_dir_all(private)?;
            Some(private.join("shared-workspace.lock"))
        } else {
            None
        };
        let journal = Journal::open_at(directory, lock.as_deref())?;
        let limits = Limits::default();
        Ok(Self {
            trace: Trace::new(&root),
            root, shared, legacy, journal: Mutex::new(journal), publication: Mutex::new(()), active: Mutex::new(BTreeSet::new()),
            video: Lane::new(limits.video), subtitle: Lane::new(6), mux: Lane::new(limits.mux),
        })
    }

    pub fn set_limits(&self, limits: Limits) {
        self.video.set_limit(limits.video.clamp(1, 6));
        self.mux.set_limit(limits.mux.clamp(1, 4));
    }

    /// Remove only this job's staging and recovery files. Published shared MKVs
    /// belong to the library and its receipt; discarding staging cannot remove them.
    pub fn discard(&self, identity: &Identity) -> Result<(), PipelineError> {
        self.discard_job(identity, false)
    }

    /// Used by explicit deletion after the scheduler has stopped the transfer.
    pub fn discard_with_unpublished_output(&self, identity: &Identity) -> Result<(), PipelineError> {
        self.discard_job(identity, true)
    }

    fn discard_job(&self, identity: &Identity, remove_unpublished_output: bool) -> Result<(), PipelineError> {
        let token = identity.token();
        let _running = self.start(&token)?;
        let job = self.journal()?.job(&token).cloned();
        let Some(job) = job else { return Ok(()) };
        let layout = Layout::new(&job.spec);
        if identity != &job.spec.identity {
            return Err(PipelineError::InvalidPlan);
        }
        if !self.shared {
            for relative in [layout.final_mkv(), layout.previous_final_mkv()] {
                let path = self.root.join(relative);
                if path.exists() && path.canonicalize()? != path {
                    return Err(PipelineError::InvalidPlan);
                }
                remove_if_exists(&path)?;
            }
        } else if remove_unpublished_output
            && let Some(relative) = &job.output
            && layout.valid_shared_mkv(relative)
            && let Some(Stage::Prepared { receipt, .. } | Stage::Done { receipt }) = job.stage(Task::Mux)
        {
            let _publication = self.publication.lock().map_err(|_| PipelineError::State)?;
            let path = self.root.join(relative);
            // Do not unlink a different copy that happens to occupy the same name.
            if path.exists() && path.canonicalize()? == path && proof(&path)? == *receipt {
                fs::remove_file(&path)?;
                let mut parent = path.parent();
                while let Some(dir) = parent {
                    if dir == self.root.as_path() || fs::remove_dir(dir).is_err() {
                        break;
                    }
                    parent = dir.parent();
                }
            }
        }
        let work = self.root.join(layout.partial(Task::Video));
        let work = work.parent().ok_or(PipelineError::InvalidPlan)?;
        if work.exists() && work.canonicalize()? != work {
            return Err(PipelineError::InvalidPlan);
        }
        match fs::remove_dir_all(work) {
            Ok(()) => {}
            Err(error) if error.kind() == io::ErrorKind::NotFound => {}
            Err(error) => return Err(error.into()),
        }
        self.journal()?.forget(&token)?;
        Ok(())
    }

    pub async fn run(
        &self,
        input: Input,
        ffmpeg: &Ffmpeg,
        cancel: &CancellationToken,
        on_video: impl FnMut(TransferEvent) -> io::Result<()>,
        on_mux: impl FnOnce() -> io::Result<()>,
    ) -> Result<Finished, PipelineError> {
        self.run_stage(input, ffmpeg, cancel, StageOptions::default(), on_video, on_mux)
            .await?.ok_or(PipelineError::State)
    }

    pub(crate) async fn run_stage(
        &self,
        input: Input,
        ffmpeg: &Ffmpeg,
        cancel: &CancellationToken,
        options: StageOptions,
        mut on_video: impl FnMut(TransferEvent) -> io::Result<()>,
        on_mux: impl FnOnce() -> io::Result<()>,
    ) -> Result<Option<Finished>, PipelineError> {
        let StageOptions { prepare_only, allow_missing_subtitles } = options;
        if input.spec.subtitles.len() != input.subtitles.len() || !input.spec.export_mkv
            || input.spec.subtitles.iter().any(|track| {
                track.language.len() != 3 || !track.language.bytes().all(|byte| byte.is_ascii_lowercase())
            })
        {
            return Err(PipelineError::InvalidPlan);
        }
        let TransportInputs { spec, video, subtitles } = input.try_into()?;
        let token = spec.identity.token();
        let _running = self.start(&token)?;
        let spec = {
            let mut journal = self.journal()?;
            journal.enqueue(spec.clone())?;
            let saved = journal.job(&token).ok_or(PipelineError::State)?;
            if saved.spec.subtitles != spec.subtitles {
                return Err(PipelineError::InvalidPlan);
            }
            saved.spec.clone()
        };
        let layout = Layout::new(&spec);
        let partial = layout.partial(Task::Video);
        let work = Self::directory(&self.root, partial.parent().ok_or(PipelineError::InvalidPlan)?)?;
        let previous = layout.previous_final_mkv();
        let legacy_output = if !self.shared && self.root.join(&previous).is_file() {
            previous
        } else {
            layout.final_mkv()
        };
        let awaiting_publish = self.journal()?.job(&token).and_then(|job| {
            matches!(job.stage(Task::Mux), Some(Stage::Prepared { .. } | Stage::Done { .. }))
                .then(|| job.output.clone().unwrap_or_else(|| legacy_output.clone()))
        });
        let stage = work.join("mux.mkv.part");
        if let Some(relative_path) = awaiting_publish {
            if prepare_only {
                on_video(TransferEvent::VideoCommitted)?;
                return Ok(None);
            }
            let folder = relative_path.parent().ok_or(PipelineError::InvalidPlan)?;
            Self::directory(&self.root, folder)?;
            let path = self.root.join(&relative_path);
            let _permit = self.permit(Task::Mux, cancel).await?;
            let _publish = self.publication.lock().map_err(|_| PipelineError::State)?;
            if let Some(receipt) = self.recover_output(&token, Task::Mux, &stage, &path, cancel)? {
                self.trace.write(&token, Task::Mux, "recovered");
                if !self.shared {
                    let _ = fs::remove_dir_all(&work);
                }
                return Ok(Some(Finished { path, relative_path, receipt, omitted_subtitles: self.omitted_count(&token)? }));
            }
        }

        let transport = Transport::new()?;
        let video_path = work.join(if self.shared { "video.mp4" } else { "video.input" });
        let subtitle_paths = subtitles.iter().enumerate().map(|(index, sub)| {
            let extension = sub.format.extension();
            let legacy = work.join(format!("subtitle-{index}.{extension}"));
            if !self.shared || legacy.exists() || legacy.with_extension(format!("{extension}.part")).exists() {
                return legacy;
            }
            let language = &spec.subtitles[index].language;
            let name = match language.as_str() {
                "ara" => "arabic",
                "eng" => "english",
                "und" if sub.label.as_deref().is_some_and(|label| label.to_ascii_lowercase().starts_with("special")) => "special",
                _ => language,
            };
            work.join(format!("{name} subtitle for {} ({index}).{extension}", layout.display_stem()))
        }).collect::<Vec<_>>();
        let omitted = self.journal()?.job(&token).ok_or(PipelineError::State)?.omitted_subtitles.clone();
        let network = async {
            let subtitle_jobs = subtitles.iter().zip(&subtitle_paths).enumerate().filter_map(|(i, (sub, path))| {
                if omitted.contains(&i) { return None }
                let task = Task::Subtitle(i);
                let token = token.as_str();
                let transport = &transport;
                Some(async move {
                    let result = self.transfer_phase(
                        token, task, &sub.request, path, transport, cancel, |_| Ok(()),
                    ).await;
                    (task, result)
                })
            });
            let (subtitle_results, video_result) = tokio::join!(
                join_all(subtitle_jobs),
                async {
                    let receipt = self.transfer_phase(
                        &token, Task::Video, &video, &video_path, &transport, cancel, &mut on_video,
                    ).await?;
                    on_video(TransferEvent::VideoCommitted)?;
                    Ok::<_, PipelineError>(receipt)
                },
            );
            video_result?;
            check_cancelled(cancel)?;
            for (task, result) in subtitle_results {
                match result {
                    Ok(_) => {}
                    Err(PipelineError::Transfer(error @ (
                        TransferError::Http(_) | TransferError::Incomplete |
                        TransferError::InvalidRange | TransferError::Network(_) |
                        TransferError::InvalidUrl | TransferError::Redirect
                    ))) => {
                        if !allow_missing_subtitles {
                            return Err(PipelineError::SubtitleSource(error));
                        }
                        let Task::Subtitle(index) = task else { return Err(PipelineError::InvalidPlan) };
                        check_cancelled(cancel)?;
                        self.journal()?.omit_subtitle(&token, index)?;
                        self.trace.write(&token, task, "subtitle_unavailable");
                    }
                    Err(error) => return Err(error),
                }
            }
            Ok(())
        };
        network.await?;
        if prepare_only {
            return Ok(None);
        }

        let _permit = self.permit(Task::Mux, cancel).await?;
        on_mux()?;
        let omitted = self.journal()?.job(&token).ok_or(PipelineError::State)?.omitted_subtitles.clone();
        let mut parts = Vec::new();
        let mut invalid_subtitle = false;
        for (index, ((file, track), input)) in subtitle_paths.iter().zip(&spec.subtitles).zip(&subtitles).enumerate() {
            if omitted.contains(&index) { continue }
            if !ffmpeg.subtitle_has_cues(file, input.format.extension(), cancel).await? {
                check_cancelled(cancel)?;
                let task = Task::Subtitle(index);
                let observed = proof(file)?;
                let mut journal = self.journal()?;
                if journal.job(&token).and_then(|job| job.stage(task)) != Some(&Stage::Done { receipt: observed }) {
                    return Err(PublishError::Conflict.into());
                }
                self.trace.write(&token, task, "subtitle_invalid");
                if allow_missing_subtitles {
                    journal.omit_subtitle(&token, index)?;
                } else {
                    // An intact but unparseable response must not be reused as
                    // a completed track when Android retries with a fresh URL.
                    remove_if_exists(file)?;
                    journal.forget_missing_output(&token, task)?;
                    invalid_subtitle = true;
                }
                continue;
            }
            parts.push(Sidecar {
                file,
                language: &track.language,
                label: input.label.as_deref(),
            });
        }
        if invalid_subtitle {
            return Err(PipelineError::InvalidSubtitle);
        }
        let lease = self.claim(&token, Task::Mux)?;
        let result = async {
            remove_if_exists(&stage)?;
            let subtitles = ffmpeg.prepare(&video_path, &parts, &stage, cancel).await?;
            self.finalize_mkv(&layout, legacy_output, subtitles == 0, &lease, &stage, cancel)
        }.await;
        let finished = self.end(&lease, result)?;
        // The Android shared library commits its own receipt before discarding the source files.
        if !self.shared {
            let _ = fs::remove_dir_all(&work);
        }
        Ok(Some(finished))
    }

    fn finalize_mkv(
        &self, layout: &Layout<'_>, legacy: PathBuf, no_sub: bool, lease: &Lease, stage: &Path,
        cancel: &CancellationToken,
    ) -> Result<Finished, PipelineError> {
        let receipt = proof(stage)?;
        let _publish = self.publication.lock().map_err(|_| PipelineError::State)?;
        let relative_path = if self.shared {
            let journal = self.journal()?;
            (1..=1000).find_map(|slot| {
                let path = layout.shared_mkv(no_sub, slot);
                if journal.reserves_output(&lease.token, &path) {
                    return None;
                }
                match fs::symlink_metadata(self.root.join(&path)) {
                    Ok(_) => None,
                    Err(error) if error.kind() == io::ErrorKind::NotFound => Some(Ok(path)),
                    Err(error) => Some(Err(error)),
                }
            }).ok_or(PublishError::Conflict)??
        } else {
            legacy
        };
        Self::directory(&self.root, relative_path.parent().ok_or(PipelineError::InvalidPlan)?)?;
        let path = self.root.join(&relative_path);
        check_cancelled(cancel)?;
        if self.shared {
            self.journal()?.prepare_output(lease, receipt.clone(), relative_path.clone())?;
        } else {
            self.journal()?.prepare(lease, receipt.clone())?;
        }
        self.commit_prepared(lease, stage, &path, &receipt)?;
        Ok(Finished { path, relative_path, receipt, omitted_subtitles: self.omitted_count(&lease.token)? })
    }

    fn omitted_count(&self, token: &str) -> Result<usize, PipelineError> {
        Ok(self.journal()?.job(token).ok_or(PipelineError::State)?.omitted_subtitles.len())
    }

    fn directory(root: &Path, relative: &Path) -> Result<PathBuf, PipelineError> {
        let mut directory = root.to_path_buf();
        for component in relative.components() {
            directory.push(component);
            match fs::symlink_metadata(&directory) {
                Ok(meta) if meta.is_dir() => {}
                Ok(_) => return Err(PipelineError::InvalidPlan),
                Err(error) if error.kind() == io::ErrorKind::NotFound => {
                    match fs::create_dir(&directory) {
                        Ok(()) => {}
                        Err(error) if error.kind() == io::ErrorKind::AlreadyExists => {
                            if !fs::symlink_metadata(&directory)?.is_dir() {
                                return Err(PipelineError::InvalidPlan);
                            }
                        }
                        Err(error) => return Err(error.into()),
                    }
                }
                Err(error) => return Err(error.into()),
            }
        }
        Ok(directory)
    }

    #[allow(clippy::too_many_arguments)]
    async fn transfer_phase(
        &self,
        token: &str,
        task: Task,
        source: &HttpSource,
        path: &Path,
        transport: &Transport,
        cancel: &CancellationToken,
        mut report: impl FnMut(TransferEvent) -> io::Result<()>,
    ) -> Result<Receipt, PipelineError> {
        // Append to the name so that subtitle extensions stay unique.
        let stage = path.with_extension(format!("{}.part", path.extension().and_then(|x| x.to_str()).unwrap_or("media")));
        let checkpoint = stage.with_extension("validator");
        if self.shared {
            for file in [&stage, &checkpoint] {
                match fs::symlink_metadata(file) {
                    Ok(meta) if !meta.is_file() => return Err(PipelineError::InvalidPlan),
                    Ok(_) => {}
                    Err(error) if error.kind() == io::ErrorKind::NotFound => {}
                    Err(error) => return Err(error.into()),
                }
            }
        }
        if let Some(receipt) = self.recover_output(token, task, &stage, path, cancel)? {
            report(TransferEvent::Progress { received: receipt.bytes, total: Some(receipt.bytes) })?;
            return Ok(receipt);
        }
        let _permit = self.permit(task, cancel).await?;
        check_cancelled(cancel)?;
        let lease = self.claim(token, task)?;
        let result = async {
            let scope = validator_scope(&source.url);
            if let Err(error) = self.reuse_legacy_part(token, task, &stage, &checkpoint, &scope) {
                self.trace.write_failure(token, task, "legacy_copy_io", error.raw_os_error());
            }
            let saved = load_checkpoint(&checkpoint, &scope)?;
            let video = matches!(task, Task::Video).then_some(crate::transfer::VideoResume { total: saved.total });
            if let Some(total) = saved.total.filter(|total| *total > 0 && video.is_some())
                && fs::metadata(&stage).is_ok_and(|file| file.is_file() && file.len() == total)
            {
                File::open(&stage)?.sync_all()?;
                report(TransferEvent::Progress { received: total, total: Some(total) })?;
                return self.finish(&lease, &stage, path, cancel);
            }
            let mut record = |event| {
                if let TransferEvent::Headers { validator, total } = &event {
                    save_checkpoint(&checkpoint, &scope, validator.as_ref(), *total)?;
                }
                report(event)
            };
            let mut request = TransferRequest {
                url: source.url.clone(), headers: &source.headers, partial: &stage,
                validator: saved.validator.as_ref(),
            };
            let result = transport.fetch_with_resume(
                TransferRequest { url: request.url.clone(), ..request },
                cancel, video, &mut record,
            ).await;
            if matches!(result, Err(TransferError::InvalidRange)) && request.validator.is_some() && video.is_none() {
                request.validator = None;
                transport.fetch_with_resume(request, cancel, None, &mut record).await?;
            } else {
                let established = video.is_some() && fs::metadata(&stage).is_ok_and(|file| file.len() > 0);
                result.map_err(|error| match error {
                    TransferError::Http(status) if established => PipelineError::EstablishedVideoHttp(status),
                    TransferError::Redirect | TransferError::InvalidUrl | TransferError::NonVideoResponse if established =>
                        PipelineError::Transfer(TransferError::ResumeUnconfirmed),
                    error => error.into(),
                })?;
            }
            self.finish(&lease, &stage, path, cancel)
        }.await;
        let result = self.end(&lease, result)?;
        let _ = remove_if_exists(&checkpoint);
        Ok(result)
    }

    fn reuse_legacy_part(
        &self, token: &str, task: Task, stage: &Path, checkpoint: &Path, scope: &str,
    ) -> io::Result<()> {
        let Some(legacy) = &self.legacy else { return Ok(()) };
        if stage.exists() {
            return Ok(());
        }
        let stage_name = match task {
            Task::Video => "video.input.part".to_owned(),
            Task::Subtitle(index) => {
                let name = stage.file_stem().and_then(|stem| Path::new(stem).extension())
                    .and_then(|extension| extension.to_str()).ok_or(io::ErrorKind::InvalidInput)?;
                format!("subtitle-{index}.{name}.part")
            }
            Task::Mux => return Ok(()),
        };
        let old = legacy.join("work").join(token).join(stage_name);
        let saved = load_checkpoint(&old.with_extension("validator"), scope)?;
        if saved.validator.is_none() && saved.total.is_none() {
            return Ok(());
        }
        let mut source = match File::open(&old) {
            Ok(file) if file.metadata()?.is_file() => file,
            Ok(_) => return Err(io::ErrorKind::InvalidInput.into()),
            Err(error) if error.kind() == io::ErrorKind::NotFound => return Ok(()),
            Err(error) => return Err(error),
        };
        let folder = stage.parent().ok_or(io::ErrorKind::InvalidInput)?;
        let mut copy = NamedTempFile::new_in(folder)?;
        io::copy(&mut source, copy.as_file_mut())?;
        copy.as_file().sync_all()?;
        save_checkpoint(checkpoint, scope, saved.validator.as_ref(), saved.total)?;
        copy.persist(stage).map_err(|error| error.error)?;
        self.trace.write(token, task, "reused_legacy_part");
        Ok(())
    }

    fn start(&self, token: &str) -> Result<Running<'_>, PipelineError> {
        if !self.active.lock().map_err(|_| PipelineError::State)?.insert(token.to_owned()) {
            return Err(PipelineError::Busy);
        }
        Ok(Running { active: &self.active, token: token.to_owned() })
    }

    fn journal(&self) -> Result<MutexGuard<'_, Journal>, PipelineError> {
        self.journal.lock().map_err(|_| PipelineError::State)
    }

    async fn permit(&self, task: Task, cancel: &CancellationToken) -> Result<Permit<'_>, PipelineError> {
        let lane = match task {
            Task::Video => &self.video,
            Task::Subtitle(_) => &self.subtitle,
            Task::Mux => &self.mux,
        };
        lane.acquire(cancel).await.ok_or(PipelineError::Cancelled)
    }

    fn recover_output(
        &self, token: &str, task: Task, stage: &Path, output: &Path, cancel: &CancellationToken,
    ) -> Result<Option<Receipt>, PipelineError> {
        check_cancelled(cancel)?;
        let phase = self.journal()?.job(token).and_then(|job| job.stage(task)).cloned().ok_or(PipelineError::InvalidPlan)?;
        match phase {
            Stage::Done { receipt } => {
                match fs::metadata(output) {
                    Ok(meta) if meta.is_file() && meta.len() == receipt.bytes => return Ok(Some(receipt)),
                    Err(error) if error.kind() == io::ErrorKind::NotFound => self.journal()?.forget_missing_output(token, task)?,
                    Ok(_) => return Err(PublishError::Conflict.into()),
                    Err(error) => return Err(error.into()),
                }
            }
            Stage::Prepared { attempt, receipt } => {
                let lease = Lease { token: token.to_owned(), task, attempt };
                match link_verified_at(stage, output, &receipt, None, self.shared) {
                    Ok(()) => {
                        self.journal()?.acknowledge(&lease, &receipt)?;
                        let _ = remove_if_exists(stage);
                        return Ok(Some(receipt));
                    }
                    Err(PublishError::Io(error)) if error.kind() == io::ErrorKind::NotFound => {
                        self.journal()?.requeue_prepared(&lease)?;
                    }
                    Err(PublishError::InvalidProof) => {
                        // The destination was absent and the private stage no longer
                        // matches its proof. Discard that stage, retain verified inputs.
                        remove_if_exists(stage)?;
                        self.journal()?.requeue_prepared(&lease)?;
                    }
                    Err(error) => return Err(error.into()),
                }
            }
            _ => {}
        }
        Ok(None)
    }

    fn claim(&self, token: &str, task: Task) -> Result<Lease, PipelineError> {
        let mut journal = self.journal()?;
        if journal.job(token).and_then(|job| job.stage(task)) == Some(&Stage::Failed) {
            journal.retry(token, task)?;
        }
        let lease = journal.claim_phase(token, task)?;
        drop(journal);
        self.trace.write(token, task, "started");
        Ok(lease)
    }

    fn finish(
        &self, lease: &Lease, stage: &Path, output: &Path, cancel: &CancellationToken,
    ) -> Result<Receipt, PipelineError> {
        let receipt = proof(stage)?;
        check_cancelled(cancel)?;
        self.journal()?.prepare(lease, receipt.clone())?;
        self.commit_prepared(lease, stage, output, &receipt)?;
        Ok(receipt)
    }

    fn commit_prepared(&self, lease: &Lease, stage: &Path, output: &Path, receipt: &Receipt) -> Result<(), PipelineError> {
        link_verified_at(stage, output, receipt, Some(receipt), self.shared)?;
        self.journal()?.acknowledge(lease, receipt)?;
        let _ = remove_if_exists(stage);
        self.trace.write(&lease.token, lease.task, "committed");
        Ok(())
    }

    fn end<T>(&self, lease: &Lease, result: Result<T, PipelineError>) -> Result<T, PipelineError> {
        if let Err(error) = &result {
            let (phase, errno) = match error {
                PipelineError::Publish(PublishError::Io(error)) => ("publish_io", error.raw_os_error()),
                PipelineError::Publish(PublishError::InvalidProof) => ("publish_proof", None),
                PipelineError::Publish(PublishError::Conflict) => ("publish_conflict", None),
                PipelineError::Transfer(TransferError::Io(error)) => ("transfer_io", error.raw_os_error()),
                PipelineError::Transfer(TransferError::Network(error)) if error.is_timeout() => ("read_timeout", None),
                PipelineError::Transfer(TransferError::Network(_)) => ("network_io", None),
                PipelineError::Transfer(TransferError::ResumeUnconfirmed) => ("resume_unconfirmed", None),
                PipelineError::Transfer(TransferError::Incomplete) => ("incomplete", None),
                PipelineError::EstablishedVideoHttp(status) | PipelineError::Transfer(TransferError::Http(status)) =>
                    ("http_status", Some(i32::from(status.as_u16()))),
                PipelineError::Cancelled | PipelineError::Transfer(TransferError::Cancelled) | PipelineError::Mux(MuxError::Cancelled) =>
                    ("cancelled", None),
                PipelineError::Storage(error) => ("storage_io", error.raw_os_error()),
                _ => ("interrupted", None),
            };
            self.trace.write_failure(&lease.token, lease.task, phase, errno);
            let mut journal = self.journal()?;
            if journal.job(&lease.token).and_then(|job| job.stage(lease.task)) == Some(&Stage::Running { attempt: lease.attempt }) {
                if matches!(result, Err(PipelineError::Cancelled | PipelineError::Transfer(TransferError::Cancelled) | PipelineError::Mux(MuxError::Cancelled))) {
                    journal.stop(lease)?;
                } else {
                    journal.fail(lease)?;
                }
            }
        }
        result
    }
}

struct TransportInputs {
    spec: DownloadSpec,
    video: HttpSource,
    subtitles: Vec<HttpSubtitle>,
}

struct HttpSubtitle {
    request: HttpSource,
    format: SubtitleFormat,
    label: Option<String>,
}

struct HttpSource {
    url: Url,
    headers: HeaderMap,
}

impl TryFrom<Source> for HttpSource {
    type Error = PipelineError;

    fn try_from(source: Source) -> Result<Self, Self::Error> {
        let url = source.url.parse().map_err(|_| PipelineError::InvalidPlan)?;
        let headers = source.headers.into_iter().map(|(key, value)| {
            let key = HeaderName::try_from(key).map_err(|_| PipelineError::InvalidPlan)?;
            let value = HeaderValue::try_from(value).map_err(|_| PipelineError::InvalidPlan)?;
            Ok((key, value))
        }).collect::<Result<HeaderMap, PipelineError>>()?;
        Ok(Self { url, headers })
    }
}

impl TryFrom<Input> for TransportInputs {
    type Error = PipelineError;

    fn try_from(input: Input) -> Result<Self, Self::Error> {
        let subtitles = input.subtitles.into_iter().map(|sub| Ok(HttpSubtitle {
            request: sub.source.try_into()?,
            format: sub.format,
            label: sub.label,
        })).collect::<Result<Vec<_>, PipelineError>>()?;
        Ok(Self { spec: input.spec, video: input.video.try_into()?, subtitles })
    }
}

fn check_cancelled(cancel: &CancellationToken) -> Result<(), PipelineError> {
    if cancel.is_cancelled() { Err(PipelineError::Cancelled) } else { Ok(()) }
}

fn validator_scope(url: &Url) -> String {
    use sha2::{Digest, Sha256};
    let mut hash = Sha256::new();
    hash.update(url.origin().ascii_serialization().as_bytes());
    hash.update(b"\0");
    hash.update(url.path().as_bytes());
    format!("{:x}", hash.finalize())
}

#[derive(Default)]
struct TransferCheckpoint {
    validator: Option<Validator>,
    total: Option<u64>,
}

fn load_checkpoint(path: &Path, scope: &str) -> io::Result<TransferCheckpoint> {
    match fs::metadata(path) {
        Ok(metadata) if metadata.len() <= 4096 => {
            let stored = fs::read_to_string(path)?;
            let mut fields = stored.lines();
            if fields.next() != Some(scope) { return Ok(TransferCheckpoint::default()) }
            Ok(TransferCheckpoint {
                validator: fields.next().and_then(Validator::from_etag),
                total: fields.next().and_then(|value| value.parse().ok()),
            })
        }
        Ok(_) => Ok(TransferCheckpoint::default()),
        Err(error) if error.kind() == io::ErrorKind::NotFound => Ok(TransferCheckpoint::default()),
        Err(error) => Err(error),
    }
}

fn save_checkpoint(path: &Path, scope: &str, validator: Option<&Validator>, total: Option<u64>) -> io::Result<()> {
    let parent = path.parent().ok_or_else(|| io::Error::from(io::ErrorKind::InvalidInput))?;
    let mut temp = NamedTempFile::new_in(parent)?;
    writeln!(temp, "{scope}")?;
    writeln!(temp, "{}", validator.map(Validator::as_str).unwrap_or(""))?;
    if let Some(total) = total { writeln!(temp, "{total}")?; }
    temp.as_file().sync_all()?;
    temp.persist(path).map_err(|error| error.error)?;
    File::open(parent)?.sync_all()
}

fn remove_if_exists(path: &Path) -> io::Result<()> {
    match fs::remove_file(path) {
        Err(error) if error.kind() == io::ErrorKind::NotFound => Ok(()),
        result => result,
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::{DownloadSpec, Identity};

    #[test]
    fn omitted_subtitle_allows_mux_after_restart_without_discarding_good_inputs() {
        let directory = tempfile::tempdir().unwrap();
        let pipeline = Pipeline::open(directory.path().to_owned()).unwrap();
        let spec = DownloadSpec {
            identity: Identity {
                provider: "cinemana".into(), work: "work".into(),
                video: "episode".into(), variant: "720p".into(),
            },
            title: "Example".into(), season: Some(1), episode: Some(1), export_mkv: true,
            subtitles: vec![
                crate::Subtitle { provider: "cinemana".into(), track: "ar".into(), language: "ara".into() },
                crate::Subtitle { provider: "cinemana".into(), track: "special".into(), language: "und".into() },
            ],
        };
        let token = pipeline.journal().unwrap().enqueue(spec).unwrap();
        let receipt = Receipt { bytes: 42, sha256: "0".repeat(64) };
        for task in [Task::Video, Task::Subtitle(0)] {
            let lease = pipeline.claim(&token, task).unwrap();
            pipeline.journal().unwrap().prepare(&lease, receipt.clone()).unwrap();
            pipeline.journal().unwrap().acknowledge(&lease, &receipt).unwrap();
        }
        let unavailable = pipeline.claim(&token, Task::Subtitle(1)).unwrap();
        pipeline.journal().unwrap().fail(&unavailable).unwrap();
        assert!(pipeline.claim(&token, Task::Mux).is_err());
        pipeline.journal().unwrap().omit_subtitle(&token, 1).unwrap();
        drop(pipeline);

        let pipeline = Pipeline::open(directory.path().to_owned()).unwrap();
        assert_eq!(pipeline.omitted_count(&token).unwrap(), 1);
        let job = pipeline.journal().unwrap().job(&token).unwrap().clone();
        assert_eq!(job.video, Stage::Done { receipt: receipt.clone() });
        assert_eq!(job.subtitles[0], Stage::Done { receipt });
        assert!(pipeline.claim(&token, Task::Mux).is_ok());
    }

    #[test]
    fn explicit_discard_removes_a_verified_mkv_written_before_its_library_receipt() {
        let root = tempfile::tempdir().unwrap();
        let private = tempfile::tempdir().unwrap();
        let pipeline = Pipeline::open_shared(root.path().to_path_buf(), private.path().to_path_buf()).unwrap();
        let spec = DownloadSpec {
            identity: Identity {
                provider: "cinemana".into(), work: "work".into(),
                video: "episode".into(), variant: "720p".into(),
            },
            title: "Example".into(), season: Some(1), episode: Some(1),
            subtitles: Vec::new(), export_mkv: true,
        };
        let layout = Layout::new(&spec);
        let relative = layout.shared_mkv(false, 1);
        let file = root.path().join(&relative);
        let staging = root.path().join(layout.partial(Task::Video));
        fs::create_dir_all(file.parent().unwrap()).unwrap();
        fs::create_dir_all(staging.parent().unwrap()).unwrap();
        fs::write(&file, b"verified output").unwrap();
        fs::write(&staging, b"staged input").unwrap();
        let unrelated = file.with_file_name("another episode.mkv");
        fs::write(&unrelated, b"leave intact").unwrap();
        let receipt = proof(&file).unwrap();
        let token = pipeline.journal().unwrap().enqueue(spec.clone()).unwrap();
        let video = pipeline.claim(&token, Task::Video).unwrap();
        pipeline.journal().unwrap().prepare(&video, receipt.clone()).unwrap();
        pipeline.journal().unwrap().acknowledge(&video, &receipt).unwrap();
        let mux = pipeline.claim(&token, Task::Mux).unwrap();
        pipeline.journal().unwrap().prepare_output(&mux, receipt, relative).unwrap();

        pipeline.discard_with_unpublished_output(&spec.identity).unwrap();

        assert!(!file.exists());
        assert!(!staging.exists());
        assert!(pipeline.journal().unwrap().job(&token).is_none());
        assert_eq!(fs::read(unrelated).unwrap(), b"leave intact");
    }

    #[tokio::test]
    async fn a_complete_partial_releases_the_video_lane_while_mux_is_busy() {
        let root = tempfile::tempdir().unwrap();
        let pipeline = Pipeline::open(root.path().to_path_buf()).unwrap();
        let spec = DownloadSpec {
            identity: Identity {
                provider: "cinemana".into(), work: "work".into(),
                video: "episode".into(), variant: "720p".into(),
            },
            title: "Example".into(), season: Some(1), episode: Some(1),
            subtitles: Vec::new(), export_mkv: true,
        };
        let token = spec.identity.token();
        let source = Source {
            url: "http://127.0.0.1:1/never-requested".into(), headers: BTreeMap::new(),
        };
        let work = Layout::new(&spec).partial(Task::Video);
        let work = Pipeline::directory(root.path(), work.parent().unwrap()).unwrap();
        let video = work.join("video.input");
        let partial = video.with_extension("input.part");
        let contents = b"finished video body";
        fs::write(&partial, contents).unwrap();
        let scope = validator_scope(&Url::parse(&source.url).unwrap());
        save_checkpoint(&partial.with_extension("validator"), &scope, None, Some(contents.len() as u64)).unwrap();
        let cancel = CancellationToken::new();
        pipeline.set_limits(Limits { video: 1, mux: 1 });
        let _busy_mux = pipeline.permit(Task::Mux, &cancel).await.unwrap();
        let ffmpeg = Ffmpeg::new("unused-ffmpeg", "unused-ffprobe");
        let mut committed = false;
        let stage = pipeline.run_stage(
            Input { spec, video: source, subtitles: Vec::new() }, &ffmpeg, &cancel,
            StageOptions { prepare_only: true, ..StageOptions::default() },
            |event| {
                if matches!(event, TransferEvent::VideoCommitted) {
                    let journal = pipeline.journal().unwrap();
                    assert!(matches!(journal.job(&token).unwrap().stage(Task::Video), Some(Stage::Done { .. })));
                    committed = true;
                }
                Ok(())
            },
            || panic!("the video-only stage must not wait for MKV"),
        );
        assert!(tokio::time::timeout(std::time::Duration::from_secs(3), stage).await.unwrap().unwrap().is_none());
        assert!(committed);
        let _next_video = tokio::time::timeout(
            std::time::Duration::from_secs(3), pipeline.permit(Task::Video, &cancel),
        ).await.unwrap().unwrap();
        assert_eq!(fs::read(video).unwrap(), contents);
    }

    #[test]
    fn damaged_prepared_stage_is_requeued_without_removing_the_source() {
        let root = tempfile::tempdir().unwrap();
        let pipeline = Pipeline::open(root.path().to_path_buf()).unwrap();
        let spec = DownloadSpec {
            identity: Identity {
                provider: "cinemana".into(), work: "work".into(), video: "episode".into(), variant: "720p".into(),
            },
            title: "Example".into(), season: Some(1), episode: Some(1),
            subtitles: Vec::new(), export_mkv: true,
        };
        let stage = root.path().join("video.part");
        let destination = root.path().join("video.input");
        let unrelated = root.path().join("existing.mkv");
        fs::write(&stage, b"stage original").unwrap();
        fs::write(&unrelated, b"unrelated").unwrap();
        let token = pipeline.journal().unwrap().enqueue(spec).unwrap();
        let lease = pipeline.journal().unwrap().claim_phase(&token, Task::Video).unwrap();
        pipeline.journal().unwrap().prepare(&lease, proof(&stage).unwrap()).unwrap();
        fs::write(&stage, b"damaged stage").unwrap();
        let restored = pipeline.recover_output(&token, Task::Video, &stage, &destination, &CancellationToken::new()).unwrap();
        assert!(restored.is_none());
        assert!(!stage.exists());
        assert_eq!(fs::read(unrelated).unwrap(), b"unrelated");
        let journal = pipeline.journal().unwrap();
        assert_eq!(journal.job(&token).unwrap().stage(Task::Video), Some(&Stage::Pending));
    }
}
