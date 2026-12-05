use cn_downloads::mux::{Ffmpeg, Sidecar};
use std::{fs, process::Command};
use tempfile::tempdir;
use tokio_util::sync::CancellationToken;

#[tokio::test]
async fn adds_subtitle_to_existing_mkv_and_preserves_its_streams() {
    let dir = tempdir().unwrap();
    let original = dir.path().join("original.srt");
    let added = dir.path().join("added.srt");
    let attachment = dir.path().join("info.txt");
    let input = dir.path().join("video.mkv");
    let output = dir.path().join("staged.mkv.part");
    fs::write(&original, "1\n00:00:00,000 --> 00:00:00,700\nOriginal\n").unwrap();
    fs::write(&added, "1\n00:00:00,000 --> 00:00:00,700\nأهلاً\n").unwrap();
    fs::write(&attachment, "attachment fixture").unwrap();
    assert!(Command::new("ffmpeg")
        .args(["-hide_banner", "-loglevel", "error", "-nostdin", "-f", "lavfi", "-i", "color=s=64x64:r=10",
            "-f", "lavfi", "-i", "sine=frequency=330", "-i"])
        .arg(&original)
        .args(["-t", "1", "-map", "0:v", "-map", "1:a", "-map", "2:s",
            "-c:v", "mpeg4", "-c:a", "aac", "-c:s", "srt", "-metadata:s:s:0", "language=eng",
            "-attach"])
        .arg(&attachment)
        .args(["-metadata:s:t:0", "mimetype=text/plain"])
        .arg(&input)
        .status().unwrap().success());

    let source = fs::read(&input).unwrap();
    Ffmpeg::new("ffmpeg", "ffprobe")
        .prepare(&input, &[
            Sidecar { file: &added, language: "ara", label: Some("عربية محسنة") },
            Sidecar { file: &original, language: "und", label: Some("Unlabelled language") },
        ], &output, &CancellationToken::new())
        .await.unwrap();
    assert_eq!(source, fs::read(&input).unwrap());

    let probe = Command::new("ffprobe")
        .args(["-v", "error", "-select_streams", "s", "-show_entries", "stream_tags=language", "-of", "csv=p=0"])
        .arg(&output).output().unwrap();
    assert!(probe.status.success());
    let languages = String::from_utf8(probe.stdout).unwrap();
    assert_eq!(languages.lines().filter(|line| !line.is_empty()).collect::<Vec<_>>(), ["ara", "eng"]);
    let title = Command::new("ffprobe")
        .args(["-v", "error", "-select_streams", "s:0", "-show_entries", "stream_tags=title", "-of", "csv=p=0"])
        .arg(&output).output().unwrap();
    assert!(title.status.success());
    assert_eq!(String::from_utf8(title.stdout).unwrap().trim(), "عربية محسنة");
    assert!(Command::new("ffmpeg").args(["-v", "error", "-i"]).arg(&output)
        .args(["-map", "0:v", "-map", "0:a", "-f", "null", "-"]).status().unwrap().success());
}
