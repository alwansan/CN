use cn_downloads::{DownloadSpec, Identity, Intent, Journal, JournalError, Queue, Receipt, Stage, Subtitle, Task};
use tempfile::tempdir;

fn episode(id: &str) -> DownloadSpec {
    DownloadSpec {
        identity: Identity {
            provider: "cinemana".into(),
            work: "work-1".into(),
            video: id.into(),
            variant: "720p".into(),
        },
        title: "عمل".into(),
        season: Some(1),
        episode: Some(2),
        subtitles: vec![Subtitle {
            provider: "cinemana".into(),
            track: format!("{id}:ar"),
            language: "ara".into(),
        }],
        export_mkv: true,
    }
}

fn receipt() -> Receipt {
    Receipt { bytes: 140, sha256: "a".repeat(64) }
}

#[test]
fn video_slots_do_not_block_subtitle_queue_and_mux_waits_for_both() {
    let dir = tempdir().unwrap();
    let mut journal = Journal::open(dir.path()).unwrap();
    let first = journal.enqueue(episode("e2")).unwrap();
    let second = journal.enqueue(episode("e3")).unwrap();
    let video = journal.claim(Queue::Video, 1).unwrap().unwrap();
    assert_eq!(video.token, first);
    assert!(journal.claim(Queue::Video, 1).unwrap().is_none());
    let subtitles = journal.claim(Queue::Subtitle, 1).unwrap().unwrap();
    assert_eq!(subtitles.token, first);
    assert_eq!(subtitles.task, Task::Subtitle(0));
    assert!(journal.claim(Queue::Mux, 3).unwrap().is_none());

    journal.prepare(&video, receipt()).unwrap();
    assert!(journal.claim(Queue::Video, 1).unwrap().is_none());
    journal.acknowledge(&video, &receipt()).unwrap();
    assert_eq!(journal.claim(Queue::Video, 1).unwrap().unwrap().token, second);
    assert!(journal.claim(Queue::Mux, 3).unwrap().is_none());

    journal.prepare(&subtitles, receipt()).unwrap();
    journal.acknowledge(&subtitles, &receipt()).unwrap();
    assert_eq!(journal.claim(Queue::Mux, 3).unwrap().unwrap().token, first);
    assert_eq!(journal.claim(Queue::Subtitle, 1).unwrap().unwrap().token, second);
}

#[test]
fn restart_requeues_inflight_video_and_recovers_prepared_subtitle() {
    let dir = tempdir().unwrap();
    let mut journal = Journal::open(dir.path()).unwrap();
    let token = journal.enqueue(episode("e2")).unwrap();
    let video = journal.claim(Queue::Video, 3).unwrap().unwrap();
    let subtitle = journal.claim(Queue::Subtitle, 1).unwrap().unwrap();
    journal.prepare(&subtitle, receipt()).unwrap();
    assert!(Journal::open(dir.path()).is_err());
    drop(journal);

    let mut reopened = Journal::open(dir.path()).unwrap();
    assert_eq!(reopened.job(&token).unwrap().video, Stage::Pending);
    assert_eq!(reopened.prepared(), vec![(subtitle.clone(), receipt())]);
    assert!(reopened.publishable(&subtitle));
    assert!(reopened.acknowledge(&subtitle, &Receipt { bytes: 1, ..receipt() }).is_err());
    reopened.acknowledge(&subtitle, &receipt()).unwrap();
    let retried_video = reopened.claim(Queue::Video, 1).unwrap().unwrap();
    assert_ne!(video.attempt, retried_video.attempt);
    assert!(matches!(reopened.prepare(&video, receipt()), Err(JournalError::StaleLease)));
}

#[test]
fn pause_and_cancel_prevent_late_publication() {
    let dir = tempdir().unwrap();
    let mut journal = Journal::open(dir.path()).unwrap();
    let spec = episode("e2");
    let token = journal.enqueue(spec.clone()).unwrap();
    let video = journal.claim(Queue::Video, 1).unwrap().unwrap();
    journal.prepare(&video, receipt()).unwrap();
    journal.set_intent(&token, Intent::Paused).unwrap();
    assert!(!journal.publishable(&video));
    assert!(journal.acknowledge(&video, &receipt()).is_err());
    assert!(journal.prepared().is_empty());
    assert_eq!(journal.enqueue(spec.clone()).unwrap(), token);
    assert_eq!(journal.job(&token).unwrap().intent, Intent::Paused);
    journal.set_intent(&token, Intent::Run).unwrap();
    assert!(journal.publishable(&video));
    journal.set_intent(&token, Intent::Cancelled).unwrap();
    drop(journal);

    let mut reopened = Journal::open(dir.path()).unwrap();
    assert!(!reopened.publishable(&video));
    assert_eq!(reopened.enqueue(spec).unwrap(), token);
    assert_eq!(reopened.job(&token).unwrap().intent, Intent::Cancelled);
    assert!(reopened.claim(Queue::Video, 1).unwrap().is_none());
}

#[test]
fn cancelled_running_worker_occupies_slot_until_it_stops_writing() {
    let dir = tempdir().unwrap();
    let mut journal = Journal::open(dir.path()).unwrap();
    let first = journal.enqueue(episode("e2")).unwrap();
    let second = journal.enqueue(episode("e3")).unwrap();
    let video = journal.claim(Queue::Video, 1).unwrap().unwrap();
    journal.set_intent(&first, Intent::Cancelled).unwrap();
    assert!(journal.prepare(&video, receipt()).is_err());
    assert!(journal.claim(Queue::Video, 1).unwrap().is_none());
    journal.stop(&video).unwrap();
    assert_eq!(journal.claim(Queue::Video, 1).unwrap().unwrap().token, second);
}

#[test]
fn a_paused_prepared_result_does_not_block_another_video() {
    let dir = tempdir().unwrap();
    let mut journal = Journal::open(dir.path()).unwrap();
    let first = journal.enqueue(episode("e2")).unwrap();
    let second = journal.enqueue(episode("e3")).unwrap();
    let video = journal.claim(Queue::Video, 1).unwrap().unwrap();
    journal.prepare(&video, receipt()).unwrap();
    journal.set_intent(&first, Intent::Paused).unwrap();
    assert_eq!(journal.claim(Queue::Video, 1).unwrap().unwrap().token, second);
}
