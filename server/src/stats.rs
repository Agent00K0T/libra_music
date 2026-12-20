//! Правила статистики перенесены из `libra_core/stats.py` проекта Libra Music (MIT).
use chrono::{Datelike, Duration, NaiveDate, Offset, TimeZone, Timelike};
use chrono_tz::Tz;
use indexmap::IndexMap;
use serde_json::{json, Value};
use std::collections::{BTreeMap, BTreeSet, HashMap, HashSet};

#[derive(Clone, Debug)]
pub struct Listen {
    pub duration_ms: i64,
    pub listened_ms: i64,
    pub started_at: i64,
    pub ended_at: i64,
}

impl Listen {
    pub fn counted(&self) -> bool {
        self.duration_ms > 0 && (self.listened_ms as f64) >= self.duration_ms as f64 * 0.5
    }
}

#[derive(Clone, Debug)]
pub struct Event {
    pub listen: Listen,
    pub track_id: String,
    pub title: String,
    pub album: String,
    pub album_id: String,
    pub album_artist: String,
    pub artists: Vec<String>,
    pub artist_ids: Vec<String>,
}

struct TopItem {
    plays: i64,
    meta: Value,
}

fn add_top(map: &mut IndexMap<String, TopItem>, key: String, meta: Value) {
    map.entry(key)
        .and_modify(|v| v.plays += 1)
        .or_insert(TopItem { plays: 1, meta });
}

fn minutes(ms: i64) -> f64 {
    round_one(ms as f64 / 60000.0)
}
fn round_one(value: f64) -> f64 {
    format!("{value:.1}").parse().expect("конечное число")
}
fn prefix_len(len: usize, limit: i64) -> usize {
    if limit >= 0 {
        len.min(limit as usize)
    } else {
        len.saturating_sub(limit.unsigned_abs() as usize)
    }
}

fn top(
    map: &IndexMap<String, TopItem>,
    time: &HashMap<String, i64>,
    limit: i64,
    by_time: bool,
) -> Vec<Value> {
    let mut items: Vec<_> = map.iter().collect();
    if by_time {
        items.sort_by_key(|(k, _)| std::cmp::Reverse(*time.get(*k).unwrap_or(&0)));
    } else {
        items.sort_by_key(|(_, v)| std::cmp::Reverse(v.plays));
    }
    let n = prefix_len(items.len(), limit);
    items
        .into_iter()
        .take(n)
        .map(|(key, item)| {
            let mut meta = item.meta.clone();
            meta["plays"] = json!(item.plays);
            meta["minutes"] = json!(minutes(*time.get(key).unwrap_or(&0)));
            meta
        })
        .collect()
}

pub fn compute(
    events: &[Event],
    period: &str,
    now_ms: i64,
    tz: Tz,
    gap_min: i64,
    limit: i64,
    unavailable: &HashSet<String>,
) -> Result<Value, &'static str> {
    let bounds = period_bounds(period, now_ms, tz)?;
    let now = tz
        .timestamp_millis_opt(now_ms)
        .single()
        .ok_or("неверная дата")?;
    let mut all: Vec<&Event> = events.iter().collect();
    all.sort_by_key(|e| e.listen.started_at);
    let selected: Vec<&Event> = all
        .iter()
        .copied()
        .filter(|e| bounds.is_none_or(|(start, _)| e.listen.started_at >= start))
        .collect();
    let mut tracks = IndexMap::new();
    let mut albums = IndexMap::new();
    let mut artists = IndexMap::new();
    let mut track_time = HashMap::new();
    let mut album_time = HashMap::new();
    let mut artist_time = HashMap::new();
    let mut listened = 0i64;
    let mut started = 0usize;
    let mut plays = 0usize;
    let mut hours = [0i64; 24];
    let mut heat = [[0i64; 6]; 7];
    let mut daily: BTreeMap<String, i64> = BTreeMap::new();
    let mut session_events = Vec::new();
    let mapper = icu_casemap::CaseMapper::new();
    for event in &selected {
        let e = &event.listen;
        listened += e.listened_ms;
        let local = tz
            .timestamp_millis_opt(e.started_at)
            .single()
            .ok_or("неверная дата события")?;
        hours[local.hour() as usize] += e.listened_ms;
        heat[local.weekday().num_days_from_monday() as usize][(local.hour() / 4) as usize] +=
            e.listened_ms;
        *daily.entry(local.date_naive().to_string()).or_insert(0) += e.listened_ms;
        session_events.push(e.clone());
        if unavailable.contains(&event.track_id) {
            continue;
        }
        started += 1;
        *track_time.entry(event.track_id.clone()).or_insert(0) += e.listened_ms;
        let album_key = if event.album_id.is_empty() {
            &event.album
        } else {
            &event.album_id
        };
        if !album_key.is_empty() {
            *album_time.entry(album_key.clone()).or_insert(0) += e.listened_ms;
        }
        for name in &event.artists {
            *artist_time
                .entry(mapper.fold_string(name).to_string())
                .or_insert(0) += e.listened_ms;
        }
        if !e.counted() {
            continue;
        }
        plays += 1;
        add_top(
            &mut tracks,
            event.track_id.clone(),
            json!({"id":event.track_id,"title":event.title,"artists":event.artists,"album":event.album,"album_id":event.album_id}),
        );
        if !album_key.is_empty() {
            add_top(
                &mut albums,
                album_key.clone(),
                json!({"id":event.album_id,"title":event.album,"artist":event.album_artist}),
            );
        }
        for (i, name) in event.artists.iter().enumerate() {
            add_top(
                &mut artists,
                mapper.fold_string(name).to_string(),
                json!({"id":event.artist_ids.get(i).map(String::as_str).unwrap_or(""),"name":name}),
            );
        }
    }
    let mut days = BTreeSet::new();
    for event in &all {
        if event.listen.counted() && !unavailable.contains(&event.track_id) {
            days.insert(
                tz.timestamp_millis_opt(event.listen.started_at)
                    .single()
                    .ok_or("неверная дата события")?
                    .date_naive(),
            );
        }
    }
    let (current, best) = streak(&days, now.date_naive());
    let sessions = sessions(&session_events, gap_min.saturating_mul(60000));
    let lengths: Vec<i64> = sessions.iter().map(|(start, end, _)| end - start).collect();
    let average = if lengths.is_empty() {
        0.0
    } else {
        round_one(lengths.iter().sum::<i64>() as f64 / lengths.len() as f64 / 60000.0)
    };
    let (previous, change) = if let Some((start, prev)) = bounds {
        let n: i64 = all
            .iter()
            .filter(|e| e.listen.started_at >= prev && e.listen.started_at < start)
            .map(|e| e.listen.listened_ms)
            .sum();
        (
            Some(minutes(n)),
            if n > 0 {
                Some((((listened - n) as f64 / n as f64) * 100.0).round_ties_even() as i64)
            } else {
                None
            },
        )
    } else {
        (None, None)
    };
    let top_artists_time = top(&artists, &artist_time, limit, true);
    Ok(
        json!({"period":period,"from":bounds.map(|x|x.0),"to":now_ms,"minutes":minutes(listened),"plays":plays,"tracks_started":started,
        "unique_tracks":tracks.len(),"unique_artists":artists.len(),"unique_albums":albums.len(),"streak_days":current,"best_streak_days":best,
        "top_artist":top_artists_time.first(),"top_tracks":top(&tracks,&track_time,limit,false),"top_albums":top(&albums,&album_time,limit,false),
        "top_artists":top(&artists,&artist_time,limit,false),"top_artists_by_time":top_artists_time,"by_hour_minutes":hours.map(minutes),
        "by_day_minutes":daily.into_iter().map(|(k,v)|(k,minutes(v))).collect::<BTreeMap<_,_>>(),"previous_minutes":previous,"change_percent":change,
        "heatmap":heat.map(|row|row.map(minutes)),"heatmap_slots":["Ночь","Рассвет","Утро","День","Вечер","Поздно"],
        "sessions":{"count":sessions.len(),"avg_minutes":average,"longest_minutes":minutes(*lengths.iter().max().unwrap_or(&0))}}),
    )
}

/// Границы календарных периодов определяются в часовом поясе сервера.
pub fn period_bounds(
    period: &str,
    now_ms: i64,
    tz: Tz,
) -> Result<Option<(i64, i64)>, &'static str> {
    let now = tz
        .timestamp_millis_opt(now_ms)
        .single()
        .ok_or("неверная дата")?;
    let today = now.date_naive();
    let start = match period {
        "all" => return Ok(None),
        "today" => today,
        "week" => today - Duration::days(today.weekday().num_days_from_monday() as i64),
        "month" => today.with_day(1).ok_or("неверная дата")?,
        _ => return Err("неверный период"),
    };
    let previous = match period {
        "today" => start - Duration::days(1),
        "week" => start - Duration::days(7),
        _ => (start - Duration::days(1))
            .with_day(1)
            .ok_or("неверная дата")?,
    };
    let midnight = |date: NaiveDate| -> Result<i64, &'static str> {
        let value = date.and_hms_opt(0, 0, 0).ok_or("неверная дата")?;
        if let Some(d) = tz.from_local_datetime(&value).earliest() {
            return Ok(d.timestamp_millis());
        }
        // ZoneInfo для пропущенной полуночи использует смещение до перевода часов.
        let earlier = tz
            .from_local_datetime(&(value - Duration::days(1)))
            .earliest()
            .ok_or("несуществующее местное время")?;
        Ok(value.and_utc().timestamp_millis()
            - i64::from(earlier.offset().fix().local_minus_utc()) * 1000)
    };
    Ok(Some((midnight(start)?, midnight(previous)?)))
}

pub fn sessions(events: &[Listen], gap_ms: i64) -> Vec<(i64, i64, i64)> {
    let mut result: Vec<(i64, i64, i64)> = Vec::new();
    for event in events {
        if event.listened_ms <= 0 {
            continue;
        }
        if let Some(last) = result.last_mut() {
            if event.started_at - last.1 <= gap_ms {
                last.1 = last.1.max(event.ended_at);
                last.2 += event.listened_ms;
                continue;
            }
        }
        result.push((event.started_at, event.ended_at, event.listened_ms));
    }
    result
}

pub fn streak(days: &BTreeSet<NaiveDate>, today: NaiveDate) -> (usize, usize) {
    let mut best = 0;
    let mut run = 0;
    let mut previous: Option<NaiveDate> = None;
    for day in days {
        run = if previous.is_some_and(|p| *day - p == Duration::days(1)) {
            run + 1
        } else {
            1
        };
        best = best.max(run);
        previous = Some(*day);
    }
    let mut current = 0;
    let mut day = if days.contains(&today) {
        today
    } else {
        today - Duration::days(1)
    };
    while days.contains(&day) {
        current += 1;
        day -= Duration::days(1);
    }
    (current, best)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn listens_count_at_half_and_sessions_ignore_silence() {
        let events = vec![
            Listen {
                duration_ms: 10000,
                listened_ms: 5000,
                started_at: 0,
                ended_at: 10000,
            },
            Listen {
                duration_ms: 0,
                listened_ms: 0,
                started_at: 11000,
                ended_at: 12000,
            },
            Listen {
                duration_ms: 10000,
                listened_ms: 4999,
                started_at: 15000,
                ended_at: 25000,
            },
            Listen {
                duration_ms: 10000,
                listened_ms: 1000,
                started_at: 100000,
                ended_at: 101000,
            },
        ];
        assert!(events[0].counted());
        assert!(!events[1].counted() && !events[2].counted());
        assert_eq!(
            sessions(&events, 10000),
            vec![(0, 25000, 9999), (100000, 101000, 1000)]
        );
    }

    #[test]
    fn streak_keeps_yesterday_and_periods_use_local_midnight() {
        let day = NaiveDate::from_ymd_opt(2026, 12, 10).unwrap();
        let dates = [
            day - Duration::days(1),
            day - Duration::days(2),
            day - Duration::days(7),
        ]
        .into_iter()
        .collect();
        assert_eq!(streak(&dates, day), (2, 2));
        let tz: Tz = "Asia/Novosibirsk".parse().unwrap();
        let now = tz
            .with_ymd_and_hms(2026, 12, 10, 12, 0, 0)
            .single()
            .unwrap()
            .timestamp_millis();
        let (start, previous) = period_bounds("week", now, tz).unwrap().unwrap();
        assert_eq!(
            tz.timestamp_millis_opt(start)
                .single()
                .unwrap()
                .date_naive(),
            NaiveDate::from_ymd_opt(2026, 12, 7).unwrap()
        );
        assert_eq!(
            tz.timestamp_millis_opt(previous)
                .single()
                .unwrap()
                .date_naive(),
            NaiveDate::from_ymd_opt(2026, 11, 30).unwrap()
        );
        assert_eq!(period_bounds("all", now, tz).unwrap(), None);
    }

    #[test]
    fn matches_python_statistics_on_shared_events() {
        let now = 1765411200000i64;
        let input = [
            (1000, 60000, "a", "Straße", "x"),
            (70000, 10000, "a", "STRASSE", "x"),
            (86401000, 55000, "b", "Другой", "y"),
            (604801000, 20000, "c", "Скрыт", "z"),
            (170000000, 40000, "a", "Straße", "x"),
        ];
        let events: Vec<Event> = input
            .into_iter()
            .map(|(delta, played, track, artist, album)| Event {
                listen: Listen {
                    duration_ms: 100000,
                    listened_ms: played,
                    started_at: now - delta,
                    ended_at: now - delta + played,
                },
                track_id: track.into(),
                title: format!("Title {track}"),
                album: format!("Album {album}"),
                album_id: album.into(),
                album_artist: "Artist".into(),
                artists: vec![artist.into()],
                artist_ids: vec![format!("id-{artist}")],
            })
            .collect();
        let expected: Value =
            serde_json::from_str(include_str!("../tests/fixtures/stats-golden.json")).unwrap();
        let tz: Tz = "Asia/Novosibirsk".parse().unwrap();
        let unavailable = ["c".to_owned()].into_iter().collect();
        for period in ["today", "week", "month", "all"] {
            let actual = compute(&events, period, now, tz, 30, 50, &unavailable).unwrap();
            assert_eq!(actual, expected[period], "период {period}");
        }
    }

    #[test]
    fn matches_python_at_daylight_saving_transition() {
        let expected: Value =
            serde_json::from_str(include_str!("../tests/fixtures/stats-dst.json")).unwrap();
        let now = expected["now"].as_i64().unwrap();
        let event = Event {
            track_id: "a".into(),
            title: "Song".into(),
            album: "Album".into(),
            album_id: "a".into(),
            album_artist: "Artist".into(),
            artists: vec!["A".into()],
            artist_ids: vec!["id".into()],
            listen: Listen {
                duration_ms: 100000,
                listened_ms: 50000,
                started_at: now - 3600000,
                ended_at: now - 3550000,
            },
        };
        let tz: Tz = "America/Sao_Paulo".parse().unwrap();
        for period in ["today", "week", "month", "all"] {
            let actual =
                compute(std::slice::from_ref(&event), period, now, tz, 30, 50, &HashSet::new()).unwrap();
            assert_eq!(actual, expected["periods"][period], "период {period}");
        }
    }
}
