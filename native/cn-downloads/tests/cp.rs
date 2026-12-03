use cn_downloads::cp::LegacyLibrary;
use sha2::{Digest, Sha256};

fn number(data: &mut Vec<u8>, v: i32) {
    data.extend(v.to_be_bytes());
}

fn text(data: &mut Vec<u8>, v: &str) {
    number(data, v.len().try_into().unwrap());
    data.extend(v.as_bytes());
}

fn fixture(path: &str) -> Vec<u8> {
    let mut payload = Vec::new();
    payload.extend(150_i64.to_be_bytes());
    number(&mut payload, -1);
    number(&mut payload, 2);
    text(&mut payload, "local");
    text(&mut payload, "CinemanaDownloadItem");
    let fields = [
        ("id", "19"), ("rootEpisode", "7"), ("title", "عمل"),
        ("season", "2"), ("episodeNumber", "4"), ("qualityName", "720p"), ("path", path),
    ];
    number(&mut payload, fields.len() as i32 + 1);
    for (key, _) in fields {
        text(&mut payload, key);
    }
    text(&mut payload, "downloadTaskId");
    number(&mut payload, 1);
    for (_, value) in fields {
        payload.push(3);
        text(&mut payload, value);
    }
    payload.push(6);
    number(&mut payload, -19);
    text(&mut payload, "downloads");
    text(&mut payload, "Downloads");
    number(&mut payload, 5);
    for col in ["external_id", "task_id", "path", "status", "size_bytes"] { text(&mut payload, col); }
    number(&mut payload, 1);
    payload.push(3);
    text(&mut payload, "19");
    payload.push(6);
    number(&mut payload, -19);
    payload.push(3);
    text(&mut payload, path);
    payload.push(6);
    number(&mut payload, -3);
    payload.push(6);
    number(&mut payload, 123_456);
    number(&mut payload, 1);
    text(&mut payload, "ca1_continue106");
    number(&mut payload, 1);
    text(&mut payload, "19");
    payload.push(3);
    text(&mut payload, r#"{"version":"1","position":600,"duration":900,"updated":100,"parcel":"ignored"}"#);

    let mut archive = b"CNM{".to_vec();
    number(&mut archive, 1);
    number(&mut archive, payload.len().try_into().unwrap());
    archive.extend(Sha256::digest(&payload));
    archive.extend(payload);
    archive
}

#[test]
fn reads_cp_inventory_and_watch_position_without_loading_the_parcel() {
    let archive = fixture("/storage/emulated/0/Cinemana/عمل/Season 2/test.mkv");
    let result = LegacyLibrary::decode(&archive).unwrap();
    assert_eq!(result.episodes[0].work_id, "7");
    assert_eq!(result.episodes[0].episode_id, "19");
    assert_eq!(result.episodes[0].size_bytes, Some(123_456));
    assert_eq!(result.episodes[0].relative_mkv, "عمل/Season 2/test.mkv");
    assert_eq!(result.history[0].position_ms, 600);
    assert_eq!(result.history[0].entry_id, "19");
}

#[test]
fn rejects_modified_archives_and_drops_out_of_tree_paths() {
    let mut archive = fixture("/storage/emulated/0/Cinemana/../elsewhere.mkv");
    assert!(LegacyLibrary::decode(&archive).unwrap().episodes.is_empty());
    let last = archive.len() - 1;
    archive[last] ^= 1;
    assert!(LegacyLibrary::decode(&archive).is_err());
}
