use serde::{Deserialize, Serialize};
use std::collections::HashMap;

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
pub struct ParsedIntent {
    pub action: String,
    pub params: HashMap<String, String>,
    pub requires_confirm: bool,
    pub speak: String,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
pub struct IntentBatch {
    pub matched: bool,
    pub actions: Vec<ParsedIntent>,
}

/// Fast, offline, deterministic intent router (<1 ms).
/// Handles everyday Android commands without an LLM round-trip.
/// Returns `matched: false` for complex or conversational prompts so FlowBrain can handle them.
pub fn parse_intent_batch(input: &str) -> IntentBatch {
    let trimmed = input.trim().trim_end_matches(['.', '!', '?']).trim();
    if trimmed.is_empty() {
        return IntentBatch {
            matched: false,
            actions: vec![],
        };
    }

    // Try multi-command chaining first ("turn off flashlight and set a 5 minute timer").
    let parts = split_commands(trimmed);
    if parts.len() > 1 {
        let mut parsed = Vec::with_capacity(parts.len());
        for part in &parts {
            if let Some(intent) = parse_single(part) {
                parsed.push(intent);
            } else {
                // If any clause isn't a deterministic command, let the AI brain handle the full sentence.
                return IntentBatch {
                    matched: false,
                    actions: vec![],
                };
            }
        }
        return IntentBatch {
            matched: true,
            actions: parsed,
        };
    }

    match parse_single(trimmed) {
        Some(intent) => IntentBatch {
            matched: true,
            actions: vec![intent],
        },
        None => IntentBatch {
            matched: false,
            actions: vec![],
        },
    }
}

fn split_commands(input: &str) -> Vec<String> {
    let lower = input.to_lowercase();
    for sep in [" and then ", " then ", "; "] {
        if lower.contains(sep) {
            return split_keep_original(input, &lower, sep);
        }
    }
    if lower.contains(" and ") {
        let candidates = split_keep_original(input, &lower, " and ");
        if candidates.len() >= 2 && candidates.iter().all(|c| parse_single(c).is_some()) {
            return candidates;
        }
    }
    vec![input.to_string()]
}

fn split_keep_original(input: &str, lower: &str, sep: &str) -> Vec<String> {
    let mut out = Vec::new();
    let mut start = 0usize;
    while let Some(rel) = lower[start..].find(sep) {
        let end = start + rel;
        let seg = input[start..end].trim();
        if !seg.is_empty() {
            out.push(seg.to_string());
        }
        start = end + sep.len();
    }
    let tail = input[start..].trim();
    if !tail.is_empty() {
        out.push(tail.to_string());
    }
    out
}

fn strip_prefix_ci<'a>(input: &'a str, prefix: &str) -> Option<&'a str> {
    let l = input.to_lowercase();
    if l.starts_with(prefix) {
        Some(input[prefix.len()..].trim())
    } else {
        None
    }
}

fn make_intent(
    action: &str,
    pairs: &[(&str, String)],
    requires_confirm: bool,
    speak: String,
) -> ParsedIntent {
    let mut params = HashMap::new();
    for (k, v) in pairs {
        params.insert((*k).to_string(), v.clone());
    }
    ParsedIntent {
        action: action.to_string(),
        params,
        requires_confirm,
        speak,
    }
}

fn parse_single(raw: &str) -> Option<ParsedIntent> {
    let text = raw
        .trim()
        .trim_start_matches(|c: char| !c.is_alphanumeric())
        .trim();
    let stripped = strip_wake_word(text);
    let lower = stripped.to_lowercase();

    // 0. Instant device utilities (check BEFORE memory_get so "what's my battery" never hits memory!)
    if lower.contains("battery level") || lower.contains("battery percentage") || lower == "battery" || lower.contains("how much battery") || lower.contains("what's my battery") || lower.contains("what is my battery") {
        return Some(make_intent("battery_status", &[], false, "Checking battery.".into()));
    }
    if matches!(lower.as_str(), "what time is it" | "what's the time" | "current time" | "time now" | "tell me the time") {
        return Some(make_intent("current_time", &[], false, "Checking the time.".into()));
    }
    if matches!(lower.as_str(), "what is the date" | "what's the date" | "what is today's date" | "what's today's date" | "today's date" | "current date") {
        return Some(make_intent("current_date", &[], false, "Checking today's date.".into()));
    }
    if matches!(lower.as_str(), "flip a coin" | "flip coin" | "toss a coin") {
        return Some(make_intent("flip_coin", &[], false, "Flipping a coin.".into()));
    }
    if matches!(lower.as_str(), "roll a dice" | "roll dice" | "roll a die" | "roll die") {
        return Some(make_intent("roll_dice", &[], false, "Rolling a die.".into()));
    }
    if lower.contains("read clipboard") || lower.contains("what did i copy") || lower.contains("what's in my clipboard") || lower.contains("show clipboard") {
        return Some(make_intent("read_clipboard", &[], false, "Reading clipboard.".into()));
    }

    // 1. Memory commands
    if matches!(
        lower.as_str(),
        "what do you remember" | "list memory" | "show memory" | "my memories"
    ) {
        return Some(make_intent(
            "memory_list",
            &[],
            false,
            "Here is what I remember.".into(),
        ));
    }
    if let Some(rest) = strip_prefix_ci(stripped, "remember that ")
        .or_else(|| strip_prefix_ci(stripped, "remember my "))
        .or_else(|| strip_prefix_ci(stripped, "remember "))
    {
        if let Some((k, v)) = split_kv(rest) {
            let key = k.trim().to_lowercase();
            let val = v.trim().to_string();
            if !key.is_empty() && !val.is_empty() {
                return Some(make_intent(
                    "memory_save",
                    &[("key", key.clone()), ("value", val)],
                    false,
                    format!("Got it, I'll remember your {key}."),
                ));
            }
        }
    }
    if let Some(rest) = strip_prefix_ci(stripped, "what is my ")
        .or_else(|| strip_prefix_ci(stripped, "what's my "))
        .or_else(|| strip_prefix_ci(stripped, "recall my "))
        .or_else(|| strip_prefix_ci(stripped, "recall "))
    {
        let key = rest.trim().trim_end_matches('?').to_lowercase();
        if !key.is_empty() && key.split_whitespace().count() <= 4 {
            return Some(make_intent(
                "memory_get",
                &[("key", key.clone())],
                false,
                format!("Checking your {key}."),
            ));
        }
    }

    // 2. Flashlight / torch
    if lower.contains("flashlight") || lower.contains("torch") {
        let state = if lower.contains("off") || lower.contains("disable") || lower.contains("stop") {
            "off"
        } else if lower.contains("on") || lower.contains("enable") || lower.contains("start") {
            "on"
        } else {
            "toggle"
        };
        let speak = match state {
            "on" => "Flashlight on.".into(),
            "off" => "Flashlight off.".into(),
            _ => "Toggled flashlight.".into(),
        };
        return Some(make_intent(
            "flashlight",
            &[("state", state.into())],
            false,
            speak,
        ));
    }

    // 3. Device global actions
    if matches!(
        lower.as_str(),
        "take a screenshot" | "take screenshot" | "screenshot" | "capture screen"
    ) {
        return Some(make_intent(
            "device_action",
            &[("kind", "screenshot".into())],
            false,
            "Taking a screenshot.".into(),
        ));
    }
    if matches!(lower.as_str(), "go home" | "home screen") {
        return Some(make_intent(
            "device_action",
            &[("kind", "home".into())],
            false,
            "Going home.".into(),
        ));
    }
    if matches!(lower.as_str(), "go back" | "navigate back") {
        return Some(make_intent(
            "device_action",
            &[("kind", "back".into())],
            false,
            "Going back.".into(),
        ));
    }
    if matches!(lower.as_str(), "open recents" | "recent apps" | "show recents") {
        return Some(make_intent(
            "device_action",
            &[("kind", "recents".into())],
            false,
            "Opening recent apps.".into(),
        ));
    }
    if matches!(lower.as_str(), "lock screen" | "lock phone" | "lock my phone") {
        return Some(make_intent(
            "device_action",
            &[("kind", "lock".into())],
            false,
            "Locking screen.".into(),
        ));
    }
    if matches!(
        lower.as_str(),
        "open notifications" | "show notifications" | "pull down notifications"
    ) {
        return Some(make_intent(
            "device_action",
            &[("kind", "notifications".into())],
            false,
            "Opening notifications.".into(),
        ));
    }

    // 4. Volume & mute
    if lower.contains("volume") || lower == "mute" || lower == "unmute" {
        if let Some(pct) = extract_percent(&lower) {
            return Some(make_intent(
                "volume",
                &[("mode", "set".into()), ("percent", pct.to_string())],
                false,
                format!("Volume set to {pct} percent."),
            ));
        }
        let mode = if lower.contains("unmute") {
            "unmute"
        } else if lower.contains("mute") {
            "mute"
        } else if lower.contains("up") || lower.contains("louder") || lower.contains("increase") || lower.contains("raise") {
            "up"
        } else if lower.contains("down") || lower.contains("quieter") || lower.contains("lower") || lower.contains("decrease") {
            "down"
        } else {
            return None;
        };
        return Some(make_intent(
            "volume",
            &[("mode", mode.into())],
            false,
            format!("Volume {mode}."),
        ));
    }

    // 5. Media playback
    if matches!(lower.as_str(), "pause music" | "pause media" | "pause") {
        return Some(make_intent("media", &[("command", "pause".into())], false, "Paused.".into()));
    }
    if matches!(lower.as_str(), "play music" | "resume music" | "resume") {
        return Some(make_intent("media", &[("command", "play".into())], false, "Resuming.".into()));
    }
    if matches!(lower.as_str(), "next song" | "next track" | "skip song" | "skip track") {
        return Some(make_intent("media", &[("command", "next".into())], false, "Next track.".into()));
    }
    if matches!(lower.as_str(), "previous song" | "previous track" | "last song") {
        return Some(make_intent("media", &[("command", "previous".into())], false, "Previous track.".into()));
    }

    // 6. Timer
    if lower.contains("timer") {
        if let Some(secs) = parse_duration_seconds(&lower) {
            let label = human_duration(secs);
            return Some(make_intent(
                "set_timer",
                &[("seconds", secs.to_string()), ("label", "Flow Timer".into())],
                false,
                format!("Timer set for {label}."),
            ));
        }
    }

    // 7. Alarm
    if lower.contains("alarm") || lower.starts_with("wake me") {
        if let Some((hour, minute)) = parse_time_24h(&lower) {
            return Some(make_intent(
                "set_alarm",
                &[
                    ("hour", hour.to_string()),
                    ("minute", minute.to_string()),
                    ("label", "Flow Alarm".into()),
                ],
                false,
                format!("Alarm set for {:02}:{:02}.", hour, minute),
            ));
        }
    }

    // 8. Quick notes
    if let Some(note) = strip_prefix_ci(stripped, "note that ")
        .or_else(|| strip_prefix_ci(stripped, "save note "))
        .or_else(|| strip_prefix_ci(stripped, "take a note "))
    {
        if !note.is_empty() {
            return Some(make_intent(
                "save_note",
                &[("text", note.to_string())],
                false,
                "Note saved.".into(),
            ));
        }
    }

    // 9. Settings panels
    if lower.contains("wifi settings") || lower.contains("wi-fi settings") || lower == "open wifi" {
        return Some(make_intent("settings_panel", &[("panel", "wifi".into())], false, "Opening Wi-Fi settings.".into()));
    }
    if lower.contains("bluetooth settings") || lower == "open bluetooth" {
        return Some(make_intent("settings_panel", &[("panel", "bluetooth".into())], false, "Opening Bluetooth settings.".into()));
    }
    if lower.contains("display settings") {
        return Some(make_intent("settings_panel", &[("panel", "display".into())], false, "Opening display settings.".into()));
    }
    if lower.contains("battery settings") {
        return Some(make_intent("settings_panel", &[("panel", "battery".into())], false, "Opening battery settings.".into()));
    }
    if lower.contains("assistant settings") || lower.contains("default assistant") {
        return Some(make_intent("settings_panel", &[("panel", "assistant".into())], false, "Opening default assistant settings.".into()));
    }

    // 10. Navigation
    if let Some(dest) = strip_prefix_ci(stripped, "navigate to ")
        .or_else(|| strip_prefix_ci(stripped, "directions to "))
        .or_else(|| strip_prefix_ci(stripped, "take me to "))
    {
        if !dest.is_empty() {
            return Some(make_intent(
                "navigate",
                &[("destination", dest.to_string())],
                false,
                format!("Navigating to {dest}."),
            ));
        }
    }

    // 11. Web / YouTube search
    if let Some(q) = strip_prefix_ci(stripped, "search youtube for ")
        .or_else(|| strip_prefix_ci(stripped, "youtube search "))
        .or_else(|| strip_prefix_ci(stripped, "play on youtube "))
    {
        if !q.is_empty() {
            return Some(make_intent(
                "web_search",
                &[("engine", "youtube".into()), ("query", q.to_string())],
                false,
                format!("Searching YouTube for {q}."),
            ));
        }
    }
    if let Some(q) = strip_prefix_ci(stripped, "search for ")
        .or_else(|| strip_prefix_ci(stripped, "search google for "))
        .or_else(|| strip_prefix_ci(stripped, "google "))
    {
        if !q.is_empty() {
            return Some(make_intent(
                "web_search",
                &[("engine", "google".into()), ("query", q.to_string())],
                false,
                format!("Searching for {q}."),
            ));
        }
    }

    // 12. Calls & SMS (always confirm first!)
    if let Some(target) = strip_prefix_ci(stripped, "call ")
        .or_else(|| strip_prefix_ci(stripped, "dial "))
    {
        if !target.is_empty() && target.split_whitespace().count() <= 4 {
            return Some(make_intent(
                "call",
                &[("target", target.to_string())],
                true,
                format!("Ready to dial {target}. Tap confirm to proceed."),
            ));
        }
    }
    if let Some(rest) = strip_prefix_ci(stripped, "text ")
        .or_else(|| strip_prefix_ci(stripped, "sms "))
    {
        let parts: Vec<&str> = rest.splitn(2, ' ').collect();
        if parts.len() == 2 {
            let target = parts[0].trim();
            let msg = parts[1].trim();
            if !target.is_empty() && !msg.is_empty() {
                return Some(make_intent(
                    "sms",
                    &[("target", target.to_string()), ("message", msg.to_string())],
                    true,
                    format!("Drafted message to {target}. Tap confirm to open."),
                ));
            }
        }
    }

    // 13. Open app or URL (last so "open wifi settings" etc. win above)
    if let Some(raw_app) = strip_prefix_ci(stripped, "open ")
        .or_else(|| strip_prefix_ci(stripped, "launch "))
        .or_else(|| strip_prefix_ci(stripped, "start app "))
        .or_else(|| strip_prefix_ci(stripped, "go to "))
    {
        let app = raw_app.trim();
        if !app.is_empty() && app.split_whitespace().count() <= 4 {
            // URL detection ("open github.com")
            if app.contains('.') && !app.contains(' ') {
                let url = if app.starts_with("http://") || app.starts_with("https://") {
                    app.to_string()
                } else {
                    format!("https://{app}")
                };
                return Some(make_intent(
                    "open_url",
                    &[("url", url)],
                    false,
                    format!("Opening {app}."),
                ));
            }
            let normalized = normalize_app_alias(app);
            return Some(make_intent(
                "open_app",
                &[("target", normalized.clone())],
                false,
                format!("Opening {normalized}."),
            ));
        }
    }

    None
}

fn normalize_app_alias(raw: &str) -> String {
    let l = raw.trim().to_lowercase();
    match l.as_str() {
        "you too" | "you to" | "you tube" | "u tube" | "utube" | "youtube" => "YouTube".into(),
        "whats app" | "what's app" | "whatsapp" | "watsapp" => "WhatsApp".into(),
        "turmux" | "ter mux" | "termux" | "term x" | "termix" => "Termux".into(),
        "dis cord" | "discord" | "this cord" => "Discord".into(),
        "spot if i" | "spotify" | "spot if y" => "Spotify".into(),
        "insta gram" | "instagram" | "insta" => "Instagram".into(),
        "face book" | "facebook" => "Facebook".into(),
        "tele gram" | "telegram" => "Telegram".into(),
        "tik tok" | "tiktok" => "TikTok".into(),
        "git hub" | "github" => "GitHub".into(),
        "g mail" | "gmail" => "Gmail".into(),
        "chorme" | "crowm" | "chrome" => "Chrome".into(),
        _ => raw.trim().to_string(),
    }
}

fn strip_wake_word(text: &str) -> &str {
    let lower = text.to_lowercase();
    for wake in ["hey flow, ", "hey flow ", "ok flow ", "flow, ", "flow "] {
        if lower.starts_with(wake) {
            return text[wake.len()..].trim();
        }
    }
    text
}

fn split_kv(rest: &str) -> Option<(&str, &str)> {
    let lower = rest.to_lowercase();
    for sep in [" is ", " = ", ": "] {
        if let Some(pos) = lower.find(sep) {
            return Some((&rest[..pos], &rest[pos + sep.len()..]));
        }
    }
    None
}

fn extract_percent(lower: &str) -> Option<u32> {
    for tok in lower.split_whitespace() {
        let digits = tok.trim_end_matches('%').trim_matches(|c: char| !c.is_ascii_digit());
        if !digits.is_empty() {
            if let Ok(n) = digits.parse::<u32>() {
                return Some(n.min(100));
            }
        }
    }
    None
}

fn parse_duration_seconds(lower: &str) -> Option<u64> {
    let words: Vec<&str> = lower.split_whitespace().collect();
    let mut total = 0u64;
    let mut i = 0usize;
    while i < words.len() {
        let num_str = words[i].trim_matches(|c: char| !c.is_ascii_digit());
        let n = num_str.parse::<u64>().ok().or_else(|| word_to_num(words[i]));
        if let Some(val) = n {
            if let Some(unit) = words.get(i + 1) {
                let u = unit.trim_matches(|c: char| !c.is_alphabetic());
                if u.starts_with("hour") || u == "hr" || u == "hrs" || u == "h" {
                    total += val * 3600;
                    i += 2;
                    continue;
                } else if u.starts_with("min") || u == "m" {
                    total += val * 60;
                    i += 2;
                    continue;
                } else if u.starts_with("sec") || u == "s" {
                    total += val;
                    i += 2;
                    continue;
                }
            }
        }
        i += 1;
    }
    if total > 0 { Some(total) } else { None }
}

fn word_to_num(w: &str) -> Option<u64> {
    match w {
        "one" | "a" => Some(1),
        "two" => Some(2),
        "three" => Some(3),
        "four" => Some(4),
        "five" => Some(5),
        "ten" => Some(10),
        "fifteen" => Some(15),
        "twenty" => Some(20),
        "thirty" => Some(30),
        "forty" => Some(40),
        "half" => Some(1),
        _ => None,
    }
}

fn human_duration(secs: u64) -> String {
    if secs >= 3600 {
        let h = secs / 3600;
        let m = (secs % 3600) / 60;
        if m > 0 { format!("{h} hr {m} min") } else { format!("{h} hour") }
    } else if secs >= 60 {
        let m = secs / 60;
        let s = secs % 60;
        if s > 0 { format!("{m} min {s} sec") } else { format!("{m} min") }
    } else {
        format!("{secs} sec")
    }
}

fn parse_time_24h(lower: &str) -> Option<(u32, u32)> {
    let is_pm = lower.contains(" pm") || lower.contains("p.m") || lower.ends_with("pm");
    let is_am = lower.contains(" am") || lower.contains("a.m") || lower.ends_with("am");

    let mut nums = Vec::new();
    for tok in lower.split_whitespace() {
        let clean = tok.trim_end_matches("am").trim_end_matches("pm");
        if let Some((h, m)) = clean.split_once(':') {
            if let (Ok(hv), Ok(mv)) = (h.parse::<u32>(), m.parse::<u32>()) {
                return Some((adjust_hour(hv, is_am, is_pm), mv.min(59)));
            }
        }
        let d = clean.trim_matches(|c: char| !c.is_ascii_digit());
        if !d.is_empty() {
            if let Ok(n) = d.parse::<u32>() {
                nums.push(n);
            }
        }
    }

    match nums.as_slice() {
        [h] if *h <= 23 => Some((adjust_hour(*h, is_am, is_pm), 0)),
        [h, m, ..] if *h <= 23 && *m <= 59 => Some((adjust_hour(*h, is_am, is_pm), *m)),
        _ => None,
    }
}

fn adjust_hour(h: u32, is_am: bool, is_pm: bool) -> u32 {
    if is_pm && h < 12 {
        h + 12
    } else if is_am && h == 12 {
        0
    } else {
        h.min(23)
    }
}
