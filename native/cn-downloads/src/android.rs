use crate::mux::Ffmpeg;
use crate::pipeline::{Limits, Pipeline, PipelineError};
use crate::transfer::{TransferError, TransferEvent, TransferRequest, Transport, Validator};
use jni::JNIEnv;
use jni::objects::{JByteArray, JObject, JString, JValue};
use jni::sys::{jint, jlong, jstring};
use reqwest::Url;
use reqwest::header::{HeaderMap, HeaderName, HeaderValue};
use std::collections::{BTreeMap, HashMap};
use std::io;
use std::panic::{AssertUnwindSafe, catch_unwind};
use std::path::{Path, PathBuf};
use std::sync::{Arc, LazyLock, Mutex};
use tokio_util::sync::CancellationToken;

#[derive(Default)]
struct Operations {
    last_id: jlong,
    active: HashMap<jlong, CancellationToken>,
}

static OPERATIONS: LazyLock<Mutex<Operations>> =
    LazyLock::new(|| Mutex::new(Operations::default()));

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_nuvio_app_features_downloads_AndroidRustTransfer_createNative(
    _: JNIEnv<'_>,
    _: JObject<'_>,
) -> jlong {
    let Ok(mut operations) = OPERATIONS.lock() else { return 0 };
    let Some(id) = operations.last_id.checked_add(1) else { return 0 };
    operations.last_id = id;
    operations.active.insert(id, CancellationToken::new());
    id
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_nuvio_app_features_downloads_AndroidRustTransfer_cancelNative(
    _: JNIEnv<'_>,
    _: JObject<'_>,
    id: jlong,
) {
    if let Ok(operations) = OPERATIONS.lock()
        && let Some(operation) = operations.active.get(&id)
    {
        operation.cancel();
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_nuvio_app_features_downloads_AndroidRustTransfer_releaseNative(
    _: JNIEnv<'_>,
    _: JObject<'_>,
    id: jlong,
) {
    if let Ok(mut operations) = OPERATIONS.lock() {
        operations.active.remove(&id);
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_nuvio_app_features_downloads_AndroidRustTransfer_executeNative(
    mut env: JNIEnv<'_>,
    _: JObject<'_>,
    id: jlong,
    url: JString<'_>,
    headers: JString<'_>,
    partial: JString<'_>,
    validator: JString<'_>,
    events: JObject<'_>,
) -> jint {
    let result = catch_unwind(AssertUnwindSafe(|| -> Result<(), TransferError> {
        let cancel = operation(id).ok_or(TransferError::Cancelled)?;
        let url = read_string(&mut env, &url)?.parse::<Url>().map_err(|_| TransferError::InvalidUrl)?;
        let raw = read_string(&mut env, &headers)?;
        let mut headers = HeaderMap::new();
        let parsed: BTreeMap<String, String> = serde_json::from_str(&raw).map_err(|_| invalid_input())?;
        for (key, value) in parsed {
            let name = HeaderName::try_from(key).map_err(|_| invalid_input())?;
            let value = HeaderValue::try_from(value).map_err(|_| invalid_input())?;
            headers.insert(name, value);
        }
        let path = read_string(&mut env, &partial)?;
        let validator = Validator::from_etag(&read_string(&mut env, &validator)?);
        let runtime = tokio::runtime::Builder::new_current_thread().enable_all().build()?;
        let transport = Transport::new()?;
        runtime.block_on(transport.fetch(
            TransferRequest { url, headers: &headers, partial: Path::new(&path), validator: validator.as_ref() },
            &cancel,
            |event| report(&mut env, &events, event),
        ))?;
        Ok(())
    }));
    // A Kotlin exception raised in a callback stays pending in JNI and is rethrown
    // when control returns to Kotlin; do not clear it or retry the callback.
    match result {
        Ok(Ok(())) => 0,
        Ok(Err(TransferError::Http(status))) => jint::from(status.as_u16()),
        Ok(Err(TransferError::Cancelled)) => -2,
        Ok(Err(TransferError::InvalidRange | TransferError::Incomplete)) => -3,
        Ok(Err(TransferError::InvalidUrl | TransferError::Redirect)) => -4,
        _ => -1,
    }
}

fn read_string(env: &mut JNIEnv<'_>, value: &JString<'_>) -> io::Result<String> {
    env.get_string(value).map(Into::into).map_err(|_| invalid_input())
}

fn invalid_input() -> io::Error {
    io::Error::from(io::ErrorKind::InvalidInput)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_nuvio_app_features_downloads_AndroidRustTransfer_networkPolicyNative(
    _: JNIEnv<'_>, _: JObject<'_>, automatic: jni::sys::jboolean, video_rate: jlong, download_share: jint,
    full_download_speed: jni::sys::jboolean,
) {
    crate::bandwidth::set_network_policy(
        automatic != 0, video_rate.max(0) as u64, download_share.clamp(0, 100) as u8,
        full_download_speed != 0,
    );
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_nuvio_app_features_downloads_AndroidRustTransfer_foregroundNetworkNative(
    _: JNIEnv<'_>, _: JObject<'_>, bytes: jlong,
) {
    crate::bandwidth::foreground_activity(bytes.max(0) as u64);
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_nuvio_app_features_downloads_AndroidRustTransfer_metadataWaveNative(
    mut env: JNIEnv<'_>,
    _: JObject<'_>,
    operation_id: jlong,
    ids: JString<'_>,
    with_detail: jni::sys::jboolean,
    parallel: jint,
    events: JObject<'_>,
) -> jint {
    let result = catch_unwind(AssertUnwindSafe(|| -> io::Result<()> {
        let cancel = operation(operation_id).ok_or(io::ErrorKind::Interrupted)?;
        let ids: Vec<String> = serde_json::from_str(&read_string(&mut env, &ids)?)?;
        let runtime = tokio::runtime::Builder::new_current_thread().enable_all().build()?;
        runtime.block_on(crate::cinemana_metadata::fetch_wave(
            &ids, with_detail != 0, parallel.clamp(1, 100) as usize, &cancel, |reply| {
                let payload = serde_json::to_string(&reply)?;
                env.with_local_frame(8, |env| -> jni::errors::Result<()> {
                    let payload = JObject::from(env.new_string(payload)?);
                    env.call_method(&events, "episode", "(Ljava/lang/String;)V", &[JValue::Object(&payload)])?;
                    Ok(())
                }).map_err(io::Error::other)
            },
        ))
    }));
    if matches!(result, Ok(Ok(()))) { 0 } else { -1 }
}

fn report(env: &mut JNIEnv<'_>, events: &JObject<'_>, event: TransferEvent) -> io::Result<()> {
    let optional_size = |value: Option<u64>| {
        value.map(i64::try_from).transpose().map(|v| v.unwrap_or(-1)).map_err(|_| invalid_input())
    };
    let result = match event {
        TransferEvent::Headers { total, validator } => {
            let tag = match validator {
                Some(validator) => JObject::from(env.new_string(validator.as_str()).map_err(|_| invalid_input())?),
                None => JObject::null(),
            };
            env.call_method(events, "headers", "(JLjava/lang/String;)V", &[JValue::Long(optional_size(total)?), JValue::Object(&tag)])
        }
        TransferEvent::Progress { received, total } => {
            env.call_method(events, "progress", "(JJ)V", &[JValue::Long(optional_size(Some(received))?), JValue::Long(optional_size(total)?)])
        }
        TransferEvent::VideoCommitted => env.call_method(events, "videoCommitted", "()V", &[]),
    };
    result.map(|_| ()).map_err(|_| io::Error::other("Android transfer callback failed"))
}

type PipelineRegistry = HashMap<(PathBuf, bool), Arc<Pipeline>>;
static PIPELINES: LazyLock<Mutex<PipelineRegistry>> =
    LazyLock::new(|| Mutex::new(HashMap::new()));
static LIMITS: Mutex<Limits> = Mutex::new(Limits { video: 2, mux: 3 });

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_nuvio_app_features_downloads_AndroidRustTransfer_setLimitsNative(
    _: JNIEnv<'_>,
    _: JObject<'_>,
    video: jint,
    mux: jint,
) {
    let limits = Limits { video: video.max(1) as usize, mux: mux.max(1) as usize };
    if let Ok(mut current) = LIMITS.lock() {
        *current = limits;
    }
    if let Ok(pipelines) = PIPELINES.lock() {
        for pipeline in pipelines.values() {
            pipeline.set_limits(limits);
        }
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_nuvio_app_features_downloads_AndroidRustTransfer_pipelineNative(
    mut env: JNIEnv<'_>,
    _: JObject<'_>,
    id: jlong,
    directory: JString<'_>,
    shared: jni::sys::jboolean,
    legacy_directory: JString<'_>,
    library_directory: JString<'_>,
    plan: JString<'_>,
    events: JObject<'_>,
) -> jstring {
    let result = catch_unwind(AssertUnwindSafe(|| {
        let cancel = operation(id).ok_or(PipelineError::Cancelled)?;
        let root = PathBuf::from(read_string(&mut env, &directory)?);
        let legacy = PathBuf::from(read_string(&mut env, &legacy_directory)?);
        let library_dir = PathBuf::from(read_string(&mut env, &library_directory)?);
        #[derive(serde::Deserialize)]
        struct StagePlan {
            #[serde(flatten)]
            input: crate::pipeline::Input,
            #[serde(default, rename = "prepareOnly")]
            prepare_only: bool,
            #[serde(default, rename = "allowMissingSubtitles")]
            allow_missing_subtitles: bool,
        }
        let StagePlan { input, prepare_only, allow_missing_subtitles } = serde_json::from_str(&read_string(&mut env, &plan)?)
            .map_err(|_| PipelineError::InvalidPlan)?;
        let ffmpeg = Ffmpeg::new(library_dir.join("libcn_ffmpeg.so"), library_dir.join("libcn_ffprobe.so"));
        let pipeline = pipeline(root, shared != 0, legacy)?;
        let runtime = tokio::runtime::Builder::new_current_thread().enable_all().build()?;
        // Both callbacks run on the attached JNI thread. A pending Java
        // exception is propagated unchanged when the native method returns.
        let env = std::cell::RefCell::new(&mut env);
        runtime.block_on(pipeline.run_stage(
            input, &ffmpeg, &cancel, crate::pipeline::StageOptions { prepare_only, allow_missing_subtitles },
            |event| report(&mut env.borrow_mut(), &events, event),
            || {
                env.borrow_mut().call_method(&events, "muxStarted", "()V", &[])
                    .map(|_| ())
                    .map_err(|_| io::Error::other("Android mux callback failed"))
            },
        ))
    }));
    let reply = match result {
        Ok(Ok(Some(output))) => serde_json::json!({ "code": 0, "output": output }),
        Ok(Ok(None)) => serde_json::json!({ "code": 1 }),
        Ok(Err(error)) => {
            let code = match &error {
                PipelineError::Transfer(TransferError::Http(status)) => i32::from(status.as_u16()),
                PipelineError::SubtitleSource(_) | PipelineError::InvalidSubtitle => -17,
                PipelineError::EstablishedVideoHttp(_) | PipelineError::Transfer(TransferError::ResumeUnconfirmed) => -18,
                PipelineError::Transfer(TransferError::NonVideoResponse) => -19,
                PipelineError::Cancelled
                    | PipelineError::Transfer(TransferError::Cancelled)
                    | PipelineError::Mux(crate::mux::MuxError::Cancelled) => -2,
                PipelineError::InvalidPlan => -4,
                PipelineError::Mux(crate::mux::MuxError::InvalidVideo) => -16,
                PipelineError::Mux(crate::mux::MuxError::VerificationFailed) => -10,
                PipelineError::Mux(_) => -5,
                PipelineError::Transfer(TransferError::InvalidRange | TransferError::Incomplete) => -6,
                PipelineError::Transfer(TransferError::Network(_)) => -7,
                PipelineError::Storage(_) | PipelineError::Transfer(TransferError::Io(_))
                    | PipelineError::Publish(crate::publish::PublishError::Io(_)) => -8,
                PipelineError::Transfer(TransferError::Redirect) => -9,
                PipelineError::State | PipelineError::Journal(_)
                    | PipelineError::Publish(crate::publish::PublishError::Journal(_)) => -11,
                PipelineError::Publish(crate::publish::PublishError::Conflict) => -12,
                PipelineError::Publish(crate::publish::PublishError::InvalidProof) => -13,
                PipelineError::Transfer(TransferError::InvalidUrl) => -14,
                PipelineError::Busy => -15,
            };
            serde_json::json!({ "code": code, "recoverable": error.recoverable() })
        }
        Err(_) => serde_json::json!({ "code": -1 }),
    };
    if env.exception_check().unwrap_or(true) {
        return std::ptr::null_mut();
    }
    env.new_string(reply.to_string()).map(JString::into_raw).unwrap_or(std::ptr::null_mut())
}

fn operation(id: jlong) -> Option<CancellationToken> {
    OPERATIONS.lock().ok().and_then(|operations| operations.active.get(&id).cloned())
}

fn pipeline(path: PathBuf, shared: bool, legacy: PathBuf) -> Result<Arc<Pipeline>, PipelineError> {
    let mut pipelines = PIPELINES.lock().map_err(|_| PipelineError::State)?;
    let key = (path, shared);
    if let Some(pipeline) = pipelines.get(&key) {
        return Ok(Arc::clone(pipeline));
    }
    let pipeline = Arc::new(if shared { Pipeline::open_shared(key.0.clone(), legacy)? } else { Pipeline::open(key.0.clone())? });
    pipeline.set_limits(*LIMITS.lock().map_err(|_| PipelineError::State)?);
    pipelines.insert(key, Arc::clone(&pipeline));
    Ok(pipeline)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_nuvio_app_features_downloads_AndroidRustTransfer_discardPipelineNative(
    mut env: JNIEnv<'_>,
    _: JObject<'_>,
    directory: JString<'_>,
    shared: jni::sys::jboolean,
    legacy_directory: JString<'_>,
    identity: JString<'_>,
    remove_unpublished_output: jni::sys::jboolean,
) -> jint {
    match catch_unwind(AssertUnwindSafe(|| -> Result<(), PipelineError> {
        let root = PathBuf::from(read_string(&mut env, &directory)?);
        let legacy = PathBuf::from(read_string(&mut env, &legacy_directory)?);
        let key = serde_json::from_str(&read_string(&mut env, &identity)?)
            .map_err(|_| PipelineError::InvalidPlan)?;
        let pipeline = pipeline(root, shared != 0, legacy)?;
        if remove_unpublished_output != 0 {
            pipeline.discard_with_unpublished_output(&key)
        } else {
            pipeline.discard(&key)
        }
    })) {
        Ok(Ok(())) => 0,
        _ => -1,
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_nuvio_app_features_downloads_AndroidRustTransfer_decodeCpNative(
    env: JNIEnv<'_>,
    _: JObject<'_>,
    archive: JByteArray<'_>,
) -> jstring {
    let Ok(length) = env.get_array_length(&archive) else { return std::ptr::null_mut() };
    if !(44..=64 * 1024 * 1024 + 44).contains(&length) {
        return std::ptr::null_mut();
    }
    let Some(reply) = env.convert_byte_array(archive).ok()
        .and_then(|bytes| crate::cp::LegacyLibrary::decode(&bytes).ok())
        .and_then(|data| serde_json::to_string(&data).ok())
    else {
        return std::ptr::null_mut();
    };
    env.new_string(reply).map(JString::into_raw).unwrap_or(std::ptr::null_mut())
}
