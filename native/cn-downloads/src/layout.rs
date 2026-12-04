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

    pub(crate) fn shared_mkv(&self, no_sub: bool, copy: u32) -> PathBuf {
        let series = self.work_title();
        let mut folder = PathBuf::from(&series);
        let mark = if no_sub { "(No Sub) " } else { "" };
        if let Some(season) = self.spec.season {
            folder.push(format!("Season {season} {mark}{series}"));
        }
        let stem = self.display_stem();
        let suffix = if copy > 1 { format!(" ({copy})") } else { String::new() };
        folder.join(format!("{mark}{stem}{suffix}.mkv"))
    }

    pub(crate) fn valid_shared_mkv(&self, path: &std::path::Path) -> bool {
        [false, true].into_iter().any(|no_sub| {
            let primary = self.shared_mkv(no_sub, 1);
            if path == primary {
                return true;
            }
            if path.parent() != primary.parent() || path.extension() != primary.extension() {
                return false;
            }
            let Some(stem) = primary.file_stem().and_then(|stem| stem.to_str()) else { return false };
            path.file_stem().and_then(|name| name.to_str())
                .and_then(|name| name.strip_prefix(stem)?.strip_prefix(" (")?.strip_suffix(')'))
                .and_then(|number| number.parse::<u32>().ok())
                .is_some_and(|number| number > 1 && path == self.shared_mkv(no_sub, number))
        })
    }

    fn work_title(&self) -> String {
        let mut title = clean_component(&self.spec.title);
        if title.eq_ignore_ascii_case("work") {
            title.push_str(" (Cinemana)");
        }
        title
    }

    pub(crate) fn display_stem(&self) -> String {
        let title = self.work_title();
        match (self.spec.season, self.spec.episode) {
            (Some(season), Some(episode)) => format!("{title} S{season:02} E{episode:02}"),
            (_, Some(episode)) => format!("{title} E{episode:02}"),
            _ => title,
        }
    }

    fn output_path(&self, old_season_name: bool) -> PathBuf {
        let series = self.work_title();
        let mut folder = PathBuf::from(&series);
        if let Some(season) = self.spec.season {
            let season_name = if old_season_name {
                format!("Season {season}")
            } else {
                format!("Season {season} {series}")
            };
            folder.push(season_name);
        }
        folder.join(format!("{} [cnm-{}].mkv", self.display_stem(), &self.token[..24]))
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

#[cfg(test)]
mod tests {
    use super::*;
    use crate::Identity;

    #[test]
    fn shared_names_follow_cp_for_movies_and_episodes() {
        let mut spec = DownloadSpec {
            identity: Identity { provider: "cinemana".into(), work: "1".into(), video: "2".into(), variant: "720p".into() },
            title: "ناروتو".into(), season: Some(1), episode: Some(1), subtitles: vec![], export_mkv: true,
        };
        let layout = Layout::new(&spec);
        assert_eq!(layout.shared_mkv(false, 1), PathBuf::from("ناروتو/Season 1 ناروتو/ناروتو S01 E01.mkv"));
        let path = layout.shared_mkv(true, 2);
        assert_eq!(path, PathBuf::from("ناروتو/Season 1 (No Sub) ناروتو/(No Sub) ناروتو S01 E01 (2).mkv"));
        assert!(layout.valid_shared_mkv(&path));
        assert!(!layout.valid_shared_mkv(std::path::Path::new("../another.mkv")));
        spec.title = "حلم".into();
        spec.season = None;
        spec.episode = None;
        let movie = Layout::new(&spec);
        assert_eq!(movie.shared_mkv(true, 1), PathBuf::from("حلم/(No Sub) حلم.mkv"));
        assert_eq!(movie.shared_mkv(false, 1), PathBuf::from("حلم/حلم.mkv"));
    }
}
