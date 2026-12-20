use serde::{Deserialize, Serialize};
use std::collections::HashMap;

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
pub struct DictionaryEntry {
    pub spoken: String,
    pub replacement: String,
    #[serde(default)]
    pub case_sensitive: bool,
}

#[derive(Debug, Clone, Default)]
pub struct CustomDictionary {
    entries: Vec<DictionaryEntry>,
    exact_map: HashMap<String, String>,
}

impl CustomDictionary {
    pub fn from_entries(entries: Vec<DictionaryEntry>) -> Self {
        let mut exact_map = HashMap::with_capacity(entries.len());
        for entry in &entries {
            let key = entry.spoken.trim().to_lowercase();
            if !key.is_empty() && !entry.replacement.trim().is_empty() {
                exact_map.insert(key, entry.replacement.trim().to_string());
            }
        }
        Self { entries, exact_map }
    }

    pub fn from_json(json: &str) -> Self {
        let entries: Vec<DictionaryEntry> = serde_json::from_str(json).unwrap_or_default();
        Self::from_entries(entries)
    }

    pub fn apply(&self, input: &str) -> (String, usize) {
        if self.entries.is_empty() || input.is_empty() {
            return (input.to_string(), 0);
        }

        let mut output = input.to_string();
        let mut replacements = 0usize;

        // Apply multi-word phrases longest-first so shorter terms don't split them.
        let mut sorted = self.entries.clone();
        sorted.sort_by(|a, b| b.spoken.len().cmp(&a.spoken.len()));

        for entry in sorted {
            let spoken = entry.spoken.trim();
            let replacement = entry.replacement.trim();
            if spoken.is_empty() || replacement.is_empty() {
                continue;
            }
            let (next, count) = replace_word_boundary(&output, spoken, replacement, entry.case_sensitive);
            if count > 0 {
                output = next;
                replacements += count;
            }
        }

        (output, replacements)
    }

    pub fn lookup_exact(&self, token: &str) -> Option<&str> {
        self.exact_map
            .get(&token.to_lowercase())
            .map(|s| s.as_str())
    }
}

fn is_word_char(c: char) -> bool {
    c.is_alphanumeric() || c == '_' || c == '\''
}

fn replace_word_boundary(
    haystack: &str,
    needle: &str,
    replacement: &str,
    case_sensitive: bool,
) -> (String, usize) {
    let hay_chars: Vec<char> = haystack.chars().collect();
    let needle_chars: Vec<char> = needle.chars().collect();
    if needle_chars.is_empty() || needle_chars.len() > hay_chars.len() {
        return (haystack.to_string(), 0);
    }

    let mut out = String::with_capacity(haystack.len());
    let mut i = 0usize;
    let mut count = 0usize;

    while i < hay_chars.len() {
        let can_match = i + needle_chars.len() <= hay_chars.len();
        if can_match {
            let prev_ok = i == 0 || !is_word_char(hay_chars[i - 1]);
            let next_ok = i + needle_chars.len() == hay_chars.len()
                || !is_word_char(hay_chars[i + needle_chars.len()]);
            if prev_ok && next_ok {
                let matched = hay_chars[i..i + needle_chars.len()]
                    .iter()
                    .zip(needle_chars.iter())
                    .all(|(h, n)| {
                        if case_sensitive {
                            h == n
                        } else {
                            h.to_lowercase().eq(n.to_lowercase())
                        }
                    });
                if matched {
                    out.push_str(replacement);
                    i += needle_chars.len();
                    count += 1;
                    continue;
                }
            }
        }
        out.push(hay_chars[i]);
        i += 1;
    }

    (out, count)
}
