use crate::transfer::{TransferError, TransferEvent, TransferRequest, Transport, Validator};
use jni::JNIEnv;
use jni::objects::{JObject, JString, JValue};
use jni::sys::{jint, jlong};
use reqwest::Url;
use reqwest::header::{HeaderMap, HeaderName, HeaderValue};
use std::collections::{BTreeMap, HashMap};
use std::io;
use std::panic::{AssertUnwindSafe, catch_unwind};
use std::path::Path;
use std::sync::atomic::{AtomicI64, Ordering};
use std::sync::{LazyLock, Mutex};
use tokio_util::sync::CancellationToken;

static OPERATIONS: LazyLock<Mutex<HashMap<jlong, CancellationToken>>> =
    LazyLock::new(|| Mutex::new(HashMap::new()));
static NEXT_ID: AtomicI64 = AtomicI64::new(1);

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_nuvio_app_features_downloads_AndroidRustTransfer_createNative(
    _: JNIEnv<'_>,
    _: JObject<'_>,
) -> jlong {
    let Ok(id) = NEXT_ID.fetch_update(Ordering::Relaxed, Ordering::Relaxed, |id| id.checked_add(1)) else {
        return 0;
    };
    let Ok(mut operations) = OPERATIONS.lock() else { return 0 };
    operations.insert(id, CancellationToken::new());
    id
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_nuvio_app_features_downloads_AndroidRustTransfer_cancelNative(
    _: JNIEnv<'_>,
    _: JObject<'_>,
    id: jlong,
) {
    if let Ok(operations) = OPERATIONS.lock()
        && let Some(operation) = operations.get(&id)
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
        operations.remove(&id);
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
        let cancel = OPERATIONS
            .lock()
            .ok()
            .and_then(|operations| operations.get(&id).cloned())
            .ok_or(TransferError::Cancelled)?;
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
    };
    result.map(|_| ()).map_err(|_| io::Error::other("Android transfer callback failed"))
}
