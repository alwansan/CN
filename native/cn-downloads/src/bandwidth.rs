use std::sync::{LazyLock, Mutex};
use std::time::{Duration, Instant};
use tokio_util::sync::CancellationToken;

const MIB: f64 = 1024.0 * 1024.0;
const SAMPLE: Duration = Duration::from_millis(700);
const INTERACTIVE: Duration = Duration::from_secs(4);
const PROBE_INTERVAL: Duration = Duration::from_secs(18);
const FOREGROUND_PROBE_INTERVAL: Duration = Duration::from_secs(6);

struct State {
    automatic: bool,
    manual_video: u64,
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
    next_write: Instant,
    metadata_parallel: usize,
    retry_after: Instant,
}

impl State {
    fn new(now: Instant) -> Self {
        Self {
            automatic: true,
            manual_video: 0,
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
            next_probe: now + PROBE_INTERVAL,
            probe_until: now,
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
        if !interactive && self.active_metadata == 0 {
            return 0.0;
        }
        if !interactive && self.probe_until > now {
            return 0.0;
        }
        let share = if interactive { 0.62 } else { 0.80 };
        let estimate = if self.measured_video > 0.0
            && now.duration_since(self.last_sample) < Duration::from_secs(90)
        {
            self.measured_video
        } else {
            1.25 * MIB
        };
        let observed = if now.duration_since(self.priority_started) < INTERACTIVE {
            self.priority_rate
        } else {
            0.0
        };
        // Priority traffic can itself demonstrate more capacity than a previous idle sample.
        let estimate = estimate.max(observed);
        let reserve = (estimate * (1.0 - share)).max(observed * 1.10);
        let video = (estimate - reserve).max(estimate * 0.16).max(24.0 * 1024.0);
        if interactive && self.probe_until > now {
            (video + estimate * 0.16).min(estimate * share).max(video)
        } else {
            video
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
                let priority = if now.duration_since(self.priority_started) < SAMPLE * 2 {
                    self.priority_rate
                } else {
                    0.0
                };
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

pub fn set_network_policy(automatic: bool, manual_video: u64) {
    let mut state = STATE.lock().unwrap_or_else(|error| error.into_inner());
    state.automatic = automatic;
    state.manual_video = manual_video;
    state.next_write = Instant::now();
}

pub fn foreground_activity(bytes: u64) {
    let now = Instant::now();
    let mut state = STATE.lock().unwrap_or_else(|error| error.into_inner());
    if state.foreground_until <= now {
        state.next_probe = state.next_probe.min(now + FOREGROUND_PROBE_INTERVAL);
    }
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
    if !state.automatic {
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
        let (wait, rate, amount) = {
            let now = Instant::now();
            let mut state = STATE.lock().unwrap_or_else(|error| error.into_inner());
            let foreground = now < state.foreground_until;
            if state.automatic
                && (state.active_metadata > 0 || foreground)
                && now >= state.next_probe
            {
                state.next_probe = now
                    + if foreground {
                        FOREGROUND_PROBE_INTERVAL
                    } else {
                        PROBE_INTERVAL
                    };
                state.probe_until = now + if foreground { SAMPLE } else { SAMPLE * 2 };
                if !foreground {
                    state.sample_start = now;
                    state.sample_bytes = 0;
                    state.sample_limited = false;
                }
            }
            let rate = state.video_rate(now);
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
    fn automatic_releases_the_entire_rate_when_priority_work_finishes() {
        let now = Instant::now();
        let mut state = State::new(now);
        state.measured_video = 10.0 * MIB;
        assert_eq!(state.video_rate(now), 0.0);
        state.active_metadata = 1;
        assert!((state.video_rate(now) - 8.0 * MIB).abs() < 1.0);
        state.foreground_until = now + INTERACTIVE;
        assert!((state.video_rate(now) - 6.2 * MIB).abs() < 1.0);
        state.priority_rate = 5.0 * MIB;
        assert!((state.video_rate(now) - 4.5 * MIB).abs() < 1.0);
        state.priority_rate = 12.0 * MIB;
        assert!(state.video_rate(now) > 1.5 * MIB);
        state.active_metadata = 0;
        assert_eq!(state.video_rate(now + INTERACTIVE), 0.0);
        state.automatic = false;
        state.manual_video = 2 * 1024 * 1024;
        assert_eq!(state.video_rate(now), 2.0 * MIB);
    }
}
