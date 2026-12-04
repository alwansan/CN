use crate::{Journal, JournalError, Lease, Receipt, Stage};
use sha2::{Digest, Sha256};
use std::fs::{self, File};
use std::io;
use std::path::Path;
#[cfg(target_os = "android")]
use std::{ffi::CString, os::unix::ffi::OsStrExt};
use thiserror::Error;

#[derive(Debug, Error)]
pub enum PublishError {
    #[error("the output does not match its prepared receipt")]
    InvalidProof,
    #[error("a different file already occupies the requested output")]
    Conflict,
    #[error("output file operation failed: {0}")]
    Io(#[from] io::Error),
    #[error(transparent)]
    Journal(#[from] JournalError),
}

pub fn proof(file: &Path) -> Result<Receipt, PublishError> {
    let metadata = fs::symlink_metadata(file)?;
    if !metadata.is_file() {
        return Err(PublishError::InvalidProof);
    }
    let mut source = File::open(file)?;
    let mut digest = Sha256::new();
    let bytes = io::copy(&mut source, &mut digest)?;
    if bytes == 0 || bytes != metadata.len() {
        return Err(PublishError::InvalidProof);
    }
    Ok(Receipt { bytes, sha256: format!("{:x}", digest.finalize()) })
}

/// Publish a verified stage without replacing an existing destination.
/// The caller owns the stage and destination, and has verified that both are in the library.
/// Recovery can adopt the matching destination if publication precedes the journal commit.
pub fn publish(
    journal: &mut Journal,
    lease: &Lease,
    staged: &Path,
    destination: &Path,
) -> Result<Receipt, PublishError> {
    if staged == destination || !journal.publishable(lease) {
        return Err(JournalError::StaleLease.into());
    }
    let receipt = match journal.job(&lease.token).and_then(|job| job.stage(lease.task)) {
        Some(Stage::Prepared { receipt, .. }) => receipt.clone(),
        _ => return Err(JournalError::StaleLease.into()),
    };
    link_verified_at(staged, destination, &receipt, None, false)?;
    journal.acknowledge(lease, &receipt)?;
    Ok(receipt)
}

/// Either adopt the matching final file left by an interrupted publish or link
/// the already-proven stage. A caller can reuse a receipt it just hashed from
/// an exclusively owned stage.
pub(crate) fn link_verified_at(
    staged: &Path,
    destination: &Path,
    receipt: &Receipt,
    staged_proof: Option<&Receipt>,
    shared: bool,
) -> Result<(), PublishError> {
    match proof(destination) {
        Ok(existing) if &existing == receipt => {}
        Ok(_) | Err(PublishError::InvalidProof) => return Err(PublishError::Conflict),
        Err(PublishError::Io(error)) if error.kind() == io::ErrorKind::NotFound => {
            if staged_proof != Some(receipt) && &proof(staged)? != receipt {
                return Err(PublishError::InvalidProof);
            }
            match finalize_verified_stage(staged, destination, shared) {
                Ok(()) => {}
                Err(error) if error.kind() == io::ErrorKind::AlreadyExists => {
                    if &proof(destination)? != receipt {
                        return Err(PublishError::Conflict);
                    }
                }
                Err(error) => return Err(error.into()),
            }
        }
        Err(error) => return Err(error),
    }
    let parent = destination.parent().ok_or(PublishError::InvalidProof)?;
    sync_directory(&File::open(parent)?, shared)?;
    Ok(())
}

// Android can restrict hard links in app storage. A no-replace rename has the
// same recovery invariant: the receipt identifies either the stage or final file.
fn finalize_verified_stage(staged: &Path, destination: &Path, shared: bool) -> io::Result<()> {
    #[cfg(target_os = "android")]
    {
        let source = CString::new(staged.as_os_str().as_bytes())?;
        let target = CString::new(destination.as_os_str().as_bytes())?;
        // Both NUL-terminated paths remain valid for the duration of this call.
        let rc = unsafe {
            libc::syscall(
                libc::SYS_renameat2, libc::AT_FDCWD, source.as_ptr(),
                libc::AT_FDCWD, target.as_ptr(), libc::RENAME_NOREPLACE,
            )
        };
        if rc == 0 {
            return Ok(());
        }
        let error = io::Error::last_os_error();
        let rename_flags_unsupported = matches!(
            error.raw_os_error(), Some(libc::ENOSYS) | Some(libc::EINVAL) | Some(libc::EOPNOTSUPP)
        ) || (shared && error.kind() == io::ErrorKind::PermissionDenied);
        if !rename_flags_unsupported {
            return Err(error);
        }
    }
    if shared {
        // Android's shared FUSE mount may support ordinary rename only.
        // The job lock serializes CN writers, and both paths use this job's unique token.
        match fs::symlink_metadata(destination) {
            Ok(_) => return Err(io::ErrorKind::AlreadyExists.into()),
            Err(error) if error.kind() == io::ErrorKind::NotFound => {}
            Err(error) => return Err(error),
        }
        return fs::rename(staged, destination);
    }
    fs::hard_link(staged, destination)
}

pub(crate) fn sync_directory(directory: &File, shared: bool) -> io::Result<()> {
    match directory.sync_all() {
        Err(error) if shared && matches!(error.kind(), io::ErrorKind::Unsupported | io::ErrorKind::InvalidInput) => Ok(()),
        outcome => outcome,
    }
}
