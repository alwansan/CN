use crate::{Identity, Receipt, layout::PORTABLE_DATA_DIRECTORY};
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};
use std::collections::BTreeSet;
use std::fs::{self, File};
use std::io::{self, BufReader, Read};
use std::path::{Component, Path, PathBuf};
use tempfile::NamedTempFile;
use thiserror::Error;

const VERSION: u32 = 1;
const FILE_NAME: &str = "cn-library.v1.json";
const MAX_SNAPSHOT_BYTES: u64 = 32 * 1024 * 1024;

#[derive(Debug, Error)]
pub enum PortableError {
    #[error("invalid portable library metadata")]
    InvalidMetadata,
    #[error("portable library storage error: {0}")]
    Io(#[from] io::Error),
    #[error("portable library JSON error: {0}")]
    Json(#[from] serde_json::Error),
}

/// The portable index deliberately has no request URLs, headers, cookies, or auth state.
#[derive(Clone, Debug, Eq, PartialEq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct MediaFile {
    pub relative_path: String,
    pub proof: Receipt,
}

#[derive(Clone, Debug, Eq, PartialEq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct SavedSubtitle {
    pub language: String,
    pub media: MediaFile,
}

#[derive(Clone, Debug, Eq, PartialEq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct SavedDownload {
    pub identity: Identity,
    pub title: String,
    pub season: Option<u32>,
    pub episode: Option<u32>,
    pub media: MediaFile,
    pub subtitles: Vec<SavedSubtitle>,
}

#[derive(Clone, Debug, Eq, PartialEq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct WatchPosition {
    pub profile: String,
    pub provider: String,
    pub work: String,
    pub episode: String,
    pub position_ms: u64,
    pub duration_ms: Option<u64>,
    pub updated_ms: u64,
}

#[derive(Clone, Debug, Eq, PartialEq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct PortableLibrary {
    version: u32,
    pub downloads: Vec<SavedDownload>,
    pub watching: Vec<WatchPosition>,
}

impl Default for PortableLibrary {
    fn default() -> Self {
        Self { version: VERSION, downloads: Vec::new(), watching: Vec::new() }
    }
}

impl PortableLibrary {
    /// Filesystem adapter for a granted direct path; Android SAF needs an equivalent adapter.
    pub fn save(&self, root: &Path) -> Result<(), PortableError> {
        if !self.is_valid() {
            return Err(PortableError::InvalidMetadata);
        }
        let mut directory = root.to_path_buf();
        for part in PORTABLE_DATA_DIRECTORY.split('/') {
            directory.push(part);
            match fs::create_dir(&directory) {
                Ok(()) => {}
                Err(error) if error.kind() == io::ErrorKind::AlreadyExists => {}
                Err(error) => return Err(error.into()),
            }
            check_inside(root, &directory)?;
        }
        let mut output = NamedTempFile::new_in(&directory)?;
        serde_json::to_writer(&mut output, self)?;
        if output.as_file().metadata()?.len() > MAX_SNAPSHOT_BYTES {
            return Err(PortableError::InvalidMetadata);
        }
        output.as_file().sync_all()?;
        output.persist(directory.join(FILE_NAME)).map_err(|error| error.error)?;
        File::open(directory)?.sync_all()?;
        Ok(())
    }

    pub fn load(root: &Path) -> Result<Self, PortableError> {
        let path = root.join(PORTABLE_DATA_DIRECTORY).join(FILE_NAME);
        let file = File::open(check_inside(root, &path)?)?;
        if !file.metadata()?.is_file() || file.metadata()?.len() > MAX_SNAPSHOT_BYTES {
            return Err(PortableError::InvalidMetadata);
        }
        let library: Self = serde_json::from_reader(BufReader::new(file.take(MAX_SNAPSHOT_BYTES + 1)))?;
        if !library.is_valid() {
            return Err(PortableError::InvalidMetadata);
        }
        Ok(library)
    }

    fn is_valid(&self) -> bool {
        let mut tokens = BTreeSet::new();
        let mut paths = BTreeSet::new();
        let mut history = BTreeSet::new();
        self.version == VERSION
            && self.downloads.iter().all(|item| {
                item.identity.is_valid()
                    && valid_id(&item.title)
                    && tokens.insert(item.identity.token())
                    && paths.insert(&item.media.relative_path)
                    && item.media.is_valid()
                    && item.subtitles.iter().all(|subtitle| {
                        valid_id(&subtitle.language)
                            && paths.insert(&subtitle.media.relative_path)
                            && subtitle.media.is_valid()
                    })
            })
            && self.watching.iter().all(|item| {
                [&item.profile, &item.provider, &item.work, &item.episode].iter().all(|id| valid_id(id))
                    && history.insert((&item.profile, &item.provider, &item.work, &item.episode))
            })
    }
}

impl MediaFile {
    fn is_valid(&self) -> bool {
        let path = &self.relative_path;
        !path.is_empty()
            && path.len() <= 4096
            && !path.contains(['\\', ':'])
            && path.split('/').all(|part| {
                !matches!(part, "" | "." | "..")
                    && !part.chars().any(char::is_control)
            })
            && Path::new(path).components().all(|part| matches!(part, Component::Normal(_)))
            && self.proof.is_valid()
    }

    /// Only accept an existing media file after checking length and the original digest.
    /// Run on a background worker; this streams rather than loading media into memory.
    pub fn verified_path(&self, root: &Path) -> Result<PathBuf, PortableError> {
        if !self.is_valid() {
            return Err(PortableError::InvalidMetadata);
        }
        let path = root.join(&self.relative_path);
        let verified = check_inside(root, &path)?;
        let mut input = File::open(&verified)?;
        let metadata = input.metadata()?;
        if !metadata.is_file() || metadata.len() != self.proof.bytes {
            return Err(PortableError::InvalidMetadata);
        }
        let mut digest = Sha256::new();
        let bytes = io::copy(&mut input, &mut digest)?;
        if bytes != self.proof.bytes || !format!("{:x}", digest.finalize()).eq_ignore_ascii_case(&self.proof.sha256) {
            return Err(PortableError::InvalidMetadata);
        }
        Ok(verified)
    }
}

fn check_inside(root: &Path, path: &Path) -> Result<PathBuf, PortableError> {
    let relative = path.strip_prefix(root).map_err(|_| PortableError::InvalidMetadata)?;
    let root = root.canonicalize()?;
    let mut resolved = root;
    for part in relative.components() {
        let Component::Normal(part) = part else { return Err(PortableError::InvalidMetadata) };
        resolved.push(part);
        if fs::symlink_metadata(&resolved)?.file_type().is_symlink() {
            return Err(PortableError::InvalidMetadata);
        }
    }
    Ok(resolved)
}

fn valid_id(value: &str) -> bool {
    !value.trim().is_empty() && value.len() <= 4096 && !value.chars().any(char::is_control)
}
