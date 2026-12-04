use cn_downloads::{DownloadSpec, Identity, Receipt, Task, layout::Layout, portable::{MediaFile, PortableLibrary, SavedDownload, WatchPosition}};
use sha2::{Digest, Sha256};
use std::fs;
use tempfile::tempdir;

fn identity() -> Identity {
    Identity { provider: "cinemana".into(), work: "work".into(), video: "episode".into(), variant: "720p".into() }
}

#[test]
fn sanitizes_paths_and_persists_library_outside_the_new_app_data() {
    let shared = tempdir().unwrap();
    let spec = DownloadSpec {
        identity: identity(), title: "../عملي/عنوان".into(), season: Some(2), episode: Some(3),
        subtitles: vec![], export_mkv: true,
    };
    let layout = Layout::new(&spec);
    let path = layout.final_mkv();
    assert!(!path.to_string_lossy().starts_with('.'));
    let work = path.components().next().unwrap().as_os_str().to_string_lossy();
    assert!(path.to_string_lossy().contains(&format!("/Season 2 {work}/")));
    assert!(layout.partial(Task::Mux).starts_with("work"));
    assert!(layout.recovery().starts_with("work/data/cnm_recovery"));
    let absolute = shared.path().join(&path);
    fs::create_dir_all(absolute.parent().unwrap()).unwrap();
    let bytes = b"fixture bytes stand in for already verified media";
    fs::write(&absolute, bytes).unwrap();
    let media = MediaFile {
        relative_path: path.to_str().unwrap().to_owned(),
        proof: Receipt { bytes: bytes.len() as u64, sha256: format!("{:x}", Sha256::digest(bytes)) },
    };
    let mut snapshot = PortableLibrary::default();
    snapshot.downloads.push(SavedDownload {
        identity: spec.identity, title: spec.title, season: spec.season, episode: spec.episode,
        media, subtitles: vec![],
    });
    snapshot.watching.push(WatchPosition {
        profile: "profile-one".into(), provider: "cinemana".into(), work: "work".into(), episode: "episode".into(),
        position_ms: 400, duration_ms: Some(500), updated_ms: 900,
    });
    snapshot.save(shared.path()).unwrap();
    let restored = PortableLibrary::load(shared.path()).unwrap();
    assert_eq!(snapshot, restored);
    assert_eq!(restored.downloads[0].media.verified_path(shared.path()).unwrap(), absolute);

    fs::write(&absolute, [0u8; 46]).unwrap();
    assert!(restored.downloads[0].media.verified_path(shared.path()).is_err());
    let mut foreign = restored.downloads[0].media.clone();
    foreign.relative_path = "../outside".into();
    assert!(foreign.verified_path(shared.path()).is_err());
}
