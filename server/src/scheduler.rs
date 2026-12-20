//! Дела по расписанию (порт `scheduler.py`, MIT): спит до ближайшего срока,
//! в промежутке ничего не опрашивает. Опрос подписок — каждую пятницу в 4:00,
//! очистка — не реже раза в сутки.

use chrono::{DateTime, Datelike, NaiveTime, TimeZone as _};
use rusqlite::OptionalExtension as _;

use crate::{state::AppState, uploads};

const POLL_WEEKDAY: i64 = 4; // пятница, понедельник — 0
const POLL_HOUR: u32 = 4;

fn now_in(tz: chrono_tz::Tz) -> DateTime<chrono_tz::Tz> {
    // chrono собран без clock: текущий момент — из системного времени, которую уже использует сервер
    DateTime::from_timestamp(crate::util::now_secs(), 0)
        .unwrap_or_default()
        .with_timezone(&tz)
}

/// Последняя пятница, 4:00, которая уже наступила.
fn last_poll_time(now: DateTime<chrono_tz::Tz>) -> DateTime<chrono_tz::Tz> {
    let weekday = now.weekday().num_days_from_monday() as i64;
    let days_back = (weekday - POLL_WEEKDAY).rem_euclid(7);
    let friday = now.date_naive() - chrono::Duration::days(days_back);
    let naive = friday.and_time(NaiveTime::from_hms_opt(POLL_HOUR, 0, 0).unwrap());
    let candidate = now.timezone().from_local_datetime(&naive).earliest().unwrap_or(now);
    if candidate > now {
        candidate - chrono::Duration::days(7)
    } else {
        candidate
    }
}

async fn last_poll(state: &AppState) -> i64 {
    let db = state.db.clone();
    db.call(|c| {
        Ok(c.query_row(
            "SELECT value FROM user_settings WHERE username='' AND key='subs_last_poll'",
            [],
            |r| r.get::<_, String>(0),
        )
        .optional()?
        .and_then(|s| s.parse::<i64>().ok())
        .unwrap_or(0))
    })
    .await
    .unwrap_or(0)
}

async fn set_last_poll(state: &AppState, ms: i64) {
    let db = state.db.clone();
    let _ = db
        .call(move |c| {
            c.execute(
                "INSERT INTO user_settings(username, key, value, updated_at) VALUES ('', 'subs_last_poll', ?1, ?2) \
                 ON CONFLICT(username, key) DO UPDATE SET value=excluded.value, updated_at=excluded.updated_at",
                rusqlite::params![ms.to_string(), ms],
            )?;
            Ok(())
        })
        .await;
}

async fn tick(state: &AppState) {
    let _ = uploads::purge_abandoned(state).await;
    let (db, trash_root) = (state.db.clone(), state.cfg.trash_dir.clone());
    let now_ms = crate::util::now_secs() * 1000;
    let _ = tokio::task::spawn_blocking(move || crate::trash::purge_expired_blocking(&db, &trash_root, now_ms)).await;

    let tz: chrono_tz::Tz = match state.cfg.timezone.parse() {
        Ok(tz) => tz,
        Err(_) => return,
    };
    let now = now_in(tz);
    let due = last_poll_time(now);
    // служба могла быть выключена в момент срока: опрос нагоняется при запуске
    if last_poll(state).await < due.timestamp_millis() {
        set_last_poll(state, now.timestamp_millis()).await;
        if state.downloads.is_some() {
            if let Err(e) = crate::downloads::poll(state, None, None).await {
                tracing::warn!("опрос подписок: {e}");
            }
        }
    }
}

pub async fn run(state: AppState) {
    loop {
        tick(&state).await;
        let tz: chrono_tz::Tz = match state.cfg.timezone.parse() {
            Ok(tz) => tz,
            Err(_) => {
                tokio::time::sleep(std::time::Duration::from_secs(86400)).await;
                continue;
            }
        };
        let now = now_in(tz);
        let next_poll = last_poll_time(now) + chrono::Duration::days(7);
        let wait = (next_poll - now).num_seconds().min(86400).max(1);
        tokio::time::sleep(std::time::Duration::from_secs(wait as u64)).await;
    }
}
