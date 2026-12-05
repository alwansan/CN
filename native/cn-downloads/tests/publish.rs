use cn_downloads::{DownloadSpec, Identity, Journal, Queue, Stage, Task, publish::{PublishError, proof, publish}};
use std::fs;
use tempfile::tempdir;

fn download() -> DownloadSpec {
    DownloadSpec {
        identity: Identity { provider: "cnm".into(), work: "work".into(), video: "episode".into(), variant: "720p".into() },
        title: "Series".into(), season: Some(1), episode: Some(2), subtitles: vec![], export_mkv: true,
    }
}

#[test]
fn next_process_adopts_a_published_mkv_after_death_before_journal_ack() {
    let dir = tempdir().unwrap();
    let mut journal = Journal::open(dir.path().join("journal")).unwrap();
    let token = journal.enqueue(download()).unwrap();
    let lease = journal.claim(Queue::Video, 2).unwrap().unwrap();
    let video = dir.path().join("video.mp4");
    let staged = dir.path().join("episode.staged");
    let visible = dir.path().join("episode.mkv");
    fs::write(&video, b"verified source fixture").unwrap();
    fs::write(&staged, b"staged media fixture").unwrap();
    let receipt = proof(&video).unwrap();
    journal.prepare(&lease, receipt.clone()).unwrap();
    journal.acknowledge(&lease, &receipt).unwrap();
    let mux = journal.claim(Queue::Mux, 3).unwrap().unwrap();
    let receipt = proof(&staged).unwrap();
    journal.prepare(&mux, receipt.clone()).unwrap();
    fs::hard_link(&staged, &visible).unwrap();
    drop(journal);

    let mut journal = Journal::open(dir.path().join("journal")).unwrap();
    assert_eq!(journal.prepared(), vec![(mux.clone(), receipt.clone())]);
    assert_eq!(publish(&mut journal, &mux, &staged, &visible).unwrap(), receipt);
    assert!(matches!(journal.job(&token).unwrap().stage(Task::Mux), Some(Stage::Done { .. })));
    assert!(video.is_file());
    assert!(staged.is_file());
}

#[test]
fn a_foreign_final_path_is_never_overwritten() {
    let dir = tempdir().unwrap();
    let mut journal = Journal::open(dir.path().join("journal")).unwrap();
    journal.enqueue(download()).unwrap();
    let lease = journal.claim(Queue::Video, 1).unwrap().unwrap();
    let staged = dir.path().join("episode.part");
    let visible = dir.path().join("episode.mp4");
    fs::write(&staged, b"ours").unwrap();
    fs::write(&visible, b"other").unwrap();
    journal.prepare(&lease, proof(&staged).unwrap()).unwrap();
    assert!(matches!(publish(&mut journal, &lease, &staged, &visible), Err(PublishError::Conflict)));
    assert_eq!(fs::read(&visible).unwrap(), b"other");
    assert!(journal.publishable(&lease));
}
