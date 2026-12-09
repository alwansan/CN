use cn_downloads::mux::Ffmpeg;
use cn_downloads::pipeline::{Input, Pipeline};
use std::io::{BufRead, BufReader, Write};
use std::net::TcpListener;
use std::process::Command;
use std::sync::{Arc, Mutex, atomic::{AtomicBool, Ordering}};
use std::thread;
use std::time::Duration;
use tempfile::tempdir;
use tokio_util::sync::CancellationToken;

#[tokio::test]
async fn stages_network_inputs_publishes_mkv_and_reuses_the_receipt_after_restart() {
    run_case(None, false, false).await;
}

#[tokio::test]
async fn failed_subtitle_does_not_interrupt_video_and_restart_only_retries_that_track() {
    run_case(Some(SubtitleFailure::Unavailable), false, false).await;
}

#[tokio::test]
async fn unreadable_subtitle_is_fetched_again_instead_of_reusing_the_bad_response() {
    run_case(Some(SubtitleFailure::Unreadable), false, false).await;
}

#[tokio::test]
async fn invalid_downloaded_video_is_retained_without_switching_sources() {
    run_case(None, true, false).await;
}

#[tokio::test]
async fn interrupted_mux_is_rebuilt_from_verified_video_and_subtitles() {
    run_case(None, false, true).await;
}

#[derive(Clone, Copy)]
enum SubtitleFailure {
    Unavailable,
    Unreadable,
}

async fn run_case(subtitle_failure: Option<SubtitleFailure>, broken_video: bool, interrupted_mux: bool) {
    let sandbox = tempdir().unwrap();
    let movie = sandbox.path().join("fixture.mp4");
    let library = sandbox.path().join("Cinemana");
    assert!(Command::new("ffmpeg").args([
        "-v", "error", "-f", "lavfi", "-i", "color=s=64x64:r=10",
        "-f", "lavfi", "-i", "sine=frequency=330", "-t", "1", "-c:v", "mpeg4", "-c:a", "aac",
    ]).arg(&movie).status().unwrap().success());
    let bytes = std::fs::read(movie).unwrap();
    let listener = TcpListener::bind("127.0.0.1:0").unwrap();
    listener.set_nonblocking(true).unwrap();
    let base = format!("http://{}", listener.local_addr().unwrap());
    let requests = Arc::new(Mutex::new(Vec::new()));
    let collected = Arc::clone(&requests);
    let done = Arc::new(AtomicBool::new(false));
    let stopping = Arc::clone(&done);
    let server = thread::spawn(move || {
        let mut failure = subtitle_failure;
        while !stopping.load(Ordering::Relaxed) {
            let Ok((mut socket, _)) = listener.accept() else {
                thread::sleep(Duration::from_millis(5));
                continue;
            };
            socket.set_read_timeout(Some(Duration::from_secs(5))).unwrap();
            let mut reader = BufReader::new(&mut socket);
            let mut request = String::new();
            reader.read_line(&mut request).unwrap();
            loop {
                let mut line = String::new();
                if reader.read_line(&mut line).unwrap() == 0 || line == "\r\n" { break; }
            }
            let target = request.split_whitespace().nth(1).unwrap().to_owned();
            let body = match (target.as_str(), failure.take_if(|_| target == "/sub")) {
                ("/clip", _) => &bytes[..],
                ("/broken", _) => b"Not a playable MP4",
                ("/sub", Some(SubtitleFailure::Unavailable)) => {
                    collected.lock().unwrap().push(target);
                    socket.write_all(b"HTTP/1.1 503 Unavailable\r\nContent-Length: 0\r\nConnection: close\r\n\r\n").unwrap();
                    continue;
                }
                ("/sub", Some(SubtitleFailure::Unreadable)) => b"<html>Expired subtitle link</html>",
                _ => b"1\n00:00:00,000 --> 00:00:00,700\nOffline subtitle\n",
            };
            collected.lock().unwrap().push(target);
            write!(socket, "HTTP/1.1 200 OK\r\nContent-Length: {}\r\nConnection: close\r\n\r\n", body.len()).unwrap();
            socket.write_all(body).unwrap();
        }
    });
    let input = || -> Input {
        serde_json::from_value(serde_json::json!({
            "spec": {
                "identity": { "provider": "cinemana", "work": "work", "video": "episode", "variant": "720p" },
                "title": "Fixture Series", "season": 2, "episode": 3, "export_mkv": true,
                "subtitles": [{ "provider": "cinemana", "track": "s1", "language": "ara" }]
            },
            "video": { "url": format!("{base}/clip") },
            "subtitles": [{ "source": { "url": format!("{base}/sub") }, "format": "srt" }]
        })).unwrap()
    };
    let tools = Ffmpeg::new("ffmpeg", "ffprobe");
    if let Some(failure) = subtitle_failure {
        use cn_downloads::pipeline::PipelineError;
        let pipeline = Pipeline::open(library.clone()).unwrap();
        let error = pipeline.run(input(), &tools, &CancellationToken::new(), |_| Ok(()), || Ok(())).await.unwrap_err();
        match failure {
            SubtitleFailure::Unavailable => assert!(matches!(error, PipelineError::SubtitleSource(_))),
            SubtitleFailure::Unreadable => assert!(matches!(error, PipelineError::InvalidSubtitle)),
        }
        drop(pipeline);
    }
    if broken_video {
        let pipeline = Pipeline::open(library.clone()).unwrap();
        for route in ["/broken", "/clip"] {
            let mut broken = input();
            broken.video.url = format!("{base}{route}");
            assert!(matches!(
                pipeline.run(broken, &tools, &CancellationToken::new(), |_| Ok(()), || Ok(())).await,
                Err(cn_downloads::pipeline::PipelineError::Mux(cn_downloads::mux::MuxError::InvalidVideo)),
            ));
        }
        let input_file = library.join("work").join(input().spec.identity.token()).join("video.input");
        assert_eq!(std::fs::read(input_file).unwrap(), b"Not a playable MP4");
        done.store(true, Ordering::Relaxed);
        server.join().unwrap();
        let mut got = requests.lock().unwrap().clone();
        got.sort();
        assert_eq!(got, ["/broken", "/sub"]);
        return;
    }
    if interrupted_mux {
        let pipeline = Pipeline::open(library.clone()).unwrap();
        assert!(pipeline.run(input(), &tools, &CancellationToken::new(), |_| Ok(()), || {
            Err(std::io::Error::other("stop just before conversion"))
        }).await.is_err());
        drop(pipeline);
        let token = input().spec.identity.token();
        let capsule = library.join("work/data/cnm_recovery").join(format!("{token}.json"));
        let mut record: serde_json::Value = serde_json::from_slice(&std::fs::read(&capsule).unwrap()).unwrap();
        let attempt = record["next_attempt"].as_u64().unwrap();
        record["next_attempt"] = serde_json::json!(attempt + 1);
        record["mux"] = serde_json::json!({"Running": {"attempt": attempt}});
        std::fs::write(&capsule, record.to_string()).unwrap();
        std::fs::write(library.join("work").join(&token).join("mux.mkv.part"), b"interrupted mux").unwrap();
    }
    let pipeline = Pipeline::open(library.clone()).unwrap();
    let completed = pipeline.run(input(), &tools, &CancellationToken::new(), |_| Ok(()), || Ok(())).await.unwrap();
    assert!(completed.path.is_file());
    assert!(completed.relative_path.starts_with("Fixture Series/Season 2 Fixture Series"));
    let retry_work = library.join("work").join(input().spec.identity.token());
    assert!(!retry_work.exists());
    std::fs::create_dir_all(&retry_work).unwrap();
    std::fs::write(retry_work.join("leftover.part"), b"stale staging bytes").unwrap();

    drop(pipeline);
    let pipeline = Pipeline::open(library).unwrap();
    let recovered = pipeline.run(input(), &tools, &CancellationToken::new(), |_| panic!("video re-run"),
        || panic!("mux re-run")).await.unwrap();
    done.store(true, Ordering::Relaxed);
    server.join().unwrap();
    assert_eq!(completed.receipt, recovered.receipt);
    assert_eq!(completed.path, recovered.path);
    assert!(!retry_work.exists());
    let mut got = requests.lock().unwrap().clone();
    got.sort();
    assert_eq!(got, if subtitle_failure.is_some() { vec!["/clip", "/sub", "/sub"] } else { vec!["/clip", "/sub"] });
}
