use crate::bandwidth::{
    MetadataActivity, metadata_parallel, metadata_retry_delay, report_metadata,
};
use futures_util::{StreamExt, stream::FuturesUnordered};
use reqwest::{Client, redirect::Policy};
use serde::Serialize;
use serde_json::Value;
use std::io;
use std::sync::LazyLock;
use std::time::{Duration, Instant};
use tokio::sync::Semaphore;
use tokio_util::sync::CancellationToken;

static HTTP_SLOTS: LazyLock<Semaphore> = LazyLock::new(|| Semaphore::new(100));
const BASE: &str = "https://cinemana.shabakaty.cc/api/android/";
const MAX_PAYLOAD: usize = 512 * 1024;

#[derive(Serialize)]
pub(crate) struct EpisodeMetadata {
    id: String,
    status: u16,
    variants: Option<Value>,
    detail: Option<Value>,
}

struct RequestError {
    status: u16,
    retry: Option<Duration>,
}

impl From<u16> for RequestError {
    fn from(status: u16) -> Self {
        Self {
            status,
            retry: None,
        }
    }
}

fn native_id(value: &str) -> bool {
    !value.is_empty()
        && value.len() <= 32
        && !value.starts_with('0')
        && value.bytes().all(|ch| ch.is_ascii_digit())
}

pub(crate) async fn fetch_wave(
    ids: &[String],
    with_detail: bool,
    maximum: usize,
    cancel: &CancellationToken,
    send: impl FnMut(EpisodeMetadata) -> io::Result<()>,
) -> io::Result<()> {
    fetch_wave_from(BASE, ids, with_detail, maximum, cancel, send).await
}

async fn fetch_wave_from(
    base: &str,
    ids: &[String],
    with_detail: bool,
    maximum: usize,
    cancel: &CancellationToken,
    mut send: impl FnMut(EpisodeMetadata) -> io::Result<()>,
) -> io::Result<()> {
    if ids.is_empty() || ids.len() > 100 || ids.iter().any(|id| !native_id(id)) {
        return Err(io::ErrorKind::InvalidInput.into());
    }
    if !metadata_retry_delay().is_zero() {
        return send(EpisodeMetadata {
            id: ids[0].clone(),
            status: 429,
            variants: None,
            detail: None,
        });
    }
    let client = Client::builder()
        .redirect(Policy::none())
        .connect_timeout(Duration::from_secs(5))
        .timeout(Duration::from_secs(12))
        .user_agent("Android; CN Cinemana")
        .build()
        .map_err(io::Error::other)?;
    let _priority = MetadataActivity::begin();
    let mut remaining = ids.iter();
    let mut queue = FuturesUnordered::new();
    let mut attempted = 0;
    let mut failed = 0;
    let mut started = Instant::now();
    loop {
        let parallel = metadata_parallel(maximum);
        while queue.len() < parallel {
            let Some(id) = remaining.next() else { break };
            queue.push(resolve(&client, base, id, with_detail));
        }
        let response = tokio::select! {
            _ = cancel.cancelled() => return Err(io::ErrorKind::Interrupted.into()),
            response = queue.next() => response,
        };
        let Some((response, retry)) = response else {
            break;
        };
        attempted += 1;
        failed += usize::from(response.status != 200);
        send(response)?;
        if retry.is_some() || attempted >= 12 {
            report_metadata(attempted, failed, started.elapsed(), retry);
            if retry.is_some() {
                return Ok(()); // Journal the replies already delivered; retry the unsent episodes later.
            }
            (attempted, failed, started) = (0, 0, Instant::now());
        }
    }
    report_metadata(attempted, failed, started.elapsed(), None);
    Ok(())
}

async fn resolve(
    client: &Client,
    base: &str,
    id: &str,
    with_detail: bool,
) -> (EpisodeMetadata, Option<Duration>) {
    let variants_path = format!("{base}transcoddedFiles/id/{id}");
    let detail_path = format!("{base}allVideoInfo/id/{id}");
    let variants = get_json(client, &variants_path).await;
    // A missing or rejected transcode list does not justify a second request for subtitles.
    // Keep one network request per episode in flight, including on HTTP/1 servers.
    let detail = match &variants {
        Ok(Value::Array(variants)) if with_detail && !variants.is_empty() =>
            get_json(client, &detail_path).await.map(Some),
        _ => Ok(None),
    };
    let (status, variants, detail, retry) = match (variants, detail) {
        (Ok(variants), Ok(detail)) => (200, Some(variants), detail, None),
        (variants, detail) => {
            let errors = [variants.err(), detail.err()];
            let retry = errors
                .iter()
                .flatten()
                .filter_map(|error| error.retry)
                .max();
            let status = if retry.is_some() {
                429
            } else {
                errors
                    .iter()
                    .flatten()
                    .map(|error| error.status)
                    .max()
                    .unwrap_or(502)
            };
            (status, None, None, retry)
        }
    };
    (
        EpisodeMetadata {
            id: id.to_owned(),
            status,
            variants,
            detail,
        },
        retry,
    )
}

async fn get_json(client: &Client, url: &str) -> Result<Value, RequestError> {
    let _permit = HTTP_SLOTS.acquire().await.map_err(|_| 503u16)?;
    let mut response = client
        .get(url)
        .header("Accept", "application/json")
        .send()
        .await
        .map_err(|error| if error.is_timeout() { 504u16 } else { 503u16 })?;
    if !response.status().is_success() {
        let status = response.status().as_u16();
        let retry = (status == 429).then(|| {
            let seconds = response
                .headers()
                .get("Retry-After")
                .and_then(|value| value.to_str().ok())
                .and_then(|value| value.parse::<u64>().ok())
                .unwrap_or(20);
            Duration::from_secs(seconds.clamp(20, 24 * 60 * 60))
        });
        return Err(RequestError { status, retry });
    }
    if response
        .content_length()
        .is_some_and(|len| len > MAX_PAYLOAD as u64)
    {
        return Err(502.into());
    }
    let mut body = Vec::new();
    while let Some(chunk) = response.chunk().await.map_err(|_| 503u16)? {
        if body.len().saturating_add(chunk.len()) > MAX_PAYLOAD {
            return Err(502.into());
        }
        body.extend_from_slice(&chunk);
    }
    crate::bandwidth::observe_metadata(body.len());
    serde_json::from_slice(&body).map_err(|_| 502.into())
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::collections::HashSet;
    use tokio::io::{AsyncReadExt, AsyncWriteExt};
    use tokio::net::TcpListener;

    #[test]
    fn native_ids_do_not_allow_path_or_query_fragments() {
        assert!(native_id("123456789"));
        for id in ["", "0001", "1/2", "1?level=0", "1e6", "-1"] {
            assert!(!native_id(id));
        }
    }

    #[tokio::test]
    async fn one_hundred_replies_stream_without_waiting_for_the_slowest_episode() {
        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let base = format!("http://{}/", listener.local_addr().unwrap());
        let server = tokio::spawn(async move {
            while let Ok((mut socket, _)) = listener.accept().await {
                tokio::spawn(async move {
                    let mut request = [0; 2048];
                    let received = socket.read(&mut request).await.unwrap();
                    let request = String::from_utf8_lossy(&request[..received]);
                    let target = request.split_ascii_whitespace().nth(1).unwrap();
                    assert!(target.starts_with("/transcoddedFiles/id/"));
                    if target.ends_with("/1") {
                        tokio::time::sleep(Duration::from_millis(150)).await;
                    }
                    socket
                        .write_all(
                            b"HTTP/1.1 200 OK\r\nConnection: close\r\nContent-Length: 2\r\n\r\n[]",
                        )
                        .await
                        .unwrap();
                });
            }
        });
        let ids: Vec<_> = (1..=100).map(|id| id.to_string()).collect();
        let mut replies = Vec::new();
        fetch_wave_from(
            &base,
            &ids,
            true,
            100,
            &CancellationToken::new(),
            |episode| {
                assert_eq!(episode.status, 200);
                assert_eq!(episode.variants, Some(serde_json::json!([])));
                assert!(episode.detail.is_none());
                replies.push(episode.id);
                Ok(())
            },
        )
        .await
        .unwrap();
        server.abort();
        assert_ne!(replies.first().unwrap(), "1");
        assert_eq!(
            replies.iter().collect::<HashSet<_>>(),
            ids.iter().collect::<HashSet<_>>()
        );
    }
}
