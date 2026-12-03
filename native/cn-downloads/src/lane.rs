use std::collections::VecDeque;
use std::sync::{Arc, Mutex};
use tokio::sync::Notify;
use tokio_util::sync::CancellationToken;

/// One FIFO lane. Reducing capacity does not interrupt admitted work.
pub struct Lane {
    state: Mutex<State>,
    changed: Notify,
}

struct State {
    limit: usize,
    running: usize,
    sequence: u64,
    pending: VecDeque<u64>,
}

#[must_use]
pub struct Permit<'a>(&'a Lane);

struct Ticket<'a> {
    lane: &'a Lane,
    id: Option<u64>,
}

impl Lane {
    pub fn new(limit: usize) -> Arc<Self> {
        Arc::new(Self {
            state: Mutex::new(State { limit, running: 0, sequence: 0, pending: VecDeque::new() }),
            changed: Notify::new(),
        })
    }

    pub fn set_limit(&self, limit: usize) {
        self.state.lock().expect("lane poisoned").limit = limit;
        self.changed.notify_waiters();
    }

    pub async fn acquire(&self, cancel: &CancellationToken) -> Option<Permit<'_>> {
        if cancel.is_cancelled() {
            return None;
        }
        let id = {
            let mut state = self.state.lock().expect("lane poisoned");
            state.sequence = state.sequence.checked_add(1)?;
            let id = state.sequence;
            state.pending.push_back(id);
            id
        };
        let mut ticket = Ticket { lane: self, id: Some(id) };
        loop {
            let changed = self.changed.notified();
            tokio::pin!(changed);
            changed.as_mut().enable();
            if cancel.is_cancelled() {
                return None;
            }
            {
                let mut state = self.state.lock().expect("lane poisoned");
                if state.running < state.limit && state.pending.front() == Some(&id) {
                    state.pending.pop_front();
                    state.running += 1;
                    ticket.id = None;
                    self.changed.notify_waiters();
                    return Some(Permit(self));
                }
            }
            tokio::select! {
                biased;
                _ = cancel.cancelled() => return None,
                _ = changed => {}
            }
        }
    }
}

impl Drop for Permit<'_> {
    fn drop(&mut self) {
        self.0.state.lock().expect("lane poisoned").running -= 1;
        self.0.changed.notify_waiters();
    }
}

impl Drop for Ticket<'_> {
    fn drop(&mut self) {
        if let Some(id) = self.id {
            self.lane.state.lock().expect("lane poisoned").pending.retain(|pending| *pending != id);
            self.lane.changed.notify_waiters();
        }
    }
}

#[cfg(test)]
mod tests {
    use super::Lane;
    use std::future;
    use std::task::Poll;
    use tokio_util::sync::CancellationToken;

    #[tokio::test]
    async fn limit_changes_preserve_active_work_and_fifo() {
        let lane = Lane::new(2);
        let token = CancellationToken::new();
        let first = lane.acquire(&token).await.unwrap();
        let second = lane.acquire(&token).await.unwrap();
        let mut waiting = std::pin::pin!(lane.acquire(&token));
        let mut later = std::pin::pin!(lane.acquire(&token));
        assert!(future::poll_fn(|cx| Poll::Ready(waiting.as_mut().poll(cx).is_pending())).await);
        assert!(future::poll_fn(|cx| Poll::Ready(later.as_mut().poll(cx).is_pending())).await);

        lane.set_limit(1);
        drop(first);
        assert!(future::poll_fn(|cx| Poll::Ready(waiting.as_mut().poll(cx).is_pending())).await);
        drop(second);
        assert!(future::poll_fn(|cx| Poll::Ready(later.as_mut().poll(cx).is_pending())).await);
        let third = waiting.await.unwrap();
        drop(third);
        assert!(later.await.is_some());
    }

    #[tokio::test]
    async fn cancelled_waiter_does_not_block_its_successor() {
        let lane = Lane::new(0);
        let cancelled = CancellationToken::new();
        let active = CancellationToken::new();
        let mut first = std::pin::pin!(lane.acquire(&cancelled));
        let mut next = std::pin::pin!(lane.acquire(&active));
        assert!(future::poll_fn(|cx| Poll::Ready(first.as_mut().poll(cx).is_pending())).await);
        assert!(future::poll_fn(|cx| Poll::Ready(next.as_mut().poll(cx).is_pending())).await);
        cancelled.cancel();
        assert!(first.await.is_none());
        lane.set_limit(1);
        assert!(next.await.is_some());
    }
}
