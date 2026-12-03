use cn_downloads::transfer::{TransferError, TransferEvent, TransferRequest, Transport, Validator};
use reqwest::header::HeaderMap;
use std::io::{BufRead, BufReader, Write};
use std::net::TcpListener;
use std::thread;
use std::time::Duration;
use tempfile::tempdir;
use tokio_util::sync::CancellationToken;

fn server(response: &'static str) -> (reqwest::Url, thread::JoinHandle<String>) {
    let listener = TcpListener::bind("127.0.0.1:0").unwrap();
    let url = format!("http://{}/movie", listener.local_addr().unwrap()).parse().unwrap();
    let worker = thread::spawn(move || {
        let (mut socket, _) = listener.accept().unwrap();
        socket.set_read_timeout(Some(Duration::from_secs(5))).unwrap();
        let mut reader = BufReader::new(&mut socket);
        let mut request = String::new();
        loop {
            let mut line = String::new();
            if reader.read_line(&mut line).unwrap() == 0 || line == "\r\n" {
                break;
            }
            request.push_str(&line);
        }
        socket.write_all(response.as_bytes()).unwrap();
        request.to_lowercase()
    });
    (url, worker)
}

#[tokio::test]
async fn append_only_after_matching_strong_validator_and_range() {
    let dir = tempdir().unwrap();
    let file = dir.path().join("episode.part");
    std::fs::write(&file, b"abc").unwrap();
    let (url, worker) = server(
        "HTTP/1.1 206 Partial Content\r\nContent-Range: bytes 3-5/6\r\nContent-Length: 3\r\nETag: \"movie\"\r\nConnection: close\r\n\r\ndef",
    );
    let validator = Validator::from_etag("\"movie\"").unwrap();
    let mut events = Vec::new();
    let bytes = Transport::new().unwrap().fetch(
        TransferRequest { url, headers: &HeaderMap::new(), partial: &file, validator: Some(&validator) },
        &CancellationToken::new(),
        |event| { events.push(event); Ok(()) },
    ).await.unwrap();
    assert_eq!(bytes, 6);
    assert_eq!(std::fs::read(&file).unwrap(), b"abcdef");
    assert_eq!(events[0], TransferEvent::Headers { total: Some(6), validator: Some(validator) });
    let request = worker.join().unwrap();
    assert!(request.contains("range: bytes=3-"));
    assert!(request.contains("if-range: \"movie\""));
}

#[tokio::test]
async fn rejects_a_foreign_partial_without_touching_existing_bytes() {
    let dir = tempdir().unwrap();
    let file = dir.path().join("episode.part");
    std::fs::write(&file, b"abc").unwrap();
    let (url, worker) = server(
        "HTTP/1.1 206 Partial Content\r\nContent-Range: bytes 3-5/6\r\nContent-Length: 3\r\nETag: \"other\"\r\nConnection: close\r\n\r\ndef",
    );
    let error = Transport::new().unwrap().fetch(
        TransferRequest { url, headers: &HeaderMap::new(), partial: &file, validator: Validator::from_etag("\"movie\"").as_ref() },
        &CancellationToken::new(),
        |_| panic!("a rejected partial must not update the journal"),
    ).await.unwrap_err();
    assert!(matches!(error, TransferError::InvalidRange));
    assert_eq!(std::fs::read(&file).unwrap(), b"abc");
    worker.join().unwrap();
}

#[tokio::test]
async fn range_ignored_replaces_instead_of_appending() {
    let dir = tempdir().unwrap();
    let file = dir.path().join("episode.part");
    std::fs::write(&file, b"old bytes").unwrap();
    let (url, worker) = server(
        "HTTP/1.1 200 OK\r\nContent-Length: 3\r\nETag: \"new\"\r\nConnection: close\r\n\r\nnew",
    );
    Transport::new().unwrap().fetch(
        TransferRequest { url, headers: &HeaderMap::new(), partial: &file, validator: Validator::from_etag("\"old\"").as_ref() },
        &CancellationToken::new(),
        |_| Ok(()),
    ).await.unwrap();
    assert_eq!(std::fs::read(&file).unwrap(), b"new");
    worker.join().unwrap();
}
