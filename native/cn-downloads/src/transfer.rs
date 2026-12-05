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
use tokio::io::{AsyncSeekExt, AsyncWriteExt};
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
        self.fetch_bounded(request, cancel, None, false, on_event).await
    }

    pub(crate) async fn fetch_bounded(
        &self,
        request: TransferRequest<'_>,
        cancel: &CancellationToken,
        max_bytes: Option<u64>,
        pace: bool,
        mut on_event: impl FnMut(TransferEvent) -> io::Result<()>,
    ) -> Result<u64, TransferError> {
        validate_url(&request.url)?;
        check_cancelled(cancel)?;
        let offset = match (request.validator, tokio::fs::metadata(request.partial).await) {
            (Some(_), Ok(meta)) if meta.is_file() => meta.len(),
            (_, Ok(meta)) if !meta.is_file() => return Err(io::Error::from(io::ErrorKind::InvalidInput).into()),
            (_, Err(error)) if error.kind() != io::ErrorKind::NotFound => return Err(error.into()),
            _ => 0,
        };
        let (mut response, mut offset) = self.request(&request, offset, cancel).await?;
        if response.status() == StatusCode::RANGE_NOT_SATISFIABLE && offset > 0 {
            (response, offset) = self.request(&request, 0, cancel).await?;
        }
        let validator = response.headers().get(ETAG)
            .and_then(|value| value.to_str().ok())
            .and_then(Validator::from_etag);
        let (start, total) = response_length(&response, offset, request.validator, validator.as_ref())?;
        if pace && response.headers().get(reqwest::header::CONTENT_TYPE)
            .and_then(|value| value.to_str().ok())
            .is_some_and(|value| matches!(value.split(';').next().unwrap_or("").trim().to_ascii_lowercase().as_str(),
                "text/html" | "application/json" | "application/xhtml+xml"))
        {
            return Err(TransferError::Incomplete);
        }
        if max_bytes.is_some_and(|max| start > max || total.is_some_and(|value| value > max)) {
            return Err(TransferError::Incomplete);
        }
        let mut output = OpenOptions::new()
            .create(true)
            .write(true)
            .truncate(false)
            .open(request.partial)
            .await?;

        if start == 0 {
            // A new representation must not inherit any bytes from the previous validator,
            // even if the process stops between the journal update and the first body write.
            output.set_len(0).await?;
            output.sync_all().await?;
        } else if output.metadata().await?.len() != start {
            return Err(TransferError::InvalidRange);
        }
        output.seek(SeekFrom::Start(start)).await?;
        on_event(TransferEvent::Headers { total, validator })?;

        let mut received = start;
        let mut refreshed = Instant::now();
        let result = async {
            loop {
                let bytes = tokio::select! {
                    biased;
                    _ = cancel.cancelled() => return Err(TransferError::Cancelled),
                    bytes = response.chunk() => bytes.map_err(network_error)?,
                };
                let Some(bytes) = bytes else { break };
                let next = received
                    .checked_add(bytes.len() as u64)
                    .ok_or(TransferError::Incomplete)?;
                if total.is_some_and(|total| next > total) || max_bytes.is_some_and(|max| next > max) {
                    return Err(TransferError::Incomplete);
                }
                if pace && !crate::bandwidth::pace_video(bytes.len(), cancel).await {
                    return Err(TransferError::Cancelled);
                }
                output.write_all(&bytes).await?;
                received = next;
                if refreshed.elapsed() >= Duration::from_millis(350) && Some(received) != total {
                    on_event(TransferEvent::Progress { received, total })?;
                    refreshed = Instant::now();
                }
            }
            if received == 0 || total.is_some_and(|total| received != total) {
                return Err(TransferError::Incomplete);
            }
            check_cancelled(cancel)
        }.await;
        output.sync_all().await?;
        result?;
        on_event(TransferEvent::Progress { received, total })?;
        Ok(received)
    }

    async fn request(
        &self,
        request: &TransferRequest<'_>,
        mut offset: u64,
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
            if offset > 0 {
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
                offset = 0;
            } else if next.path() != url.path() {
                // A strong ETag scopes to one resource. A different redirect
                // path can use the same ETag for unrelated bytes.
                offset = 0;
            }
            url = next;
        }
        Err(TransferError::Redirect)
    }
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
