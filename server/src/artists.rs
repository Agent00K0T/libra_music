//! Разделение строки исполнителей («A & B», «A, B», «A; B», «A feat. B») — порт `artists.py` (MIT).
//! Исключения и разрешённые строки читаются из тех же файлов, что у Python-сервера.

use std::{
    collections::HashSet,
    path::Path,
    sync::OnceLock,
};

use regex::Regex;
use unicode_normalization::UnicodeNormalization;

fn split_re() -> &'static Regex {
    static RE: OnceLock<Regex> = OnceLock::new();
    RE.get_or_init(|| Regex::new(r"(?i)\s*(?:&|,|;)\s*|\s+(?:feat\.?|ft\.|featuring)\s+").unwrap())
}

fn has_sep_re() -> &'static Regex {
    static RE: OnceLock<Regex> = OnceLock::new();
    RE.get_or_init(|| Regex::new(r"(?i)[&,;]|\s(?:feat\.?|ft\.|featuring)\s").unwrap())
}

fn feat_paren_re() -> &'static Regex {
    static RE: OnceLock<Regex> = OnceLock::new();
    RE.get_or_init(|| {
        Regex::new(r"(?i)\s*[(\[]\s*(?:feat\.?|ft\.|featuring)\s+([^)\]]+)[)\]]").unwrap()
    })
}

/// Ключ для сравнения имён: регистр, юникод-формы, лишние пробелы (как `norm_key` в Python).
pub fn norm_key(name: &str) -> String {
    let mut folded = String::new();
    for c in name.nfkc() {
        match c {
            'ß' | 'ẞ' => folded.push_str("ss"),
            _ => folded.extend(c.to_lowercase()),
        }
    }
    folded.split_whitespace().collect::<Vec<_>>().join(" ")
}

fn read_list(path: &Path) -> HashSet<String> {
    match std::fs::read_to_string(path) {
        Ok(text) => text
            .lines()
            .map(str::trim)
            .filter(|line| !line.is_empty() && !line.starts_with('#'))
            .map(norm_key)
            .collect(),
        Err(_) => HashSet::new(),
    }
}

#[derive(Debug, Clone)]
pub struct Splitter {
    exceptions: HashSet<String>,
    approved: Option<HashSet<String>>,
    // исключения скомпилированы один раз при загрузке, по убыванию длины:
    // компиляция на каждый вызов split() делала переименование артиста чудовищно медленным
    exception_patterns: Vec<Regex>,
}

impl Splitter {
    pub fn new(exceptions: HashSet<String>, approved: Option<HashSet<String>>) -> Self {
        let mut sorted: Vec<&String> = exceptions.iter().collect();
        sorted.sort_by(|a, b| b.len().cmp(&a.len()).then_with(|| a.cmp(b)));
        let exception_patterns = sorted
            .iter()
            .filter_map(|exc| Regex::new(&format!("(?i){}", regex::escape(exc))).ok())
            .collect();
        Splitter { exceptions, approved, exception_patterns }
    }

    pub fn load(exceptions: &Path, splits: &Path) -> Self {
        Splitter::new(
            read_list(exceptions),
            if splits.exists() { Some(read_list(splits)) } else { None },
        )
    }

    pub fn has_separators(&self, value: &str) -> bool {
        has_sep_re().is_match(value) || feat_paren_re().is_match(value)
    }

    /// Разделить строку исполнителей. `strict` — только разрешённые строки из списка.
    pub fn split(&self, value: &str, strict: bool) -> Vec<String> {
        let value = value.trim();
        if value.is_empty() {
            return Vec::new();
        }
        let key = norm_key(value);
        if self.exceptions.contains(&key) {
            return vec![value.to_owned()];
        }
        if strict
            && self.approved.as_ref().is_some_and(|a| !a.contains(&key))
            && self.has_separators(value)
        {
            return vec![value.to_owned()];
        }
        let value = feat_paren_re()
            .replace_all(value, |caps: &regex::Captures<'_>| format!(" feat. {}", &caps[1]))
            .into_owned();

        // защищаем имена-исключения внутри длинной строки: «Simon & Garfunkel, X»
        let mut norm_value: String = value.nfkc().collect();
        let mut protected: Vec<(String, String)> = Vec::new();
        for (i, pattern) in self.exception_patterns.iter().enumerate() {
            let placeholder = format!("\u{0}{i}\u{0}");
            while let Some(m) = pattern.find(&norm_value) {
                let original = m.as_str().to_owned();
                if original == placeholder {
                    break;
                }
                protected.push((placeholder.clone(), original));
                norm_value = format!("{}{}{}", &norm_value[..m.start()], placeholder, &norm_value[m.end()..]);
            }
        }

        let mut out: Vec<String> = Vec::new();
        let mut seen: HashSet<String> = HashSet::new();
        for part in split_re().split(&norm_value) {
            let mut restored = part.to_owned();
            for (placeholder, original) in &protected {
                restored = restored.replace(placeholder, original);
            }
            let cleaned = restored.trim_matches([' ', '(', ')', '[', ']']);
            if !cleaned.is_empty() && seen.insert(norm_key(cleaned)) {
                out.push(cleaned.to_owned());
            }
        }
        out
    }
}

fn title_feat_re() -> &'static Regex {
    static RE: OnceLock<Regex> = OnceLock::new();
    RE.get_or_init(|| {
        Regex::new(r"(?i)\s*(?:[(\[]\s*(?:feat\.?|ft\.|featuring)\s+([^)\]]+)[)\]]|\s(?:feat\.|ft\.|featuring)\s+(.+)$)").unwrap()
    })
}

/// «Песня (feat. A & B)» → («Песня», ["A & B"]): приписку убираем, гостей отдаём в исполнители.
pub fn split_title(title: &str) -> (String, Vec<String>) {
    let guests = std::cell::RefCell::new(Vec::<String>::new());
    let clean = title_feat_re().replace_all(title, |caps: &regex::Captures<'_>| {
        let guest = caps.get(1).or_else(|| caps.get(2)).map(|m| m.as_str().trim().to_owned()).unwrap_or_default();
        if !guest.is_empty() {
            guests.borrow_mut().push(guest);
        }
        ""
    });
    let clean = clean.trim();
    (
        if clean.is_empty() { title.trim().to_owned() } else { clean.to_owned() },
        guests.into_inner(),
    )
}

/// Все исполнители треков по порядку, без повторов (как `Library.all_artists`).
pub fn all_artists(splitter: &Splitter, per_track: &[Vec<String>]) -> Vec<String> {
    let mut everyone: Vec<String> = Vec::new();
    let mut seen: HashSet<String> = HashSet::new();
    for arts in per_track {
        for a in arts {
            for x in splitter.split(a, false) {
                let key = norm_key(&x);
                if key != "various artists" && key != "разные артисты" && seen.insert(key) {
                    everyone.push(x);
                }
            }
        }
    }
    everyone
}

#[cfg(test)]
mod tests {
    use super::*;

    fn plain() -> Splitter {
        Splitter::new(HashSet::new(), None)
    }

    #[test]
    fn splits_common_forms_and_dedups() {
        let s = plain();
        assert_eq!(s.split("A & B", false), ["A", "B"]);
        assert_eq!(s.split("A, B; C", false), ["A", "B", "C"]);
        assert_eq!(s.split("A feat. B", false), ["A", "B"]);
        assert_eq!(s.split("A (feat. B)", false), ["A", "B"]);
        assert_eq!(s.split("A, a", false), ["A"]);
        assert_eq!(s.split("Craft", false), ["Craft"]);
        assert_eq!(norm_key("  A  B "), "a b");
    }
}
