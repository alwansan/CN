use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};
use std::collections::BTreeSet;

#[derive(Clone, Debug, Eq, PartialEq, Serialize, Deserialize)]
pub struct Identity {
    pub provider: String,
    pub work: String,
    pub video: String,
    pub variant: String,
}

impl Identity {
    pub fn token(&self) -> String {
        let mut hash = Sha256::new();
        hash.update(b"cn-download-identity-v1");
        for field in [&self.provider, &self.work, &self.video, &self.variant] {
            hash.update((field.len() as u64).to_be_bytes());
            hash.update(field.as_bytes());
        }
        format!("{:x}", hash.finalize())
    }

    pub(crate) fn is_valid(&self) -> bool {
        [&self.provider, &self.work, &self.video, &self.variant]
            .iter()
            .all(|value| !value.trim().is_empty() && value.len() <= 1024)
    }
}

#[derive(Clone, Debug, Eq, PartialEq, Serialize, Deserialize)]
pub struct Subtitle {
    pub provider: String,
    pub track: String,
    pub language: String,
}

#[derive(Clone, Debug, Eq, PartialEq, Serialize, Deserialize)]
pub struct DownloadSpec {
    pub identity: Identity,
    pub title: String,
    pub season: Option<u32>,
    pub episode: Option<u32>,
    pub subtitles: Vec<Subtitle>,
    pub export_mkv: bool,
}

impl DownloadSpec {
    pub(crate) fn is_valid(&self) -> bool {
        self.identity.is_valid()
            && !self.title.trim().is_empty()
            && self.title.len() <= 4096
            && self.subtitles.len() <= 128
            && self.subtitles.iter().enumerate().all(|(index, subtitle)| {
                [&subtitle.provider, &subtitle.track, &subtitle.language]
                    .iter()
                    .all(|value| !value.trim().is_empty() && value.len() <= 1024)
                    && !self.subtitles[..index].iter().any(|earlier| {
                        earlier.provider == subtitle.provider && earlier.track == subtitle.track
                    })
            })
    }
}

#[derive(Clone, Copy, Debug, Eq, PartialEq, Serialize, Deserialize)]
pub enum Task {
    Video,
    Subtitle(usize),
    Mux,
}

#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub enum Queue {
    Video,
    Subtitle,
    Mux,
}

impl Queue {
    pub(crate) fn includes(self, task: Task) -> bool {
        matches!(
            (self, task),
            (Self::Video, Task::Video)
                | (Self::Subtitle, Task::Subtitle(_))
                | (Self::Mux, Task::Mux)
        )
    }
}

#[derive(Clone, Copy, Debug, Eq, PartialEq, Serialize, Deserialize)]
pub enum Intent {
    Run,
    Paused,
    Cancelled,
}

#[derive(Clone, Debug, Eq, PartialEq, Serialize, Deserialize)]
pub struct Receipt {
    pub bytes: u64,
    pub sha256: String,
}

impl Receipt {
    pub(crate) fn is_valid(&self) -> bool {
        self.bytes > 0
            && self.sha256.len() == 64
            && self.sha256.as_bytes().iter().all(u8::is_ascii_hexdigit)
    }
}

#[derive(Clone, Debug, Default, Eq, PartialEq, Serialize, Deserialize)]
pub enum Stage {
    #[default]
    Pending,
    Running {
        attempt: u64,
    },
    Prepared {
        attempt: u64,
        receipt: Receipt,
    },
    Done {
        receipt: Receipt,
    },
    Failed,
}

#[derive(Clone, Debug, Eq, PartialEq, Serialize, Deserialize)]
pub struct Job {
    pub(crate) version: u32,
    pub(crate) order: u64,
    pub(crate) next_attempt: u64,
    pub spec: DownloadSpec,
    pub intent: Intent,
    pub video: Stage,
    pub subtitles: Vec<Stage>,
    #[serde(default, skip_serializing_if = "BTreeSet::is_empty")]
    pub(crate) omitted_subtitles: BTreeSet<usize>,
    pub mux: Option<Stage>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub(crate) output: Option<std::path::PathBuf>,
}

impl Job {
    pub(crate) fn new(spec: DownloadSpec, order: u64) -> Self {
        Self {
            version: 1,
            order,
            next_attempt: 1,
            intent: Intent::Run,
            video: Stage::Pending,
            subtitles: vec![Stage::Pending; spec.subtitles.len()],
            omitted_subtitles: BTreeSet::new(),
            mux: spec.export_mkv.then_some(Stage::Pending),
            output: None,
            spec,
        }
    }

    pub fn stage(&self, task: Task) -> Option<&Stage> {
        match task {
            Task::Video => Some(&self.video),
            Task::Subtitle(index) => self.subtitles.get(index),
            Task::Mux => self.mux.as_ref(),
        }
    }

    pub(crate) fn stage_mut(&mut self, task: Task) -> Option<&mut Stage> {
        match task {
            Task::Video => Some(&mut self.video),
            Task::Subtitle(index) => self.subtitles.get_mut(index),
            Task::Mux => self.mux.as_mut(),
        }
    }

    pub(crate) fn tasks(&self) -> impl Iterator<Item = Task> + use<> {
        [Task::Video]
            .into_iter()
            .chain((0..self.subtitles.len()).map(Task::Subtitle))
            .chain(self.mux.is_some().then_some(Task::Mux))
    }

    pub(crate) fn ready(&self, task: Task) -> bool {
        self.intent == Intent::Run
            && self.stage(task) == Some(&Stage::Pending)
            && (task != Task::Mux
                || (matches!(self.video, Stage::Done { .. })
                    && self.subtitles.iter().enumerate().all(|(index, stage)| {
                        matches!(stage, Stage::Done { .. }) || self.omitted_subtitles.contains(&index)
                    })))
    }
}

#[derive(Clone, Debug, Eq, PartialEq)]
pub struct Lease {
    pub token: String,
    pub task: Task,
    pub attempt: u64,
}
