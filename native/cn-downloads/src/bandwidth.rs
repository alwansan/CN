use std::sync::{LazyLock, Mutex};
use std::time::{Duration, Instant};
use tokio::sync::Notify;
use tokio_util::sync::CancellationToken;

const MIB: f64 = 1024.0 * 1024.0;
const SAMPLE: Duration = Duration::from_millis(700);
const INTERACTIVE: Duration = Duration::from_secs(4);
const PROBE_INTERVAL: Duration = Duration::from_secs(18);
const DEFAULT_DOWNLOAD_SHARE: u8 = 85;

struct State {
    automatic: bool,
    manual_video: u64,
    download_share: u8,
    full_download_speed: bool,
    active_metadata: usize,
    foreground_until: Instant,
    sample_start: Instant,
    sample_bytes: u64,
    sample_limited: bool,
    measured_video: f64,
    priority_started: Instant,
    priority_bytes: u64,
    priority_rate: f64,
    last_sample: Instant,
    next_probe: Instant,
    probe_until: Instant,
    competing: bool,
    next_write: Instant,
    metadata_parallel: usize,
    retry_after: Instant,
}

impl State {
    fn new(now: Instant) -> Self {
        Self {
            automatic: true,
            manual_video: 0,
            download_share: DEFAULT_DOWNLOAD_SHARE,
            full_download_speed: false,
            active_metadata: 0,
            foreground_until: now,
            sample_start: now,
            sample_bytes: 0,
            sample_limited: false,
            measured_video: 0.0,
            priority_started: now,
            priority_bytes: 0,
            priority_rate: 0.0,
            last_sample: now,
            next_probe: now,
            probe_until: now,
            competing: false,
            next_write: now,
            metadata_parallel: 16,
            retry_after: now,
        }
    }

    fn video_rate(&self, now: Instant) -> f64 {
        if !self.automatic {
            return self.manual_video as f64;
        }
        let interactive = self.foreground_until > now;
        let competing = interactive || self.active_metadata != 0;
        let observed = self.observed_priority(now);
        if !competing && (self.download_share == 100 || self.measured_video == 0.0) {
            return 0.0;
        }
        if !interactive && self.probe_until > now {
            return 0.0;
        }
        let share = f64::from(self.download_share) / 100.0;
        let estimate = if self.measured_video > 0.0
            && now.duration_since(self.last_sample) < Duration::from_secs(90)
        {
            self.measured_video
        } else {
            1.25 * MIB
        };
        // Priority traffic can itself demonstrate more capacity than a previous idle sample.
        let estimate = estimate.max(observed);
        let reserve = if competing { (estimate * 0.15).max(observed * 1.10) } else { 0.0 };
        let target = estimate * share;
        target.min((estimate - reserve).max((estimate * 0.12).max(24.0 * 1024.0)))
    }

    fn video_budget(&self, now: Instant) -> Option<f64> {
        if self.full_download_speed {
            Some(0.0) // Bypass the pacer and the foreground reserve.
        } else if self.video_paused() {
            None
        } else {
            Some(self.video_rate(now))
        }
    }

    fn video_paused(&self) -> bool {
        self.automatic && self.download_share == 0 && !self.full_download_speed
    }

    fn observed_priority(&self, now: Instant) -> f64 {
        if (self.foreground_until > now || self.active_metadata > 0)
            && now.duration_since(self.priority_started) < INTERACTIVE
        {
            self.priority_rate
        } else {
            0.0
        }
    }

    fn update_probe(&mut self, now: Instant) {
        let interactive = self.foreground_until > now;
        let competing = interactive || self.active_metadata > 0;
        if self.competing && !competing {
            self.next_probe = now;
        }
        self.competing = competing;
        if self.automatic && !self.full_download_speed && self.download_share > 0
            && !interactive && now >= self.next_probe {
            self.next_probe = now + PROBE_INTERVAL;
            self.probe_until = now + SAMPLE;
            self.sample_start = now;
            self.sample_bytes = 0;
            self.sample_limited = false;
        }
    }

    fn observe_priority(&mut self, now: Instant, bytes: u64) {
        let elapsed = now.duration_since(self.priority_started);
        self.priority_bytes = self.priority_bytes.saturating_add(bytes);
        if elapsed >= SAMPLE {
            let measured = self.priority_bytes as f64 / elapsed.as_secs_f64();
            self.priority_rate = if elapsed >= INTERACTIVE {
                measured
            } else {
                self.priority_rate * 0.4 + measured * 0.6
            };
            self.priority_started = now;
            self.priority_bytes = 0;
        }
    }

    fn observe_video(&mut self, now: Instant, rate: f64, bytes: usize) {
        let elapsed = now.duration_since(self.sample_start);
        if elapsed >= SAMPLE {
            if elapsed < Duration::from_secs(5) && self.sample_bytes > 0 && self.automatic {
                let delivered_video = self.sample_bytes as f64 / elapsed.as_secs_f64();
                let priority = self.observed_priority(now);
                let measured = delivered_video + priority;
                // A capped sample cannot prove that the connection got faster. It can show a drop.
                if !self.sample_limited
                    || measured > self.measured_video
                    || (rate > 0.0 && delivered_video < rate * 0.65)
                {
                    self.measured_video = if self.measured_video == 0.0 {
                        measured
                    } else {
                        self.measured_video * 0.35 + measured * 0.65
                    };
                    self.last_sample = now;
                }
            }
            self.sample_start = now;
            self.sample_bytes = 0;
            self.sample_limited = false;
        }
        self.sample_bytes = self.sample_bytes.saturating_add(bytes as u64);
        self.sample_limited |= rate > 0.0;
    }
}

static STATE: LazyLock<Mutex<State>> = LazyLock::new(|| Mutex::new(State::new(Instant::now())));
static POLICY_CHANGED: Notify = Notify::const_new();

pub fn set_network_policy(automatic: bool, manual_video: u64, download_share: u8, full_download_speed: bool) {
    let mut state = STATE.lock().unwrap_or_else(|error| error.into_inner());
    let remeasure = state.video_paused() || state.full_download_speed || !state.automatic;
    state.automatic = automatic;
    state.manual_video = manual_video;
    state.download_share = download_share.min(100);
    state.full_download_speed = full_download_speed;
    state.next_write = Instant::now();
    if remeasure {
        state.next_probe = state.next_write;
    }
    drop(state);
    POLICY_CHANGED.notify_waiters();
}

pub(crate) async fn wait_for_video_policy(cancel: &CancellationToken) -> bool {
    loop {
        let changed = POLICY_CHANGED.notified();
        tokio::pin!(changed);
        changed.as_mut().enable();
        let allowed = !STATE.lock().unwrap_or_else(|error| error.into_inner()).video_paused();
        if allowed {
            return !cancel.is_cancelled();
        }
        tokio::select! {
            _ = cancel.cancelled() => return false,
            _ = changed => {}
        }
    }
}

pub fn foreground_activity(bytes: u64) {
    let now = Instant::now();
    let mut state = STATE.lock().unwrap_or_else(|error| error.into_inner());
    state.foreground_until = now + INTERACTIVE;
    state.observe_priority(now, bytes);
}

pub(crate) fn observe_metadata(bytes: usize) {
    STATE
        .lock()
        .unwrap_or_else(|error| error.into_inner())
        .observe_priority(Instant::now(), bytes as u64);
}

pub(crate) struct MetadataActivity;

impl MetadataActivity {
    pub(crate) fn begin() -> Self {
        STATE
            .lock()
            .unwrap_or_else(|error| error.into_inner())
            .active_metadata += 1;
        Self
    }
}

impl Drop for MetadataActivity {
    fn drop(&mut self) {
        let now = Instant::now();
        let mut state = STATE.lock().unwrap_or_else(|error| error.into_inner());
        state.active_metadata -= 1;
        if state.active_metadata == 0 && state.foreground_until <= now {
            state.next_write = now;
        }
    }
}

pub(crate) fn metadata_parallel(requested: usize) -> usize {
    let state = STATE.lock().unwrap_or_else(|error| error.into_inner());
    let limit = requested.clamp(1, 100);
    if state.retry_after > Instant::now() {
        return limit.min(4);
    }
    if !state.automatic || state.full_download_speed {
        return limit;
    }
    let parallel = limit.min(state.metadata_parallel);
    if state.foreground_until > Instant::now() {
        parallel.min(12)
    } else {
        parallel
    }
}

pub(crate) fn report_metadata(
    attempted: usize,
    failed: usize,
    elapsed: Duration,
    retry: Option<Duration>,
) {
    if attempted == 0 {
        return;
    }
    let mut state = STATE.lock().unwrap_or_else(|error| error.into_inner());
    if let Some(retry) = retry {
        state.retry_after = state.retry_after.max(Instant::now() + retry);
    }
    state.metadata_parallel = if retry.is_some()
        || failed.saturating_mul(5) > attempted
        || elapsed > Duration::from_secs(4)
    {
        (state.metadata_parallel / 2).max(4)
    } else if failed == 0 && attempted >= 12 {
        (state.metadata_parallel * 2).min(100)
    } else {
        state.metadata_parallel
    };
}

pub(crate) fn metadata_retry_delay() -> Duration {
    STATE
        .lock()
        .unwrap_or_else(|error| error.into_inner())
        .retry_after
        .saturating_duration_since(Instant::now())
}

pub(crate) async fn pace_video(bytes: usize, cancel: &CancellationToken) -> bool {
    let mut remaining = bytes;
    while remaining > 0 {
        if !wait_for_video_policy(cancel).await {
            return false;
        }
        let (wait, rate, amount) = {
            let now = Instant::now();
            let mut state = STATE.lock().unwrap_or_else(|error| error.into_inner());
            state.update_probe(now);
            let Some(rate) = state.video_budget(now) else { continue };
            if rate == 0.0 {
                state.observe_video(now, rate, remaining);
                state.next_write = now;
                return !cancel.is_cancelled();
            }
            // Re-evaluate priority promptly even when this connection is slow.
            let amount = remaining.min((rate * 0.2).clamp(1.0, 32_768.0) as usize);
            let start = state.next_write.max(now);
            state.next_write = start + Duration::from_secs_f64(amount as f64 / rate);
            (start.saturating_duration_since(now), rate, amount)
        };
        tokio::select! {
            _ = cancel.cancelled() => return false,
            _ = tokio::time::sleep(wait) => {}
        }
        if !wait_for_video_policy(cancel).await {
            return false;
        }
        STATE
            .lock()
            .unwrap_or_else(|error| error.into_inner())
            .observe_video(Instant::now(), rate, amount);
        remaining -= amount;
    }
    !cancel.is_cancelled()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn automatic_uses_the_configured_aggregate_share_and_reserves_active_traffic() {
        let now = Instant::now();
        let mut state = State::new(now);
        state.measured_video = 10.0 * MIB;
        assert_eq!(state.video_rate(now), 8.5 * MIB);
        state.active_metadata = 1;
        assert_eq!(state.video_rate(now), 8.5 * MIB);
        state.foreground_until = now + INTERACTIVE;
        assert_eq!(state.video_rate(now), 8.5 * MIB);
        state.priority_rate = 5.0 * MIB;
        assert!((state.video_rate(now) - 4.5 * MIB).abs() < 1.0);
        state.priority_rate = 12.0 * MIB;
        assert!(state.video_rate(now) > MIB);
        state.active_metadata = 0;
        assert_eq!(state.video_rate(now + INTERACTIVE), 8.5 * MIB);
        state.download_share = 25;
        assert_eq!(state.video_rate(now + INTERACTIVE), 2.5 * MIB);
        state.download_share = 100;
        assert_eq!(state.video_rate(now + INTERACTIVE), 0.0);
        state.automatic = false;
        state.manual_video = 2 * 1024 * 1024;
        assert_eq!(state.video_rate(now), 2.0 * MIB);
    }

    #[test]
    fn finishing_foreground_work_remeasures_the_combined_video_rate_immediately() {
        let now = Instant::now();
        let mut state = State::new(now);
        state.measured_video = 2.0 * MIB;
        state.foreground_until = now + INTERACTIVE;
        state.next_probe = now + PROBE_INTERVAL;
        state.update_probe(now);
        let idle = now + INTERACTIVE;
        state.update_probe(idle);
        assert_eq!(state.video_rate(idle), 0.0);
        state.observe_video(idle, 0.0, 3 * 1024 * 1024);
        state.observe_video(idle, 0.0, 2 * 1024 * 1024);
        let next = idle + Duration::from_secs(1);
        state.observe_video(next, 0.0, 0);
        assert!((state.video_rate(next) - 3.3575 * MIB).abs() < 1.0);
    }

    #[test]
    fn zero_pauses_video_and_full_speed_bypasses_every_download_limit() {
        let now = Instant::now();
        let mut state = State::new(now);
        state.download_share = 0;
        assert_eq!(state.video_budget(now), None);
        state.foreground_until = now + INTERACTIVE;
        state.priority_rate = 10.0 * MIB;
        state.full_download_speed = true;
        assert_eq!(state.video_budget(now), Some(0.0));
        state.automatic = false;
        state.manual_video = 1_000;
        assert_eq!(state.video_budget(now), Some(0.0));
        state.full_download_speed = false;
        assert_eq!(state.video_budget(now), Some(1_000.0));
    }
}
