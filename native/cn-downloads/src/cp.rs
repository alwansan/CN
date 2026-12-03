use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};
use std::collections::{BTreeMap, BTreeSet};
use std::str;
use thiserror::Error;

const MAGIC: &[u8; 4] = b"CNM{";
const DATA_LIMIT: usize = 64 * 1024 * 1024;
const VALUE_LIMIT: usize = 8 * 1024 * 1024;
const ENTRY_LIMIT: usize = 50_000;

#[derive(Debug, Error)]
#[error("invalid CP Portable123 archive")]
pub struct LegacyArchiveError;

/// Parsed candidate metadata only. Check the CP identity proof and actual media
/// before importing it. This reader never returns raw preference, URL, or Parcel data.
#[derive(Debug, Default, Eq, PartialEq, Serialize)]
pub struct LegacyLibrary {
    pub episodes: Vec<LegacyEpisode>,
    pub history: Vec<LegacyWatch>,
}

#[derive(Debug, Eq, PartialEq, Serialize)]
pub struct LegacyEpisode {
    pub work_id: String,
    pub episode_id: String,
    pub title: String,
    pub season: Option<u32>,
    pub episode_number: Option<u32>,
    pub quality: String,
    pub relative_mkv: String,
    pub transfer_id: Option<i32>,
    pub size_bytes: Option<u64>,
}

#[derive(Debug, Eq, PartialEq, Serialize)]
pub struct LegacyWatch {
    pub entry_id: String,
    pub position_ms: u64,
    pub duration_ms: u64,
    pub updated_ms: u64,
    pub relative_mkv: Option<String>,
}

#[derive(Deserialize)]
struct WatchRecord<'a> {
    version: &'a str,
    position: u64,
    duration: u64,
    updated: u64,
    local_path: Option<&'a str>,
}

impl LegacyLibrary {
    /// CP Portable123 v1: big-endian header, payload SHA-256, followed by typed data.
    /// Compatible with library.v1.bin and watch.v1.bin. Other preference values are skipped.
    pub fn decode(archive: &[u8]) -> Result<Self, LegacyArchiveError> {
        let mut header = Data { unread: archive };
        if header.take(4)? != MAGIC || header.number()? != 1 {
            return Err(LegacyArchiveError);
        }
        let length = header.count(DATA_LIMIT)?;
        let checksum = header.take(32)?;
        let payload = header.take(length)?;
        if !header.unread.is_empty() || checksum != &Sha256::digest(payload)[..] {
            return Err(LegacyArchiveError);
        }

        let mut data = Data { unread: payload };
        data.take(8)?; // Snapshot timestamp is not the timestamp of individual watch entries.
        if !(-1..=100).contains(&data.number()?) {
            return Err(LegacyArchiveError);
        }
        let mut result = Self::default();
        let mut receipts = BTreeMap::new();
        let mut seen = BTreeSet::new();
        for _ in 0..data.count(8)? {
            let group = data.text(128)?;
            let name = data.text(128)?;
            if !known_table(group, name) || !seen.insert((group, name)) {
                return Err(LegacyArchiveError);
            }
            let columns = (0..data.count(128)?)
                .map(|_| data.text(128))
                .collect::<Result<Vec<_>, _>>()?;
            if columns.is_empty()
                || columns.iter().collect::<BTreeSet<_>>().len() != columns.len()
            {
                return Err(LegacyArchiveError);
            }
            for _ in 0..data.count(ENTRY_LIMIT)? {
                let mut row = BTreeMap::new();
                for &column in &columns {
                    let value = data.value()?;
                    if matches!((group, name), ("local", "CinemanaDownloadItem") | ("downloads", "Downloads")) {
                        row.insert(column, value);
                    }
                }
                if let Some(episode) = read_episode(&row) {
                    result.episodes.push(episode);
                }
                if (group, name) == ("downloads", "Downloads")
                    && let Some((key, bytes)) = read_receipt(&row)
                {
                    receipts.entry(key).and_modify(|previous| *previous = None).or_insert(Some(bytes));
                }
            }
        }

        for episode in &mut result.episodes {
            if let Some(id) = episode.transfer_id {
                episode.size_bytes = receipts.get(&(
                    episode.episode_id.clone(), id, episode.relative_mkv.clone(),
                )).copied().flatten();
            }
        }

        let mut groups = BTreeSet::new();
        for _ in 0..data.count(9)? {
            let name = data.text(128)?;
            if !groups.insert(name) {
                return Err(LegacyArchiveError);
            }
            let mut keys = BTreeSet::new();
            for _ in 0..data.count(ENTRY_LIMIT)? {
                let key = data.text(VALUE_LIMIT)?;
                let value = data.value()?;
                if !keys.insert(key) {
                    return Err(LegacyArchiveError);
                }
                if name == "ca1_continue106"
                    && let Some(watch) = read_watch(key, value)
                {
                    result.history.push(watch);
                }
            }
        }
        if !data.unread.is_empty() {
            return Err(LegacyArchiveError);
        }
        Ok(result)
    }
}

fn known_table(group: &str, name: &str) -> bool {
    (group == "downloads" && name == "Downloads")
        || (group == "local" && matches!(
            name, "video_model" | "video_status" | "DownloadsCollectionItem" | "CinemanaDownloadItem"
                | "SubtitleDb" | "SkippableSceneDB" | "settings"
        ))
}

fn read_receipt(row: &BTreeMap<&str, Value<'_>>) -> Option<((String, i32, String), u64)> {
    let Value::Text(id) = row.get("external_id")? else { return None };
    let Value::Number(task) = row.get("task_id")? else { return None };
    let Value::Text(path) = row.get("path")? else { return None };
    let Value::Number(-3) = row.get("status")? else { return None };
    let Value::Number(bytes) = row.get("size_bytes")? else { return None };
    if *bytes <= 1024 {
        return None;
    }
    let key = (valid_id(id)?.to_owned(), i32::try_from(*task).ok()?, relative_mkv(path)?);
    Some((key, u64::try_from(*bytes).ok()?))
}

fn read_episode(row: &BTreeMap<&str, Value<'_>>) -> Option<LegacyEpisode> {
    let text = |name| match row.get(name)? {
        Value::Text(value) => Some(*value),
        _ => None,
    };
    let episode_id = valid_id(text("id")?)?;
    let work_id = match text("rootEpisode") {
        None | Some("" | "0") => episode_id,
        Some(work) => valid_id(work)?,
    };
    Some(LegacyEpisode {
        work_id: work_id.to_owned(),
        episode_id: episode_id.to_owned(),
        title: valid_id(text("title")?)?.to_owned(),
        season: text("season").and_then(|value| value.parse().ok()),
        episode_number: text("episodeNumber").and_then(|value| value.parse().ok()),
        quality: valid_id(text("qualityName")?)?.to_owned(),
        relative_mkv: relative_mkv(text("path")?)?,
        size_bytes: None,
        transfer_id: row.get("downloadTaskId").and_then(|value| match value {
            Value::Number(value) => i32::try_from(*value).ok(),
            _ => None,
        }),
    })
}

fn read_watch(id: &str, value: Value<'_>) -> Option<LegacyWatch> {
    let id = valid_id(id)?;
    let Value::Text(json) = value else { return None };
    let watch: WatchRecord<'_> = serde_json::from_str(json).ok()?;
    if watch.version != "1" || watch.position == 0 || watch.updated == 0 {
        return None;
    }
    Some(LegacyWatch {
        entry_id: id.to_owned(),
        position_ms: watch.position,
        duration_ms: watch.duration,
        updated_ms: watch.updated,
        relative_mkv: watch.local_path.and_then(relative_mkv),
    })
}

fn relative_mkv(path: &str) -> Option<String> {
    if path.len() > 4096 || path.contains(['\\', ':']) || path.chars().any(char::is_control)
        || path.split('/').any(|part| matches!(part, "." | ".."))
    {
        return None;
    }
    let (_, relative) = path.split_once("/Cinemana/")?;
    if relative.split('/').any(str::is_empty)
        || !relative.get(relative.len().saturating_sub(4)..)?.eq_ignore_ascii_case(".mkv")
    {
        return None;
    }
    Some(relative.to_owned())
}

fn valid_id(value: &str) -> Option<&str> {
    (!value.trim().is_empty() && value.len() <= 4096 && !value.chars().any(char::is_control))
        .then_some(value)
}

struct Data<'a> {
    unread: &'a [u8],
}

enum Value<'a> {
    Text(&'a str),
    Number(i64),
    Other,
}

impl<'a> Data<'a> {
    fn take(&mut self, length: usize) -> Result<&'a [u8], LegacyArchiveError> {
        let (value, unread) = self.unread.split_at_checked(length).ok_or(LegacyArchiveError)?;
        self.unread = unread;
        Ok(value)
    }

    fn number(&mut self) -> Result<i32, LegacyArchiveError> {
        Ok(i32::from_be_bytes(self.take(4)?.try_into().map_err(|_| LegacyArchiveError)?))
    }

    fn count(&mut self, limit: usize) -> Result<usize, LegacyArchiveError> {
        let len = usize::try_from(self.number()?).map_err(|_| LegacyArchiveError)?;
        if len <= limit { Ok(len) } else { Err(LegacyArchiveError) }
    }

    fn text(&mut self, max: usize) -> Result<&'a str, LegacyArchiveError> {
        let len = self.count(max)?;
        str::from_utf8(self.take(len)?).map_err(|_| LegacyArchiveError)
    }

    fn value(&mut self) -> Result<Value<'a>, LegacyArchiveError> {
        match self.take(1)?[0] {
            0 => {}
            1 => {
                let bytes = self.take(8)?.try_into().map_err(|_| LegacyArchiveError)?;
                return Ok(Value::Number(i64::from_be_bytes(bytes)));
            }
            2 => { self.take(8)?; }
            3 => return Ok(Value::Text(self.text(VALUE_LIMIT)?)),
            4 => {
                let len = self.count(VALUE_LIMIT)?;
                self.take(len)?;
            }
            5 => { self.take(1)?; }
            6 => return Ok(Value::Number(i64::from(self.number()?))),
            7 => { self.take(4)?; }
            8 => {
                for _ in 0..self.count(10_000)? {
                    self.text(VALUE_LIMIT)?;
                }
            }
            _ => return Err(LegacyArchiveError),
        }
        Ok(Value::Other)
    }
}
