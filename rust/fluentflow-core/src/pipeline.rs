use crate::dictionary::CustomDictionary;
use serde::{Deserialize, Serialize};
use std::time::Instant;

#[derive(Debug, Clone, Copy, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "snake_case")]
pub enum WritingStyle {
    Auto,
    Clean,
    Professional,
    Concise,
    Bullets,
    Email,
    Code,
    Verbatim,
}

impl WritingStyle {
    pub fn from_id(id: &str) -> Self {
        match id.trim().to_lowercase().as_str() {
            "auto" => Self::Auto,
            "professional" => Self::Professional,
            "concise" => Self::Concise,
            "bullets" => Self::Bullets,
            "email" => Self::Email,
            "code" | "terminal" => Self::Code,
            "verbatim" => Self::Verbatim,
            _ => Self::Clean,
        }
    }

    pub fn as_id(&self) -> &'static str {
        match self {
            Self::Auto => "auto",
            Self::Clean => "clean",
            Self::Professional => "professional",
            Self::Concise => "concise",
            Self::Bullets => "bullets",
            Self::Email => "email",
            Self::Code => "code",
            Self::Verbatim => "verbatim",
        }
    }
}

#[derive(Debug, Clone, Copy, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "snake_case")]
pub enum FillerLevel {
    Off,
    Light,
    Balanced,
    Aggressive,
}

impl FillerLevel {
    pub fn from_id(id: &str) -> Self {
        match id.trim().to_lowercase().as_str() {
            "off" => Self::Off,
            "light" => Self::Light,
            "aggressive" => Self::Aggressive,
            _ => Self::Balanced,
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct CleanupResult {
    pub raw_text: String,
    pub polished_text: String,
    pub style: String,
    pub detected_context: String,
    pub fillers_removed: usize,
    pub stutters_removed: usize,
    pub self_corrections: usize,
    pub commands_applied: usize,
    pub dictionary_hits: usize,
    pub latency_us: u64,
    pub word_count_raw: usize,
    pub word_count_polished: usize,
}

const SINGLE_FILLERS_LIGHT: &[&str] = &["um", "umm", "uh", "uhh", "er", "err", "ah", "ahh", "hmm"];
const SINGLE_FILLERS_BALANCED: &[&str] = &[
    "um", "umm", "uh", "uhh", "er", "err", "ah", "ahh", "hmm", "hm", "eh", "huh",
];
const SINGLE_FILLERS_AGGRESSIVE: &[&str] = &[
    "um", "umm", "uh", "uhh", "er", "err", "ah", "ahh", "hmm", "hm", "eh", "huh", "basically",
    "literally", "honestly", "obviously", "totally",
];

const PHRASE_FILLERS_BALANCED: &[&[&str]] = &[
    &["you", "know"],
    &["i", "mean"],
    &["kind", "of"],
    &["sort", "of"],
    &["you", "see"],
];

const PHRASE_FILLERS_AGGRESSIVE: &[&[&str]] = &[
    &["you", "know"],
    &["i", "mean"],
    &["kind", "of"],
    &["sort", "of"],
    &["you", "see"],
    &["to", "be", "honest"],
    &["at", "the", "end", "of", "the", "day"],
    &["like", "i", "said"],
    &["or", "whatever"],
    &["if", "that", "makes", "sense"],
];

/// Chooses the best writing style for the target Android app package and transcript cues.
pub fn suggest_style_for_context(package_name: &str, text: &str) -> WritingStyle {
    let pkg = package_name.to_lowercase();
    let lower = text.to_lowercase();

    if pkg.contains("termux") || pkg.contains("vscode") || pkg.contains("acode") || pkg.contains("neovim") {
        return WritingStyle::Code;
    }
    if has_list_cues(&lower) {
        return WritingStyle::Bullets;
    }
    if pkg.contains("gm")
        || pkg.contains("mail")
        || pkg.contains("outlook")
        || pkg.contains("protonmail")
        || pkg.contains("spark")
    {
        return WritingStyle::Email;
    }
    if pkg.contains("slack")
        || pkg.contains("teams")
        || pkg.contains("linear")
        || pkg.contains("jira")
        || pkg.contains("docs")
    {
        return WritingStyle::Professional;
    }
    if pkg.contains("keep")
        || pkg.contains("notion")
        || pkg.contains("obsidian")
        || pkg.contains("notes")
    {
        return if lower.split_whitespace().count() > 14 {
            WritingStyle::Bullets
        } else {
            WritingStyle::Clean
        };
    }
    WritingStyle::Clean
}

fn has_list_cues(lower: &str) -> bool {
    (lower.contains("first ") && lower.contains("second "))
        || (lower.contains("number one") && lower.contains("number two"))
        || (lower.contains("item one") && lower.contains("item two"))
}

pub fn process_transcript(
    raw_text: &str,
    requested_style: WritingStyle,
    filler_level: FillerLevel,
    dictionary: &CustomDictionary,
) -> CleanupResult {
    process_transcript_with_context(raw_text, requested_style, filler_level, dictionary, "")
}

pub fn process_transcript_with_context(
    raw_text: &str,
    requested_style: WritingStyle,
    filler_level: FillerLevel,
    dictionary: &CustomDictionary,
    app_package: &str,
) -> CleanupResult {
    let start = Instant::now();
    let trimmed = raw_text.trim();
    let resolved_style = if requested_style == WritingStyle::Auto {
        suggest_style_for_context(app_package, trimmed)
    } else {
        requested_style
    };
    let context_label = detect_context_label(app_package, resolved_style);

    if trimmed.is_empty() {
        return CleanupResult {
            raw_text: String::new(),
            polished_text: String::new(),
            style: resolved_style.as_id().to_string(),
            detected_context: context_label,
            fillers_removed: 0,
            stutters_removed: 0,
            self_corrections: 0,
            commands_applied: 0,
            dictionary_hits: 0,
            latency_us: start.elapsed().as_micros() as u64,
            word_count_raw: 0,
            word_count_polished: 0,
        };
    }

    let word_count_raw = trimmed.split_whitespace().count();

    if resolved_style == WritingStyle::Code {
        let (after_corrections, self_corrections) = resolve_self_corrections(trimmed);
        let (after_fillers, fillers_removed) = strip_fillers(&after_corrections, filler_level);
        let (after_dict, dictionary_hits) = dictionary.apply(&after_fillers);
        let (polished_text, commands_applied) = apply_code_commands(&after_dict);
        let word_count_polished = polished_text.split_whitespace().count();
        return CleanupResult {
            raw_text: trimmed.to_string(),
            polished_text,
            style: resolved_style.as_id().to_string(),
            detected_context: context_label,
            fillers_removed,
            stutters_removed: 0,
            self_corrections,
            commands_applied,
            dictionary_hits,
            latency_us: start.elapsed().as_micros() as u64,
            word_count_raw,
            word_count_polished,
        };
    }

    if resolved_style == WritingStyle::Verbatim {
        let (cmd_text, commands_applied) = apply_spoken_commands(trimmed);
        let (dict_text, dictionary_hits) = dictionary.apply(&cmd_text);
        let polished = finalize_punctuation(&dict_text);
        let word_count_polished = polished.split_whitespace().count();
        return CleanupResult {
            raw_text: trimmed.to_string(),
            polished_text: polished,
            style: resolved_style.as_id().to_string(),
            detected_context: context_label,
            fillers_removed: 0,
            stutters_removed: 0,
            self_corrections: 0,
            commands_applied,
            dictionary_hits,
            latency_us: start.elapsed().as_micros() as u64,
            word_count_raw,
            word_count_polished,
        };
    }

    // 1. Apply spoken punctuation & newline commands.
    let (after_cmds, commands_applied) = apply_spoken_commands(trimmed);

    // 2. Resolve spoken self-corrections and restarts.
    let (after_corrections, self_corrections) = resolve_self_corrections(&after_cmds);

    // 3. Strip filler words & phrases.
    let (after_fillers, fillers_removed) = strip_fillers(&after_corrections, filler_level);

    // 4. Remove immediate repeated word stutters.
    let (after_stutters, stutters_removed) = collapse_stutters(&after_fillers);

    // 5. Apply custom vocabulary dictionary longest-first.
    let (after_dict, dictionary_hits) = dictionary.apply(&after_stutters);

    // 6. Normalize spacing, punctuation, contractions & sentence casing.
    let base_clean = finalize_punctuation(&after_dict);

    // 7. Apply requested/detected writing style.
    let polished_text = apply_style(&base_clean, resolved_style);
    let word_count_polished = polished_text.split_whitespace().count();

    CleanupResult {
        raw_text: trimmed.to_string(),
        polished_text,
        style: resolved_style.as_id().to_string(),
        detected_context: context_label,
        fillers_removed,
        stutters_removed,
        self_corrections,
        commands_applied,
        dictionary_hits,
        latency_us: start.elapsed().as_micros() as u64,
        word_count_raw,
        word_count_polished,
    }
}

fn detect_context_label(pkg: &str, style: WritingStyle) -> String {
    let p = pkg.to_lowercase();
    if p.contains("termux") || p.contains("vscode") || p.contains("acode") {
        "Terminal".into()
    } else if p.contains("gm") || p.contains("mail") || p.contains("outlook") {
        "Email".into()
    } else if p.contains("whatsapp") || p.contains("telegram") || p.contains("discord") || p.contains("messaging") {
        "Chat".into()
    } else if p.contains("slack") || p.contains("teams") || p.contains("linear") {
        "Work".into()
    } else if p.contains("notion") || p.contains("keep") || p.contains("obsidian") {
        "Notes".into()
    } else {
        style.as_id().to_string()
    }
}

fn apply_code_commands(input: &str) -> (String, usize) {
    let mut out = input.trim().to_string();
    let mut count = 0usize;

    let symbol_rules = [
        ("append redirect", ">>"),
        ("double dash", "--"),
        ("and and", "&&"),
        ("or or", "||"),
        ("new line", "\n"),
        ("dash", "-"),
        ("pipe", "|"),
        ("redirect", ">"),
    ];

    for (phrase, repl) in symbol_rules {
        let pattern = format!(" {phrase} ");
        let lower = out.to_lowercase();
        if lower.contains(&pattern) {
            let mut next = String::with_capacity(out.len());
            let mut rest = out.as_str();
            loop {
                let rl = rest.to_lowercase();
                if let Some(pos) = rl.find(&pattern) {
                    next.push_str(&rest[..pos]);
                    match repl {
                        "--" | "-" => {
                            next.push(' ');
                            next.push_str(repl);
                        }
                        "\n" => next.push('\n'),
                        _ => {
                            next.push(' ');
                            next.push_str(repl);
                            next.push(' ');
                        }
                    }
                    rest = &rest[pos + pattern.len()..];
                    count += 1;
                } else {
                    next.push_str(rest);
                    break;
                }
            }
            out = next;
        }
    }

    // Transform inline casing commands: "snake case foo bar", "camel case foo bar", "kebab case foo bar"
    let (cased, case_hits) = apply_identifier_casing(&out);
    out = cased;
    count += case_hits;

    let cleaned = out
        .split('\n')
        .map(|l| l.split_whitespace().collect::<Vec<_>>().join(" "))
        .collect::<Vec<_>>()
        .join("\n");
    (cleaned, count)
}

fn apply_identifier_casing(input: &str) -> (String, usize) {
    let mut total_hits = 0usize;
    let lines: Vec<String> = input
        .split('\n')
        .map(|line| {
            let (out, hits) = apply_identifier_casing_line(line);
            total_hits += hits;
            out
        })
        .collect();
    (lines.join("\n"), total_hits)
}

fn apply_identifier_casing_line(input: &str) -> (String, usize) {
    let words: Vec<&str> = input.split_whitespace().collect();
    if words.len() < 3 {
        return (input.to_string(), 0);
    }
    let mut out: Vec<String> = Vec::with_capacity(words.len());
    let mut i = 0usize;
    let mut hits = 0usize;

    while i < words.len() {
        let w = clean_token_lower(words[i]);
        let next = words.get(i + 1).map(|s| clean_token_lower(s)).unwrap_or_default();
        let mode = if next == "case" {
            match w.as_str() {
                "snake" => Some("snake"),
                "camel" => Some("camel"),
                "kebab" => Some("kebab"),
                _ => None,
            }
        } else {
            None
        };

        if let Some(m) = mode {
            let start = i + 2;
            let mut end = start;
            while end < words.len() && end - start < 4 {
                let tw = clean_token_lower(words[end]);
                if tw.is_empty()
                    || matches!(tw.as_str(), "--" | "-" | "|" | ">" | ">>" | "&&" | "||" | "in" | "to" | "on" | "for")
                    || words[end].starts_with('-')
                {
                    break;
                }
                end += 1;
            }
            if end > start {
                let segs: Vec<String> = words[start..end]
                    .iter()
                    .map(|s| clean_token_lower(s))
                    .filter(|s| !s.is_empty())
                    .collect();
                let formatted = match m {
                    "snake" => segs.join("_"),
                    "kebab" => segs.join("-"),
                    _ => segs
                        .iter()
                        .enumerate()
                        .map(|(idx, s)| {
                            if idx == 0 {
                                s.clone()
                            } else {
                                let mut ch = s.chars();
                                match ch.next() {
                                    Some(c) => c.to_uppercase().collect::<String>() + ch.as_str(),
                                    None => String::new(),
                                }
                            }
                        })
                        .collect::<String>(),
                };
                out.push(formatted);
                i = end;
                hits += 1;
                continue;
            }
        }

        out.push(words[i].to_string());
        i += 1;
    }

    (out.join(" "), hits)
}

fn clean_token_lower(tok: &str) -> String {
    tok.trim_matches(|c: char| !c.is_alphanumeric() && c != '\'')
        .to_lowercase()
}

fn apply_spoken_commands(input: &str) -> (String, usize) {
    let mut out = input.to_string();
    let mut count = 0usize;
    let rules = [
        (" new paragraph ", "\n\n"),
        (" new line ", "\n"),
        (" question mark", "?"),
        (" exclamation mark", "!"),
        (" exclamation point", "!"),
        (" full stop", "."),
        (" semicolon", ";"),
        (" period", "."),
        (" comma", ","),
        (" colon", ":"),
    ];

    for (phrase, repl) in rules {
        let lower = out.to_lowercase();
        if let Some(pos) = lower.find(phrase) {
            let mut next = String::with_capacity(out.len());
            next.push_str(&out[..pos]);
            next.push_str(repl);
            next.push_str(&out[pos + phrase.len()..]);
            out = next;
            count += 1;
        }
    }

    // Also handle trailing phrase without trailing space for newline commands
    let lower_trim = out.to_lowercase();
    if lower_trim.ends_with(" new paragraph") {
        let cut = out.len() - " new paragraph".len();
        out.truncate(cut);
        out.push_str("\n\n");
        count += 1;
    } else if lower_trim.ends_with(" new line") {
        let cut = out.len() - " new line".len();
        out.truncate(cut);
        out.push('\n');
        count += 1;
    }

    (out, count)
}

fn resolve_self_corrections(text: &str) -> (String, usize) {
    let mut corrections = 0usize;
    let paragraphs: Vec<String> = text
        .split('\n')
        .map(|line| {
            let words: Vec<&str> = line.split_whitespace().collect();
            if words.len() < 3 {
                return line.to_string();
            }
            let mut out: Vec<String> = Vec::with_capacity(words.len());
            let mut i = 0usize;

            while i < words.len() {
                let w = clean_token_lower(words[i]);
                let n1 = words.get(i + 1).map(|s| clean_token_lower(s)).unwrap_or_default();
                let n2 = words.get(i + 2).map(|s| clean_token_lower(s)).unwrap_or_default();

                // "scratch that" / "never mind" removes the preceding clause (up to 6 words or back to sentence break)
                if (w == "scratch" && n1 == "that") || (w == "never" && n1 == "mind") {
                    let mut popped = 0usize;
                    while popped < 6 {
                        if let Some(last) = out.last() {
                            if last.ends_with(['.', '!', '?']) {
                                break;
                            }
                            out.pop();
                            popped += 1;
                        } else {
                            break;
                        }
                    }
                    i += 2;
                    corrections += 1;
                    continue;
                }
                // "let me rephrase"
                if w == "let" && n1 == "me" && n2 == "rephrase" {
                    for _ in 0..out.len().min(3) {
                        out.pop();
                    }
                    i += 3;
                    corrections += 1;
                    continue;
                }
                // "wait no", "no wait", "actually no", "no actually"
                if (w == "wait" && n1 == "no")
                    || (w == "no" && n1 == "wait")
                    || (w == "actually" && n1 == "no")
                    || (w == "no" && n1 == "actually")
                    || (w == "de" && n1 == "fapt")
                {
                    out.pop();
                    i += 2;
                    corrections += 1;
                    continue;
                }
                // "sorry i meant"
                if w == "sorry" && n1 == "i" && n2 == "meant" {
                    out.pop();
                    i += 3;
                    corrections += 1;
                    continue;
                }
                // "i meant"
                if w == "i" && n1 == "meant" && i + 2 < words.len() {
                    out.pop();
                    i += 2;
                    corrections += 1;
                    continue;
                }
                // "correction" / "perdón" / "perdon"
                if (w == "correction" || w == "perdón" || w == "perdon") && i + 1 < words.len() {
                    out.pop();
                    i += 1;
                    corrections += 1;
                    continue;
                }

                out.push(words[i].to_string());
                i += 1;
            }

            out.join(" ")
        })
        .collect();

    (paragraphs.join("\n"), corrections)
}

fn strip_fillers(text: &str, level: FillerLevel) -> (String, usize) {
    if level == FillerLevel::Off {
        return (text.to_string(), 0);
    }

    let single_list = match level {
        FillerLevel::Off => &[][..],
        FillerLevel::Light => SINGLE_FILLERS_LIGHT,
        FillerLevel::Balanced => SINGLE_FILLERS_BALANCED,
        FillerLevel::Aggressive => SINGLE_FILLERS_AGGRESSIVE,
    };
    let phrase_list = match level {
        FillerLevel::Off | FillerLevel::Light => &[][..],
        FillerLevel::Balanced => PHRASE_FILLERS_BALANCED,
        FillerLevel::Aggressive => PHRASE_FILLERS_AGGRESSIVE,
    };

    let mut removed = 0usize;
    let lines: Vec<String> = text
        .split('\n')
        .map(|line| {
            let words: Vec<&str> = line.split_whitespace().collect();
            let lowers: Vec<String> = words.iter().map(|w| clean_token_lower(w)).collect();
            let mut out: Vec<String> = Vec::with_capacity(words.len());
            let mut i = 0usize;

            while i < words.len() {
                let mut matched_phrase = false;
                for phrase in phrase_list {
                    if i + phrase.len() <= lowers.len()
                        && phrase.iter().enumerate().all(|(k, p)| lowers[i + k] == *p)
                    {
                        i += phrase.len();
                        removed += 1;
                        matched_phrase = true;
                        break;
                    }
                }
                if matched_phrase {
                    continue;
                }

                let cur = &lowers[i];
                if !cur.is_empty() && single_list.contains(&cur.as_str()) {
                    i += 1;
                    removed += 1;
                    continue;
                }
                if level == FillerLevel::Aggressive && cur == "like" && i > 0 {
                    let prev = &lowers[i - 1];
                    if matches!(prev.as_str(), "was" | "just" | "so" | "really") {
                        i += 1;
                        removed += 1;
                        continue;
                    }
                }

                out.push(words[i].to_string());
                i += 1;
            }
            out.join(" ")
        })
        .collect();

    (lines.join("\n"), removed)
}

fn collapse_stutters(text: &str) -> (String, usize) {
    let mut removed = 0usize;
    let lines: Vec<String> = text
        .split('\n')
        .map(|line| {
            let words: Vec<&str> = line.split_whitespace().collect();
            if words.len() < 2 {
                return line.to_string();
            }
            let mut out: Vec<&str> = Vec::with_capacity(words.len());
            for w in words {
                if let Some(prev) = out.last() {
                    let p_clean = clean_token_lower(prev);
                    let w_clean = clean_token_lower(w);
                    if !w_clean.is_empty() && p_clean == w_clean && !prev.ends_with(['.', '!', '?']) {
                        removed += 1;
                        continue;
                    }
                }
                out.push(w);
            }
            out.join(" ")
        })
        .collect();

    (lines.join("\n"), removed)
}

fn finalize_punctuation(text: &str) -> String {
    let mut lines_out = Vec::new();
    for raw_line in text.split('\n') {
        let collapsed = raw_line
            .split_whitespace()
            .collect::<Vec<_>>()
            .join(" ")
            .replace(" ,", ",")
            .replace(" .", ".")
            .replace(" !", "!")
            .replace(" ?", "?")
            .replace(" ;", ";")
            .replace(" :", ":");
        let mut cleaned = collapsed.trim_matches(',').trim().to_string();
        if cleaned.is_empty() {
            lines_out.push(String::new());
            continue;
        }
        while cleaned.contains(",,") {
            cleaned = cleaned.replace(",,", ",");
        }
        let mut chars: Vec<char> = cleaned.chars().collect();
        let mut cap_next = true;
        for c in &mut chars {
            if cap_next && c.is_alphabetic() {
                let upper: Vec<char> = c.to_uppercase().collect();
                if upper.len() == 1 {
                    *c = upper[0];
                }
                cap_next = false;
            } else if *c == '.' || *c == '!' || *c == '?' {
                cap_next = true;
            } else if !c.is_whitespace() && cap_next && *c != '"' && *c != '\'' {
                cap_next = false;
            }
        }
        let mut result: String = chars.into_iter().collect();
        result = result
            .split(' ')
            .map(|tok| match tok {
                "i" => "I".to_string(),
                "i'm" => "I'm".to_string(),
                "i'll" => "I'll".to_string(),
                "i've" => "I've".to_string(),
                "i'd" => "I'd".to_string(),
                "im" => "I'm".to_string(),
                "ive" => "I've".to_string(),
                "dont" => "don't".to_string(),
                "doesnt" => "doesn't".to_string(),
                "cant" => "can't".to_string(),
                "wont" => "won't".to_string(),
                "didnt" => "didn't".to_string(),
                "isnt" => "isn't".to_string(),
                "arent" => "aren't".to_string(),
                "wasnt" => "wasn't".to_string(),
                "werent" => "weren't".to_string(),
                "hasnt" => "hasn't".to_string(),
                "havent" => "haven't".to_string(),
                "shouldnt" => "shouldn't".to_string(),
                "couldnt" => "couldn't".to_string(),
                "wouldnt" => "wouldn't".to_string(),
                "youre" => "you're".to_string(),
                "theyre" => "they're".to_string(),
                "theres" => "there's".to_string(),
                "thats" => "that's".to_string(),
                "whats" => "what's".to_string(),
                other => other.to_string(),
            })
            .collect::<Vec<_>>()
            .join(" ");

        if let Some(last) = result.chars().last() {
            if !matches!(last, '.' | '!' | '?' | ':' | ';') {
                result.push('.');
            }
        }
        lines_out.push(result);
    }

    lines_out.join("\n").trim().to_string()
}

fn apply_style(clean: &str, style: WritingStyle) -> String {
    if clean.is_empty() {
        return String::new();
    }

    match style {
        WritingStyle::Auto | WritingStyle::Clean | WritingStyle::Code | WritingStyle::Verbatim => clean.to_string(),
        WritingStyle::Professional => {
            let replacements = [
                ("gonna", "going to"),
                ("wanna", "want to"),
                ("gotta", "need to"),
                ("kinda", "somewhat"),
                ("sorta", "somewhat"),
                ("yeah", "yes"),
                ("yep", "yes"),
                ("nope", "no"),
                ("hey", "Hello"),
                ("thanks", "Thank you"),
                ("asap", "as soon as possible"),
                ("fyi", "for your awareness"),
                ("pls", "please"),
                ("thx", "thank you"),
            ];
            let mut out = clean.to_string();
            for (from, to) in replacements {
                out = replace_case_insensitive_word(&out, from, to);
            }
            finalize_punctuation(&out)
        }
        WritingStyle::Concise => {
            let fluff = [
                "just ",
                "really ",
                "very ",
                "quite ",
                "maybe ",
                "probably ",
                "in order to ",
                "as a matter of fact, ",
            ];
            let mut out = clean.to_string();
            for phrase in fluff {
                out = out.replace(phrase, "");
            }
            finalize_punctuation(&out)
        }
        WritingStyle::Bullets => {
            let normalized = clean
                .replace("First, ", "")
                .replace("first, ", "")
                .replace(" first ", ". ")
                .replace(" second ", ". ")
                .replace(" third ", ". ")
                .replace(" and then ", ". ")
                .replace(", and ", ". ")
                .replace(", also ", ". ");
            let parts = split_sentences(&normalized);
            if parts.is_empty() {
                format!("• {}", clean.trim_end_matches('.'))
            } else {
                parts
                    .into_iter()
                    .map(|s| format!("• {}", s.trim().trim_end_matches('.')))
                    .collect::<Vec<_>>()
                    .join("\n")
            }
        }
        WritingStyle::Email => {
            let body = apply_style(clean, WritingStyle::Professional);
            format!("Hi,\n\n{body}\n\nBest regards,")
        }
    }
}

fn split_sentences(text: &str) -> Vec<String> {
    let mut parts = Vec::new();
    let mut current = String::new();
    for c in text.chars() {
        if c == '\n' {
            let t = current.trim().to_string();
            if !t.is_empty() {
                parts.push(t);
            }
            current.clear();
            continue;
        }
        current.push(c);
        if c == '.' || c == '!' || c == '?' {
            let t = current.trim().to_string();
            if !t.is_empty() {
                parts.push(t);
            }
            current.clear();
        }
    }
    let tail = current.trim().to_string();
    if !tail.is_empty() {
        parts.push(tail);
    }
    parts
}

fn replace_case_insensitive_word(input: &str, target: &str, replacement: &str) -> String {
    input
        .split('\n')
        .map(|line| {
            line.split(' ')
                .map(|tok| {
                    let stripped = tok.trim_matches(|c: char| !c.is_alphanumeric());
                    if stripped.eq_ignore_ascii_case(target) {
                        tok.replace(stripped, replacement)
                    } else {
                        tok.to_string()
                    }
                })
                .collect::<Vec<_>>()
                .join(" ")
        })
        .collect::<Vec<_>>()
        .join("\n")
}

// --- v4.0: Multilingual Whisper Hallucination & Subtitle-Credit Filter ---

const HALLUCINATION_PHRASES: &[&str] = &[
    "thank you",
    "thank you for watching",
    "thank you very much",
    "thank you so much",
    "thanks for watching",
    "please subscribe",
    "like and subscribe",
    "subtitles by",
    "subtitles by the amara.org community",
    "you",
];

const SUBTITLE_CREDITS: &[&str] = &[
    "subtitles by the amara.org community",
    "subtitles made by the community of amara.org",
    "subtitles created by the amara.org community",
    "untertitel im auftrag des zdf",
    "untertitel im auftrag des zdf für funk",
    "untertitelung im auftrag des zdf",
    "untertitelung im auftrag des zdf für funk",
    "untertitelung des zdf",
    "untertitelung des zdf für funk",
    "untertitel der amara.org community",
    "sous titres réalisés par la communauté d amara.org",
    "sous titrage société radio canada",
    "subtítulos realizados por la comunidad de amara.org",
    "subtítulos por la comunidad de amara.org",
    "subtitulado por la comunidad de amara.org",
    "sottotitoli creati dalla comunità amara.org",
    "sottotitoli e revisione a cura di qtss",
    "sottotitoli a cura di qtss",
    "legendas pela comunidade amara.org",
    "legendas pela comunidade de amara.org",
    "ondertitels ingediend door de amara.org gemeenschap",
    "ondertiteld door de amara.org gemeenschap",
    "napisy stworzone przez społeczność amara.org",
    "napisy wykonane przez społeczność amara.org",
    "undertekster av ai media",
    "undertekster af ai media",
    "altyazı m k",
    "субтитры сделал dimatorzok",
    "субтитры создавал dimatorzok",
    "субтитры подготовлены сообществом amara.org",
    "字幕by索兰娅",
    "字幕由amara.org社区提供",
    "ترجمة نانسي قنقر",
];

fn normalize_for_credit_match(text: &str) -> String {
    let mut out = String::with_capacity(text.len());
    let mut prev_space = true;
    for ch in text.trim().to_lowercase().chars() {
        if ch.is_alphanumeric() || ch == '.' {
            out.push(ch);
            prev_space = false;
        } else if !prev_space {
            out.push(' ');
            prev_space = true;
        }
    }
    out.trim().to_string()
}

pub fn is_subtitle_credit(text: &str) -> bool {
    let normalized = normalize_for_credit_match(text);
    if normalized.is_empty() {
        return false;
    }
    let normalized_no_dots = normalized.replace('.', " ").split_whitespace().collect::<Vec<_>>().join(" ");
    let check_match = |candidate: &str| {
        SUBTITLE_CREDITS.iter().any(|c| {
            let cn = c.replace('.', " ").split_whitespace().collect::<Vec<_>>().join(" ");
            candidate == *c || candidate == cn
        })
    };
    if check_match(&normalized) || check_match(&normalized_no_dots) {
        return true;
    }
    if let Some((head, tail)) = normalized.rsplit_once(' ') {
        let is_year = tail.len() == 4
            && tail.chars().all(|c| c.is_ascii_digit())
            && (tail.starts_with("19") || tail.starts_with("20"));
        if is_year {
            let head_no_dots = head.replace('.', " ").split_whitespace().collect::<Vec<_>>().join(" ");
            return check_match(head) || check_match(&head_no_dots);
        }
    }
    false
}

/// Returns true only when the entire transcript is a known Whisper silence hallucination
/// or exact subtitle credit. When `no_speech_prob` is provided, stock phrases require >= 0.1.
pub fn is_whisper_hallucination(text: &str, no_speech_prob: Option<f32>) -> bool {
    let trimmed = text.trim();
    if trimmed.is_empty() {
        return true;
    }
    if is_subtitle_credit(trimmed) {
        return true;
    }
    let lower = trimmed
        .to_lowercase()
        .trim_matches(|c: char| !c.is_alphanumeric() && c != ' ')
        .to_string();
    let is_stock = HALLUCINATION_PHRASES.contains(&lower.as_str());
    if !is_stock {
        return false;
    }
    match no_speech_prob {
        Some(p) => p >= 0.1,
        None => false,
    }
}

/// Zero-key offline fallback transforms for Edit Mode ("select text + speak an instruction").
pub fn apply_edit_command(selected: &str, command: &str) -> Option<String> {
    let src = selected.trim();
    if src.is_empty() {
        return None;
    }
    let cmd = command.trim().to_lowercase();
    if cmd.contains("uppercase") || cmd.contains("all caps") || cmd.contains("capitalize everything") {
        return Some(src.to_uppercase());
    }
    if cmd.contains("lowercase") || cmd.contains("all lower") {
        return Some(src.to_lowercase());
    }
    if cmd.contains("title case") {
        let titled = src
            .split_whitespace()
            .map(|w| {
                let mut ch = w.chars();
                match ch.next() {
                    Some(first) => format!("{}{}", first.to_uppercase(), ch.as_str().to_lowercase()),
                    None => String::new(),
                }
            })
            .collect::<Vec<_>>()
            .join(" ");
        return Some(titled);
    }
    if cmd.contains("bullet") || cmd.contains("list") {
        return Some(apply_style(src, WritingStyle::Bullets));
    }
    if cmd.contains("shorter") || cmd.contains("concise") || cmd.contains("trim") {
        return Some(apply_style(src, WritingStyle::Concise));
    }
    if cmd.contains("professional") || cmd.contains("formal") {
        return Some(apply_style(src, WritingStyle::Professional));
    }
    if cmd.contains("single line") || cmd.contains("one line") {
        return Some(src.split_whitespace().collect::<Vec<_>>().join(" "));
    }
    if cmd.contains("remove filler") || cmd.contains("clean") || cmd.contains("fix") {
        let res = process_transcript(src, WritingStyle::Clean, FillerLevel::Aggressive, &CustomDictionary::default());
        return Some(res.polished_text);
    }
    None
}
