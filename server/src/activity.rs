//! Общие события передач и доступ к учётным данным для фонового импорта (порт `activity.py`, MIT).

use std::sync::{
    atomic::{AtomicI64, Ordering},
    Arc,
};

use tokio::sync::Notify;

use crate::{db::Db, nd::Credentials};

pub struct Activity {
    db: Db,
    version: AtomicI64,
    changed: Notify,
}

impl Activity {
    pub fn new(db: Db) -> Arc<Self> {
        Arc::new(Activity { db, version: AtomicI64::new(0), changed: Notify::new() })
    }

    pub fn touch(&self) {
        self.version.fetch_add(1, Ordering::SeqCst);
        self.changed.notify_waiters();
    }

    /// Долгий запрос: ответ приходит при изменении версии или по тайм-ауту.
    pub async fn wait(&self, version: i64, timeout_secs: f64) -> i64 {
        loop {
            let current = self.version.load(Ordering::SeqCst);
            if current != version {
                return current;
            }
            let notified = self.changed.notified();
            tokio::pin!(notified);
            if notified.as_mut().enable() {
                continue; // событие уже случилось между проверками
            }
            match tokio::time::timeout(std::time::Duration::from_secs_f64(timeout_secs.max(0.0)), notified).await {
                Ok(()) => continue,
                Err(_) => return self.version.load(Ordering::SeqCst),
            }
        }
    }

    /// Последняя сессия пользователя с сохранённым входом в Navidrome — для фоновых задач.
    pub async fn creds(&self, username: &str) -> Option<Credentials> {
        let db = self.db.clone();
        let name_for_query = username.to_owned();
        db.call(move |c| {
            Ok(c.query_row(
                "SELECT nd_salt, nd_token FROM sessions WHERE username=?1 AND nd_token<>'' \
                 ORDER BY created_at DESC LIMIT 1",
                [&name_for_query],
                |r| Ok((r.get::<_, String>(0)?, r.get::<_, String>(1)?)),
            )
            .ok())
        })
        .await
        .ok()
        .flatten()
        .map(|(salt, token)| Credentials { username: username.to_owned(), salt, token })
    }
}
