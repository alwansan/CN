use reqwest::header::{
    ACCEPT_ENCODING, CONTENT_ENCODING, CONTENT_RANGE, ETAG, HeaderMap, HeaderValue, IF_RANGE,
    LOCATION, RANGE,
};
use reqwest::{Client, Response, StatusCode, Url, redirect::Policy};
use std::io::{self, SeekFrom};
use std::path::Path;
use std::time::{Duration, Instant};
use thiserror::Error;
use tokio::fs::OpenOptions;
use tokio::io::{AsyncReadExt, AsyncSeekExt, AsyncWriteExt};
use tokio_util::sync::CancellationToken;

#[derive(Debug, Error)]
pub enum TransferError {
    #[error("unsafe or invalid download URL")]
    InvalidUrl,
    #[error("download redirect rejected")]
    Redirect,
    #[error("download failed: HTTP {0}")]
    Http(StatusCode),
    #[error("unexpected HTTP range or encoding")]
    InvalidRange,
    #[error("download ended without the expected bytes")]
    Incomplete,
    #[error("the server did not confirm the saved video range")]
    ResumeUnconfirmed,
    #[error("the server returned a non-video response")]
    NonVideoResponse,
    #[error("download cancelled")]
    Cancelled,
    #[error("network read failed: {0}")]
    Network(reqwest::Error),
    #[error("download storage operation failed: {0}")]
    Io(#[from] io::Error),
}

#[derive(Clone, Debug, Eq, PartialEq)]
pub struct Validator(HeaderValue);

impl Validator {
    pub fn from_etag(value: &str) -> Option<Self> {
        if value.len() < 2 || !value.starts_with('"') || !value.ends_with('"') {
            return None;
        }
        if !value.as_bytes()[1..value.len() - 1]
            .iter()
            .all(|&byte| byte == 0x21 || (0x23..=0x7e).contains(&byte))
        {
            return None;
        }
        HeaderValue::from_str(value).ok().map(Self)
    }

    pub fn as_str(&self) -> &str {
        self.0.to_str().expect("validated ASCII ETag")
    }
}

pub struct TransferRequest<'a> {
    pub url: Url,
    pub headers: &'a HeaderMap,
    pub partial: &'a Path,
    pub validator: Option<&'a Validator>,
}

#[derive(Debug, Eq, PartialEq)]
pub enum TransferEvent {
    Headers {
        total: Option<u64>,
        validator: Option<Validator>,
    },
    Progress {
        received: u64,
        total: Option<u64>,
    },
    VideoCommitted,
}

pub struct Transport(Client);

impl Transport {
    pub fn new() -> Result<Self, TransferError> {
        Client::builder()
            .redirect(Policy::none())
            .connect_timeout(Duration::from_secs(30))
            .read_timeout(Duration::from_secs(60))
            .build()
            .map(Self)
            .map_err(network_error)
    }

    /// The caller owns this partial and persists Headers before returning from the callback.
    /// A URL refresh may keep the partial only when it resolves the same logical resource.
    pub async fn fetch(
        &self,
        request: TransferRequest<'_>,
        cancel: &CancellationToken,
        on_event: impl FnMut(TransferEvent) -> io::Result<()>,
    ) -> Result<u64, TransferError> {
        self.fetch_with_resume(request, cancel, None, on_event).await
    }

    pub(crate) async fn fetch_with_resume(
        &self,
        request: TransferRequest<'_>,
        cancel: &CancellationToken,
        video: Option<VideoResume>,
        mut on_event: impl FnMut(TransferEvent) -> io::Result<()>,
    ) -> Result<u64, TransferError> {
        validate_url(&request.url)?;
        check_cancelled(cancel)?;
        if video.is_some() && !crate::bandwidth::wait_for_video_policy(cancel).await {
            return Err(TransferError::Cancelled);
        }
        let saved_bytes = match tokio::fs::metadata(request.partial).await {
            Ok(meta) if meta.is_file() => meta.len(),
            Ok(_) => return Err(io::Error::from(io::ErrorKind::InvalidInput).into()),
            Err(error) if error.kind() == io::ErrorKind::NotFound => 0,
            Err(error) => return Err(error.into()),
        };
        let protected_resume = video.is_some() && saved_bytes > 0;
        let mut overlap = vec![0; if protected_resume { saved_bytes.min(64 * 1024) as usize } else { 0 }];
        let offset = if protected_resume {
            let offset = saved_bytes - overlap.len() as u64;
            let mut saved = tokio::fs::File::open(request.partial).await?;
            saved.seek(SeekFrom::Start(offset)).await?;
            saved.read_exact(&mut overlap).await?;
            offset
        } else if request.validator.is_some() { saved_bytes } else { 0 };
        let (mut response, mut offset) = self.request(&request, offset, protected_resume, cancel).await?;
        if response.status() == StatusCode::RANGE_NOT_SATISFIABLE && offset > 0 && !protected_resume {
            (response, offset) = self.request(&request, 0, false, cancel).await?;
        }
        let validator = response.headers().get(ETAG)
            .and_then(|value| value.to_str().ok())
            .and_then(Validator::from_etag);
        let (start, total) = if protected_resume {
            protected_response_length(&response, offset, saved_bytes, video.and_then(|v| v.total), request.validator, validator.as_ref())?
        } else {
            response_length(&response, offset, request.validator, validator.as_ref())?
        };
        if video.is_some() && response.headers().get(reqwest::header::CONTENT_TYPE)
            .and_then(|value| value.to_str().ok())
            .is_some_and(|value| matches!(value.split(';').next().unwrap_or("").trim().to_ascii_lowercase().as_str(),
                "text/html" | "application/json" | "application/xhtml+xml"))
        {
            return Err(TransferError::NonVideoResponse);
        }
        let mut output = OpenOptions::new()
            .create(true)
            .write(true)
            .truncate(false)
            .open(request.partial)
            .await?;

        if start == 0 && !protected_resume {
            // A new representation must not inherit any bytes from the previous validator,
            // even if the process stops between the journal update and the first body write.
            output.set_len(0).await?;
            output.sync_all().await?;
        } else if output.metadata().await?.len() != start {
            return Err(TransferError::InvalidRange);
        }
        output.seek(SeekFrom::Start(start)).await?;
        let mut headers = Some(TransferEvent::Headers { total, validator });
        if overlap.is_empty() {
            on_event(headers.take().expect("headers have not been sent"))?;
        }

        let mut received = start;
        let mut verified_bytes = 0;
        let mut refreshed = Instant::now();
        let result = async {
            loop {
                if video.is_some() && !crate::bandwidth::wait_for_video_policy(cancel).await {
                    return Err(TransferError::Cancelled);
                }
                let bytes = tokio::select! {
                    biased;
                    _ = cancel.cancelled() => return Err(TransferError::Cancelled),
                    bytes = response.chunk() => bytes.map_err(network_error)?,
                };
                let Some(bytes) = bytes else { break };
                let mut bytes = bytes.as_ref();
                if verified_bytes < overlap.len() {
                    let verified = (overlap.len() - verified_bytes).min(bytes.len());
                    if overlap[verified_bytes..verified_bytes + verified] != bytes[..verified] {
                        return Err(TransferError::ResumeUnconfirmed);
                    }
                    verified_bytes += verified;
                    bytes = &bytes[verified..];
                    if verified_bytes == overlap.len() {
                        on_event(headers.take().expect("headers were waiting for overlap verification"))?;
                    }
                }
                let next = received
                    .checked_add(bytes.len() as u64)
                    .ok_or(TransferError::Incomplete)?;
                if total.is_some_and(|total| next > total) {
                    return Err(TransferError::Incomplete);
                }
                if video.is_some() && !crate::bandwidth::pace_video(bytes.len(), cancel).await {
                    return Err(TransferError::Cancelled);
                }
                output.write_all(bytes).await?;
                received = next;
                if refreshed.elapsed() >= Duration::from_millis(350) && Some(received) != total {
                    on_event(TransferEvent::Progress { received, total })?;
                    refreshed = Instant::now();
                }
            }
            if verified_bytes != overlap.len() || received == 0 || total.is_some_and(|total| received != total) {
                return Err(TransferError::Incomplete);
            }
            check_cancelled(cancel)
        }.await;
        output.sync_all().await?;
        if result.is_err() && video.is_some() && received > start {
            on_event(TransferEvent::Progress { received, total })?;
        }
        result?;
        on_event(TransferEvent::Progress { received, total })?;
        Ok(received)
    }

    async fn request(
        &self,
        request: &TransferRequest<'_>,
        mut offset: u64,
        protected_resume: bool,
        cancel: &CancellationToken,
    ) -> Result<(Response, u64), TransferError> {
        let mut url = request.url.clone();
        let mut headers = request.headers.clone();
        headers.remove(RANGE);
        headers.remove(IF_RANGE);
        headers.remove(ACCEPT_ENCODING);
        headers.remove(reqwest::header::HOST);

        for _ in 0..=8 {
            let mut builder = self.0.get(url.clone())
                .headers(headers.clone())
                .header(ACCEPT_ENCODING, "identity");
            if protected_resume {
                // The CDN may redirect or rotate signatures. We never send an ETag
                // across origins; the returned range must prove its overlap locally.
                builder = builder.header(RANGE, format!("bytes={offset}-"));
            } else if offset > 0 {
                let validator = request.validator.ok_or(TransferError::InvalidRange)?;
                builder = builder
                    .header(RANGE, format!("bytes={offset}-"))
                    .header(IF_RANGE, validator.0.clone());
            }
            let response = tokio::select! {
                biased;
                _ = cancel.cancelled() => return Err(TransferError::Cancelled),
                response = builder.send() => response.map_err(network_error)?,
            };
            if !matches!(response.status().as_u16(), 301 | 302 | 303 | 307 | 308) {
                return Ok((response, offset));
            }
            let location = response.headers().get(LOCATION)
                .and_then(|value| value.to_str().ok())
                .ok_or(TransferError::Redirect)?;
            let next = url.join(location).map_err(|_| TransferError::Redirect)?;
            validate_url(&next)?;
            if url.scheme() == "https" && next.scheme() != "https" {
                return Err(TransferError::Redirect);
            }
            if next.origin() != url.origin() {
                // Provider-supplied credential headers must not flow to a new origin.
                headers.clear();
                if !protected_resume { offset = 0; }
            } else if next.path() != url.path() && !protected_resume {
                // A strong ETag scopes to one resource. A different redirect
                // path can use the same ETag for unrelated bytes.
                offset = 0;
            }
            url = next;
        }
        Err(TransferError::Redirect)
    }
}

#[derive(Clone, Copy)]
pub(crate) struct VideoResume {
    pub total: Option<u64>,
}

fn protected_response_length(
    response: &Response,
    requested: u64,
    saved_bytes: u64,
    saved_total: Option<u64>,
    old_validator: Option<&Validator>,
    new_validator: Option<&Validator>,
) -> Result<(u64, Option<u64>), TransferError> {
    if !response.status().is_success() {
        return Err(TransferError::Http(response.status()));
    }
    let range = response.headers().get(CONTENT_RANGE)
        .and_then(|value| value.to_str().ok())
        .and_then(parse_range);
    let Some((start, end, total)) = range else { return Err(TransferError::ResumeUnconfirmed) };
    let encoded = response.headers().get(CONTENT_ENCODING).is_some_and(|value| !value.as_bytes().eq_ignore_ascii_case(b"identity"));
    if response.status() != StatusCode::PARTIAL_CONTENT || encoded || start != requested || end < saved_bytes - 1
        || saved_total.is_some_and(|expected| expected != total)
        || matches!((old_validator, new_validator), (Some(old), Some(new)) if old != new)
        || response.content_length().is_some_and(|length| length != end - start + 1)
    {
        return Err(TransferError::ResumeUnconfirmed);
    }
    Ok((saved_bytes, Some(total)))
}

fn validate_url(url: &Url) -> Result<(), TransferError> {
    if !matches!(url.scheme(), "http" | "https") || url.host().is_none()
        || !url.username().is_empty() || url.password().is_some()
    {
        return Err(TransferError::InvalidUrl);
    }
    Ok(())
}

fn check_cancelled(cancel: &CancellationToken) -> Result<(), TransferError> {
    if cancel.is_cancelled() { Err(TransferError::Cancelled) } else { Ok(()) }
}

fn network_error(error: reqwest::Error) -> TransferError {
    TransferError::Network(error.without_url())
}

fn response_length(
    response: &Response,
    offset: u64,
    old_validator: Option<&Validator>,
    new_validator: Option<&Validator>,
) -> Result<(u64, Option<u64>), TransferError> {
    let code = response.status();
    if !code.is_success() {
        return Err(TransferError::Http(code));
    }
    if response.headers().get(CONTENT_ENCODING).is_some_and(|value| {
        !value.as_bytes().eq_ignore_ascii_case(b"identity")
    }) {
        return Err(TransferError::InvalidRange);
    }
    match code {
        StatusCode::OK => {
            if response.headers().contains_key(CONTENT_RANGE) {
                return Err(TransferError::InvalidRange);
            }
            Ok((0, response.content_length()))
        }
        StatusCode::PARTIAL_CONTENT if offset > 0 && old_validator == new_validator => {
            let (start, end, total) = response.headers().get(CONTENT_RANGE)
                .and_then(|value| value.to_str().ok())
                .and_then(parse_range)
                .ok_or(TransferError::InvalidRange)?;
            if start != offset || end != total - 1
                || response.content_length().is_some_and(|length| length != total - start)
            {
                return Err(TransferError::InvalidRange);
            }
            Ok((start, Some(total)))
        }
        _ => Err(TransferError::InvalidRange),
    }
}

fn parse_range(value: &str) -> Option<(u64, u64, u64)> {
    let (range, total) = value.trim().strip_prefix("bytes ")?.split_once('/')?;
    let (start, end) = range.split_once('-')?;
    let start = start.parse::<u64>().ok()?;
    let end = end.parse::<u64>().ok()?;
    let total = total.parse::<u64>().ok()?;
    (start <= end && end < total).then_some((start, end, total))
}

#[cfg(test)]
mod video_resume_tests {
    use super::*;
    use tokio::net::TcpListener;

    #[tokio::test]
    async fn a_resume_after_redirect_appends_only_after_verifying_overlap() {
        let origin = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let cdn = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let cdn_addr = cdn.local_addr().unwrap();
        let origin_url = Url::parse(&format!("http://{}/episode", origin.local_addr().unwrap())).unwrap();
        let first = tokio::spawn(async move {
            let (mut socket, _) = origin.accept().await.unwrap();
            let request = read_request(&mut socket).await;
            assert!(request.contains("authorization: Bearer test"));
            socket.write_all(format!("HTTP/1.1 302 Found\r\nLocation: http://{cdn_addr}/video\r\nContent-Length: 0\r\nConnection: close\r\n\r\n").as_bytes()).await.unwrap();
        });
        let second = tokio::spawn(async move {
            let (mut socket, _) = cdn.accept().await.unwrap();
            let request = read_request(&mut socket).await;
            assert!(request.contains("range: bytes=0-"));
            assert!(!request.contains("authorization:") && !request.contains("if-range:"));
            socket.write_all(b"HTTP/1.1 206 Partial Content\r\nContent-Range: bytes 0-5/6\r\nContent-Length: 6\r\nConnection: close\r\n\r\nabcdef").await.unwrap();
        });
        let directory = tempfile::tempdir().unwrap();
        let partial = directory.path().join("episode.part");
        std::fs::write(&partial, b"abc").unwrap();
        let mut headers = HeaderMap::new();
        headers.insert(reqwest::header::AUTHORIZATION, HeaderValue::from_static("Bearer test"));
        let length = Transport::new().unwrap().fetch_with_resume(
            TransferRequest { url: origin_url, headers: &headers, partial: &partial, validator: None },
            &CancellationToken::new(), Some(VideoResume { total: Some(6) }), |_| Ok(()),
        ).await.unwrap();
        assert_eq!(length, 6);
        assert_eq!(std::fs::read(&partial).unwrap(), b"abcdef");
        first.await.unwrap();
        second.await.unwrap();
    }

    #[tokio::test]
    async fn an_ignored_range_or_changed_overlap_does_not_truncate_the_video() {
        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let url = Url::parse(&format!("http://{}/video", listener.local_addr().unwrap())).unwrap();
        let responder = tokio::spawn(async move {
            for reply in [
                "HTTP/1.1 200 OK\r\nContent-Length: 6\r\nConnection: close\r\n\r\nabcdef",
                "HTTP/1.1 206 Partial Content\r\nContent-Length: 6\r\nContent-Range: bytes 0-5/6\r\nConnection: close\r\n\r\nxyzdef",
                "HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n",
            ] {
                let (mut socket, _) = listener.accept().await.unwrap();
                assert!(read_request(&mut socket).await.contains("range: bytes=0-"));
                socket.write_all(reply.as_bytes()).await.unwrap();
            }
        });
        let directory = tempfile::tempdir().unwrap();
        let partial = directory.path().join("episode.part");
        std::fs::write(&partial, b"abc").unwrap();
        let transport = Transport::new().unwrap();
        for attempt in 0..3 {
            let result = transport.fetch_with_resume(
                TransferRequest { url: url.clone(), headers: &HeaderMap::new(), partial: &partial, validator: None },
                &CancellationToken::new(), Some(VideoResume { total: Some(6) }),
                |_| panic!("Unverified data cannot update the saved checkpoint"),
            ).await;
            if attempt == 2 {
                assert!(matches!(result, Err(TransferError::Http(StatusCode::NOT_FOUND))));
            } else {
                assert!(matches!(result, Err(TransferError::ResumeUnconfirmed)));
            }
            assert_eq!(std::fs::read(&partial).unwrap(), b"abc");
        }
        responder.await.unwrap();
    }

    #[tokio::test]
    async fn streams_a_sidecar_beyond_both_former_size_thresholds() {
        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let url = Url::parse(&format!("http://{}/large.ass", listener.local_addr().unwrap())).unwrap();
        let block = vec![b';'; 1024 * 1024];
        let bytes = (block.len() * 65) as u64;
        let sender = tokio::spawn(async move {
            let (mut socket, _) = listener.accept().await.unwrap();
            read_request(&mut socket).await;
            socket.write_all(format!("HTTP/1.1 200 OK\r\nContent-Length: {bytes}\r\nConnection: close\r\n\r\n").as_bytes()).await.unwrap();
            for _ in 0..65 { socket.write_all(&block).await.unwrap(); }
        });
        let directory = tempfile::tempdir().unwrap();
        let partial = directory.path().join("large.ass.part");
        let length = Transport::new().unwrap().fetch(
            TransferRequest { url, headers: &HeaderMap::new(), partial: &partial, validator: None },
            &CancellationToken::new(), |_| Ok(()),
        ).await.unwrap();
        assert_eq!(length, bytes);
        assert_eq!(std::fs::metadata(&partial).unwrap().len(), bytes);
        sender.await.unwrap();
    }

    async fn read_request(socket: &mut tokio::net::TcpStream) -> String {
        let mut request = Vec::new();
        while !request.ends_with(b"\r\n\r\n") {
            assert!(request.len() < 8192);
            request.push(socket.read_u8().await.unwrap());
        }
        String::from_utf8(request).unwrap()
    }
}
