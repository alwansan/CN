use serde::Deserialize;
use std::io;
use std::path::{Path, PathBuf};
use std::process::Stdio;
use std::time::{Duration, Instant};
use thiserror::Error;
use tokio::process::Command;
use tokio_util::sync::CancellationToken;

#[derive(Debug, Error)]
pub enum MuxError {
    #[error("invalid MKV input, subtitle, or stage path")]
    InvalidInput,
    #[error("the downloaded input does not contain a readable video")]
    InvalidVideo,
    #[error("MKV preparation cancelled")]
    Cancelled,
    #[error("FFmpeg could not make a Matroska file")]
    ConversionFailed,
    #[error("MKV stream verification failed")]
    VerificationFailed,
    #[error("MKV storage or subprocess operation failed: {0}")]
    Io(#[from] io::Error),
}

pub struct Sidecar<'a> {
    pub file: &'a Path,
    /// ISO 639-2 code, e.g. "ara". Pass "und" for unknown.
    pub language: &'a str,
    pub label: Option<&'a str>,
}

pub struct Ffmpeg {
    ffmpeg: PathBuf,
    ffprobe: PathBuf,
}

#[derive(Deserialize)]
struct Probe {
    streams: Vec<Stream>,
    format: Format,
}

#[derive(Deserialize)]
struct Format {
    format_name: String,
}

#[derive(Deserialize)]
struct Stream {
    codec_type: String,
    codec_name: Option<String>,
    tags: Option<StreamTags>,
}

#[derive(Deserialize)]
struct StreamTags {
    language: Option<String>,
}

impl Ffmpeg {
    pub fn new(ffmpeg: impl Into<PathBuf>, ffprobe: impl Into<PathBuf>) -> Self {
        Self { ffmpeg: ffmpeg.into(), ffprobe: ffprobe.into() }
    }

    pub(crate) async fn subtitle_has_cues(
        &self, file: &Path, extension: &str, cancel: &CancellationToken,
    ) -> Result<bool, MuxError> {
        let format = subtitle_format(extension).ok_or(MuxError::InvalidInput)?;
        // Missing or unreadable local data is a storage error, not an unavailable track.
        tokio::fs::File::open(file).await?;
        let mut command = Command::new(&self.ffprobe);
        terminate_with_parent(&mut command);
        command.args(["-v", "error", "-protocol_whitelist", "file", "-f", format, "-select_streams", "s:0",
            "-read_intervals", "%+#1", "-show_entries", "packet=stream_index", "-of", "csv=p=0"])
            .arg(file).stderr(Stdio::null()).kill_on_drop(true);
        let output = tokio::select! {
            biased;
            _ = cancel.cancelled() => return Err(MuxError::Cancelled),
            result = tokio::time::timeout(Duration::from_secs(60), command.output()) =>
                result.map_err(|_| MuxError::ConversionFailed)??,
        };
        Ok(output.status.success() && !output.stdout.is_empty())
    }

    /// Creates and verifies a caller-owned stage. No final path or input is ever replaced.
    /// The coordinator must journal its proof before promoting it, then recheck the lease.
    pub async fn prepare(
        &self,
        video: &Path,
        subtitles: &[Sidecar<'_>],
        stage: &Path,
        cancel: &CancellationToken,
    ) -> Result<usize, MuxError> {
        if cancel.is_cancelled() {
            return Err(MuxError::Cancelled);
        }
        if !video.is_absolute() || !stage.is_absolute() || subtitles.len() > 128 {
            return Err(MuxError::InvalidInput);
        }
        let source = match self.probe(video, cancel).await {
            Err(MuxError::VerificationFailed) => return Err(MuxError::InvalidVideo),
            result => result?,
        };
        if source.count("video") == 0 {
            return Err(MuxError::InvalidVideo);
        }
        let mut command = Command::new(&self.ffmpeg);
        terminate_with_parent(&mut command);
        command
            .args(["-hide_banner", "-loglevel", "error", "-nostdin", "-n"])
            .args(["-protocol_whitelist", "file", "-format_whitelist", "mov,matroska", "-i"])
            .arg(video);
        for subtitle in subtitles {
            if !subtitle.file.is_absolute()
                || subtitle.language.len() != 3
                || !subtitle.language.bytes().all(|ch| ch.is_ascii_lowercase())
            {
                return Err(MuxError::InvalidInput);
            }
            let extension = subtitle.file.extension()
                .and_then(|ext| ext.to_str())
                .map(str::to_ascii_lowercase).ok_or(MuxError::InvalidInput)?;
            let format = subtitle_format(&extension).ok_or(MuxError::InvalidInput)?;
            command.args(["-protocol_whitelist", "file", "-f", format, "-i"]).arg(subtitle.file);
        }
        command.args(["-map", "0:v", "-map", "0:a?"]);
        for index in 0..subtitles.len() {
            command.args(["-map", &format!("{}:s:0", index + 1)]);
        }
        command.args(["-map", "0:s?", "-map", "0:t?", "-map_metadata", "0", "-map_chapters", "0", "-c", "copy"]);
        for (index, subtitle) in subtitles.iter().enumerate() {
            let selector = format!("-metadata:s:s:{index}");
            command.args([&selector, &format!("language={}", subtitle.language)]);
            if let Some(label) = subtitle.label
                && !label.trim().is_empty() && label.len() <= 512 && !label.chars().any(char::is_control)
            {
                command.args([&selector, &format!("title={label}")]);
            }
        }
        for (index, stream) in source.streams.iter().filter(|s| s.codec_type == "subtitle").enumerate() {
            if stream.codec_name.as_deref() == Some("mov_text") {
                // Matroska cannot carry MP4 timed text; copy audio/video and convert only this text track.
                command.args([&format!("-c:s:{}", subtitles.len() + index), "srt"]);
            }
        }
        command.args(["-f", "matroska"]).arg(stage);
        command.stdout(Stdio::null()).stderr(Stdio::null()).kill_on_drop(true);
        // FFmpeg -n checks that the caller's allocated stage does not already exist.
        if tokio::fs::symlink_metadata(stage).await.is_ok() {
            return Err(MuxError::InvalidInput);
        }
        let mut child = command.spawn()?;
        let mut watchdog = tokio::time::interval(Duration::from_secs(5));
        let mut last_write = Instant::now();
        let mut bytes_written = 0;
        let status = loop {
            tokio::select! {
                biased;
                _ = cancel.cancelled() => {
                    child.kill().await?;
                    return Err(MuxError::Cancelled);
                }
                status = child.wait() => break status?,
                _ = watchdog.tick() => {
                    let bytes = tokio::fs::metadata(stage).await.map_or(0, |file| file.len());
                    if bytes > bytes_written {
                        bytes_written = bytes;
                        last_write = Instant::now();
                    } else if last_write.elapsed() >= Duration::from_secs(180) {
                        child.kill().await?;
                        return Err(MuxError::ConversionFailed);
                    }
                }
            }
        };
        if !status.success() {
            return Err(MuxError::ConversionFailed);
        }

        let result = self.probe(stage, cancel).await?;
        if !result.format.format_name.split(',').any(|name| name == "matroska")
            || ["video", "audio", "attachment"].into_iter().any(|kind| result.count(kind) != source.count(kind))
            || result.count("subtitle") != source.count("subtitle") + subtitles.len()
            || result.streams.iter().filter(|s| s.codec_type == "subtitle")
                .zip(subtitles)
                .any(|(stream, subtitle)| {
                    // Matroska represents undefined language by omitting the tag.
                    stream.tags.as_ref().and_then(|t| t.language.as_deref()).unwrap_or("und") != subtitle.language
                })
        {
            return Err(MuxError::VerificationFailed);
        }
        tokio::fs::File::open(stage).await?.sync_all().await?;
        Ok(result.count("subtitle"))
    }

    async fn probe(&self, media: &Path, cancel: &CancellationToken) -> Result<Probe, MuxError> {
        let mut command = Command::new(&self.ffprobe);
        terminate_with_parent(&mut command);
        let output = tokio::select! {
            biased;
            _ = cancel.cancelled() => return Err(MuxError::Cancelled),
            output = tokio::time::timeout(Duration::from_secs(30), command
                .args(["-v", "error", "-protocol_whitelist", "file", "-format_whitelist", "mov,matroska",
                    "-show_entries", "stream=codec_type,codec_name:stream_tags=language:format=format_name",
                    "-of", "json"])
                .arg(media)
                .stderr(Stdio::null())
                .kill_on_drop(true)
                .output()) => output.map_err(|_| MuxError::ConversionFailed)??,
        };
        if !output.status.success() {
            return Err(MuxError::VerificationFailed);
        }
        serde_json::from_slice(&output.stdout).map_err(|_| MuxError::VerificationFailed)
    }
}

fn subtitle_format(extension: &str) -> Option<&'static str> {
    match extension {
        "srt" => Some("srt"),
        "ass" | "ssa" => Some("ass"),
        "vtt" => Some("webvtt"),
        _ => None,
    }
}

impl Probe {
    fn count(&self, kind: &str) -> usize {
        self.streams.iter().filter(|stream| stream.codec_type == kind).count()
    }
}

#[cfg(any(target_os = "linux", target_os = "android"))]
fn terminate_with_parent(command: &mut Command) {
    // Avoid an orphan from taking a conversion slot or writing the same stage
    // after Android killed the process that owned its journal lease.
    let parent = unsafe { libc::getpid() };
    // SAFETY: the child calls only libc functions that do not allocate and
    // returns errors constructed from an OS code.
    unsafe {
        command.pre_exec(move || {
            if libc::prctl(libc::PR_SET_PDEATHSIG, libc::SIGKILL as libc::c_ulong, 0 as libc::c_ulong, 0 as libc::c_ulong, 0 as libc::c_ulong) == -1 {
                return Err(io::Error::last_os_error());
            }
            if libc::getppid() != parent {
                return Err(io::Error::from_raw_os_error(libc::ESRCH));
            }
            Ok(())
        });
    }
}

#[cfg(not(any(target_os = "linux", target_os = "android")))]
fn terminate_with_parent(_command: &mut Command) {}
