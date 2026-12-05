//! Durable scheduling primitives for CN's Android download engine.
mod journal;
mod model;

pub use journal::{Journal, JournalError};
pub use model::{DownloadSpec, Identity, Intent, Job, Lease, Queue, Receipt, Stage, Subtitle, Task};
pub mod transfer;
pub mod layout;
pub mod mux;
pub mod portable;
#[cfg(feature = "android-jni")]
mod android;
pub mod publish;
pub mod cp;
pub mod lane;
pub mod pipeline;
mod trace;
mod bandwidth;
#[cfg(any(feature = "android-jni", test))]
mod cinemana_metadata;
