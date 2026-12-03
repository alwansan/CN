use crate::{Journal, JournalError, Lease, Receipt, Stage};
use sha2::{Digest, Sha256};
use std::fs::{self, File};
use std::io;
use std::path::Path;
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
            match fs::hard_link(staged, destination) {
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
