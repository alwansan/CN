use crate::{DownloadSpec, Task};
use std::path::PathBuf;

/// Paths are relative to the user-granted Cinemana folder. Keep the filesystem
/// case and identity checks at the storage adapter when working with Android SAF.
pub struct Layout<'a> {
    spec: &'a DownloadSpec,
    token: String,
}

impl<'a> Layout<'a> {
    pub fn new(spec: &'a DownloadSpec) -> Self {
        Self { spec, token: spec.identity.token() }
    }

    pub fn recovery(&self) -> PathBuf {
        PathBuf::from("work/data/cnm_recovery").join(format!("{}.json", self.token))
    }

    pub fn partial(&self, task: Task) -> PathBuf {
        let suffix = match task {
            Task::Video => "video.part".into(),
            Task::Subtitle(index) => format!("subtitle-{index}.part"),
            Task::Mux => "mux.mkv.part".into(),
        };
        PathBuf::from("work").join(&self.token).join(suffix)
    }

    pub fn final_mkv(&self) -> PathBuf {
        self.output_path(false)
    }

    pub(crate) fn previous_final_mkv(&self) -> PathBuf {
        self.output_path(true)
    }

    fn output_path(&self, old_season_name: bool) -> PathBuf {
        let mut series = clean_component(&self.spec.title);
        if series.eq_ignore_ascii_case("work") {
            series.push_str(" (Cinemana)");
        }
        let mut folder = PathBuf::from(&series);
        if let Some(season) = self.spec.season {
            let season_name = if old_season_name {
                format!("Season {season}")
            } else {
                format!("Season {season} {series}")
            };
            folder.push(season_name);
        }
        let order = match (self.spec.season, self.spec.episode) {
            (Some(season), Some(episode)) => format!(" S{season:02} E{episode:02}"),
            (_, Some(episode)) => format!(" E{episode:02}"),
            _ => String::new(),
        };
        folder.join(format!("{series}{order} [cnm-{}].mkv", &self.token[..24]))
    }
}

pub const LOG_DIRECTORY: &str = "work/log";
pub const PORTABLE_DATA_DIRECTORY: &str = "work/data";

fn clean_component(name: &str) -> String {
    let mut path = String::new();
    for char in name.chars() {
        if path.len() + char.len_utf8() > 120 {
            break;
        }
        if char.is_control() || matches!(char, '/' | '\\' | ':' | '*' | '?' | '"' | '<' | '>' | '|') {
            path.push('_');
        } else {
            path.push(char);
        }
    }
    let path = path.trim_matches(|char: char| char.is_whitespace() || char == '.');
    if path.is_empty() { "Cinemana".into() } else { path.to_owned() }
}
