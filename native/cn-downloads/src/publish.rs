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

/// Publish a verified stage on a direct filesystem that supports hard links.
/// The caller owns the stage and destination, and has verified that both are in the library.
/// This never overwrites an existing file. The stage is left until the caller has also
/// durably indexed the result, so startup can recover a publish interrupted by process death.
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
    link_verified(staged, destination, &receipt, None)?;
    journal.acknowledge(lease, &receipt)?;
    Ok(receipt)
}

/// Either adopt the matching final file left by an interrupted publish or link
/// the already-proven stage. A caller can reuse a receipt it just hashed from
/// an exclusively owned stage.
pub(crate) fn link_verified(
    staged: &Path,
    destination: &Path,
    receipt: &Receipt,
    staged_proof: Option<&Receipt>,
) -> Result<(), PublishError> {
    match proof(destination) {
        Ok(existing) if &existing == receipt => {}
        Ok(_) | Err(PublishError::InvalidProof) => return Err(PublishError::Conflict),
        Err(PublishError::Io(error)) if error.kind() == io::ErrorKind::NotFound => {
            if staged_proof != Some(receipt) && &proof(staged)? != receipt {
                return Err(PublishError::InvalidProof);
            }
            match finalize_verified_stage(staged, destination) {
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
    File::open(parent)?.sync_all()?;
    Ok(())
}

// Some Android filesystems or firmware disallow hard links in app storage.
// An atomic no-replace rename preserves the same crash recovery invariant:
// either the proven output is still staged, or it already has its final name.
fn finalize_verified_stage(staged: &Path, destination: &Path) -> io::Result<()> {
    let linked = fs::hard_link(staged, destination);
    #[cfg(target_os = "android")]
    if linked.as_ref().is_err_and(|error| {
        matches!(error.kind(), io::ErrorKind::PermissionDenied | io::ErrorKind::Unsupported)
            || error.raw_os_error() == Some(libc::EMLINK)
    }) {
        let staged = CString::new(staged.as_os_str().as_bytes())?;
        let destination = CString::new(destination.as_os_str().as_bytes())?;
        // Both NUL-terminated paths are valid for the duration of this call.
        let rc = unsafe {
            libc::syscall(
                libc::SYS_renameat2, libc::AT_FDCWD, staged.as_ptr(),
                libc::AT_FDCWD, destination.as_ptr(), libc::RENAME_NOREPLACE,
            )
        };
        return if rc == 0 { Ok(()) } else { Err(io::Error::last_os_error()) };
    }
    linked
}
