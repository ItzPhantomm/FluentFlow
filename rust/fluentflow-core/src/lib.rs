pub mod audio;
pub mod dictionary;
pub mod intent;
pub mod model;
pub mod pipeline;

use audio::analyze_pcm16;
use dictionary::CustomDictionary;
use intent::parse_intent_batch;
use model::{build_gemma_cleanup_prompt, default_model_catalog};
use pipeline::{
    apply_edit_command, is_whisper_hallucination, process_transcript_with_context, FillerLevel,
    WritingStyle,
};

pub fn parse_intent_json(input: &str) -> String {
    serde_json::to_string(&parse_intent_batch(input))
        .unwrap_or_else(|_| r#"{"matched":false,"actions":[]}"#.to_string())
}

pub fn process_json(
    raw_text: &str,
    style_id: &str,
    filler_level: &str,
    dict_json: &str,
    app_package: &str,
) -> String {
    let style = WritingStyle::from_id(style_id);
    let level = FillerLevel::from_id(filler_level);
    let dict = CustomDictionary::from_json(dict_json);
    let result = process_transcript_with_context(raw_text, style, level, &dict, app_package);
    serde_json::to_string(&result).unwrap_or_else(|_| "{}".to_string())
}

pub fn model_catalog_json() -> String {
    serde_json::to_string(&default_model_catalog()).unwrap_or_else(|_| "[]".to_string())
}

pub fn gemma_prompt(style_id: &str, raw_text: &str, custom_terms_json: &str) -> String {
    let terms: Vec<String> = serde_json::from_str(custom_terms_json).unwrap_or_default();
    build_gemma_cleanup_prompt(style_id, raw_text, &terms)
}

pub fn analyze_audio_json(samples: &[i16], threshold_dbfs: f32) -> String {
    let metrics = analyze_pcm16(samples, threshold_dbfs);
    serde_json::to_string(&metrics).unwrap_or_else(|_| "{}".to_string())
}

pub fn is_hallucination(text: &str, no_speech_prob: f32) -> bool {
    let prob = if no_speech_prob >= 0.0 {
        Some(no_speech_prob)
    } else {
        None
    };
    is_whisper_hallucination(text, prob)
}

pub fn offline_edit(selected: &str, command: &str) -> String {
    apply_edit_command(selected, command).unwrap_or_default()
}

#[cfg(target_os = "android")]
mod jni_bridge {
    use super::*;
    use jni::objects::{JClass, JShortArray, JString};
    use jni::sys::{jfloat, jstring};
    use jni::JNIEnv;

    fn read_str(env: &mut JNIEnv, input: JString) -> String {
        env.get_string(&input)
            .map(|s| s.into())
            .unwrap_or_default()
    }

    fn return_str(env: &JNIEnv, value: String) -> jstring {
        env.new_string(value)
            .map(|s| s.into_raw())
            .unwrap_or(std::ptr::null_mut())
    }

    #[no_mangle]
    pub extern "system" fn Java_com_fluentflow_app_core_NativeBridge_nativeVersion<'a>(
        env: JNIEnv<'a>,
        _class: JClass<'a>,
    ) -> jstring {
        return_str(&env, env!("CARGO_PKG_VERSION").to_string())
    }

    #[no_mangle]
    pub extern "system" fn Java_com_fluentflow_app_core_NativeBridge_nativeProcessTranscript<'a>(
        mut env: JNIEnv<'a>,
        _class: JClass<'a>,
        raw_text: JString<'a>,
        style_id: JString<'a>,
        filler_level: JString<'a>,
        dictionary_json: JString<'a>,
        app_package: JString<'a>,
    ) -> jstring {
        let raw = read_str(&mut env, raw_text);
        let style = read_str(&mut env, style_id);
        let level = read_str(&mut env, filler_level);
        let dict = read_str(&mut env, dictionary_json);
        let pkg = read_str(&mut env, app_package);
        let out = process_json(&raw, &style, &level, &dict, &pkg);
        return_str(&env, out)
    }

    #[no_mangle]
    pub extern "system" fn Java_com_fluentflow_app_core_NativeBridge_nativeModelCatalog<'a>(
        env: JNIEnv<'a>,
        _class: JClass<'a>,
    ) -> jstring {
        return_str(&env, model_catalog_json())
    }

    #[no_mangle]
    pub extern "system" fn Java_com_fluentflow_app_core_NativeBridge_nativeBuildGemmaPrompt<'a>(
        mut env: JNIEnv<'a>,
        _class: JClass<'a>,
        style_id: JString<'a>,
        raw_text: JString<'a>,
        custom_terms_json: JString<'a>,
    ) -> jstring {
        let style = read_str(&mut env, style_id);
        let raw = read_str(&mut env, raw_text);
        let terms = read_str(&mut env, custom_terms_json);
        return_str(&env, gemma_prompt(&style, &raw, &terms))
    }

    #[no_mangle]
    pub extern "system" fn Java_com_fluentflow_app_core_NativeBridge_nativeAnalyzePcm16<'a>(
        env: JNIEnv<'a>,
        _class: JClass<'a>,
        samples: JShortArray<'a>,
        threshold_dbfs: jfloat,
    ) -> jstring {
        let len = env.get_array_length(&samples).unwrap_or(0) as usize;
        let mut buf = vec![0i16; len];
        if len > 0 {
            let _ = env.get_short_array_region(&samples, 0, &mut buf);
        }
        return_str(&env, analyze_audio_json(&buf, threshold_dbfs))
    }

    #[no_mangle]
    pub extern "system" fn Java_com_fluentflow_app_core_NativeBridge_nativeParseIntent<'a>(
        mut env: JNIEnv<'a>,
        _class: JClass<'a>,
        utterance: JString<'a>,
    ) -> jstring {
        let text = read_str(&mut env, utterance);
        return_str(&env, parse_intent_json(&text))
    }

    #[no_mangle]
    pub extern "system" fn Java_com_fluentflow_app_core_NativeBridge_nativeIsHallucination<'a>(
        mut env: JNIEnv<'a>,
        _class: JClass<'a>,
        text: JString<'a>,
        no_speech_prob: jfloat,
    ) -> jni::sys::jboolean {
        let raw = read_str(&mut env, text);
        if is_hallucination(&raw, no_speech_prob) {
            1
        } else {
            0
        }
    }

    #[no_mangle]
    pub extern "system" fn Java_com_fluentflow_app_core_NativeBridge_nativeApplyOfflineEdit<'a>(
        mut env: JNIEnv<'a>,
        _class: JClass<'a>,
        selected: JString<'a>,
        command: JString<'a>,
    ) -> jstring {
        let sel = read_str(&mut env, selected);
        let cmd = read_str(&mut env, command);
        return_str(&env, offline_edit(&sel, &cmd))
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::dictionary::DictionaryEntry;
    use crate::pipeline::process_transcript;

    #[test]
    fn cleans_fillers_stutters_and_self_corrections() {
        let dict = CustomDictionary::from_entries(vec![DictionaryEntry {
            spoken: "fluent flow".into(),
            replacement: "FluentFlow".into(),
            case_sensitive: false,
        }]);
        let res = process_transcript(
            "um so I I think we should meet at 3 wait no 4 pm to review fluent flow you know",
            WritingStyle::Clean,
            FillerLevel::Balanced,
            &dict,
        );
        assert_eq!(
            res.polished_text,
            "So I think we should meet at 4 pm to review FluentFlow."
        );
        assert!(res.fillers_removed >= 2);
        assert_eq!(res.stutters_removed, 1);
        assert_eq!(res.self_corrections, 1);
        assert_eq!(res.dictionary_hits, 1);
    }

    #[test]
    fn applies_spoken_commands_and_context_auto_style() {
        let dict = CustomDictionary::default();
        let res = process_transcript_with_context(
            "hey gonna send the report asap comma thanks",
            WritingStyle::Auto,
            FillerLevel::Balanced,
            &dict,
            "com.google.android.gm",
        );
        assert_eq!(res.style, "email");
        assert_eq!(res.detected_context, "Email");
        assert!(res.polished_text.starts_with("Hi,\n\n"));
        assert!(res.commands_applied >= 1);
    }

    #[test]
    fn formats_bullets_and_scratch_that() {
        let dict = CustomDictionary::default();
        let res = process_transcript(
            "ship the rust core. test the apk. rotate the ssh password.",
            WritingStyle::Bullets,
            FillerLevel::Balanced,
            &dict,
        );
        assert!(res.polished_text.starts_with("• Ship the rust core"));
        assert_eq!(res.polished_text.lines().count(), 3);

        let corr = process_transcript(
            "meet at the blue cafe scratch that meet at the office",
            WritingStyle::Clean,
            FillerLevel::Balanced,
            &dict,
        );
        assert!(corr.self_corrections >= 1);
        assert!(corr.polished_text.contains("Meet at the office."));
    }

    #[test]
    fn analyzes_silence_and_speech_pcm() {
        let silence = vec![0i16; 160];
        let m_sil = analyze_pcm16(&silence, -35.0);
        assert!(!m_sil.is_speech);
        assert_eq!(m_sil.level, 0.0);

        let loud = vec![12000i16; 160];
        let m_loud = analyze_pcm16(&loud, -35.0);
        assert!(m_loud.is_speech);
        assert!(m_loud.level > 0.7);
    }

    #[test]
    fn model_catalog_includes_download_urls() {
        let models = default_model_catalog();
        assert!(models.len() >= 4);
        assert!(models.iter().any(|m| !m.requires_token && !m.download_url.is_empty()));
    }

    #[test]
    fn code_mode_formats_flags_casing_and_termux_context() {
        let dict = CustomDictionary::from_entries(vec![DictionaryEntry {
            spoken: "insert sign off".into(),
            replacement: "Best regards,\n{{date}}".into(),
            case_sensitive: false,
        }]);
        let res = process_transcript_with_context(
            "git commit dash m snake case fix auth bug double dash amend",
            WritingStyle::Auto,
            FillerLevel::Balanced,
            &dict,
            "com.termux",
        );
        assert_eq!(res.style, "code");
        assert_eq!(res.detected_context, "Terminal");
        assert_eq!(res.polished_text, "git commit -m fix_auth_bug --amend");

        let camel = process_transcript(
            "const camel case user profile token",
            WritingStyle::Code,
            FillerLevel::Balanced,
            &dict,
        );
        assert_eq!(camel.polished_text, "const userProfileToken");

        let snippet = process_transcript(
            "insert sign off",
            WritingStyle::Code,
            FillerLevel::Balanced,
            &dict,
        );
        assert_eq!(snippet.polished_text, "Best regards,\n{{date}}");
        assert_eq!(snippet.dictionary_hits, 1);
    }

    #[test]
    fn intent_router_handles_offline_commands_chaining_and_fallback() {
        let chain = parse_intent_batch("hey flow turn off flashlight and set a timer for 5 minutes");
        assert!(chain.matched);
        assert_eq!(chain.actions.len(), 2);
        assert_eq!(chain.actions[0].action, "flashlight");
        assert_eq!(chain.actions[0].params.get("state").map(String::as_str), Some("off"));
        assert_eq!(chain.actions[1].action, "set_timer");
        assert_eq!(chain.actions[1].params.get("seconds").map(String::as_str), Some("300"));

        let alarm = parse_intent_batch("wake me up at 7:30 pm");
        assert!(alarm.matched);
        assert_eq!(alarm.actions[0].params.get("hour").map(String::as_str), Some("19"));
        assert_eq!(alarm.actions[0].params.get("minute").map(String::as_str), Some("30"));

        let mem = parse_intent_batch("remember my wifi code is 1234");
        assert!(mem.matched);
        assert_eq!(mem.actions[0].action, "memory_save");
        assert_eq!(mem.actions[0].params.get("key").map(String::as_str), Some("wifi code"));
        assert_eq!(mem.actions[0].params.get("value").map(String::as_str), Some("1234"));

        let call = parse_intent_batch("call mom");
        assert!(call.matched);
        assert!(call.actions[0].requires_confirm);

        let chat = parse_intent_batch("explain why my rust borrow checker is angry");
        assert!(!chat.matched);

        let yt = parse_intent_batch("open you too");
        assert!(yt.matched);
        assert_eq!(yt.actions[0].action, "open_app");
        assert_eq!(yt.actions[0].params.get("target").map(String::as_str), Some("YouTube"));

        let url = parse_intent_batch("open github.com");
        assert!(url.matched);
        assert_eq!(url.actions[0].action, "open_url");
        assert_eq!(url.actions[0].params.get("url").map(String::as_str), Some("https://github.com"));

        let bat = parse_intent_batch("what's my battery");
        assert!(bat.matched);
        assert_eq!(bat.actions[0].action, "battery_status");
    }

    #[test]
    fn filters_whisper_hallucinations_and_subtitle_credits() {
        // Exact subtitle credits dropped even without no_speech_prob
        assert!(is_whisper_hallucination("Subtitles by the Amara.org community", None));
        assert!(is_whisper_hallucination("Untertitel im Auftrag des ZDF, 2021", None));
        assert!(is_whisper_hallucination("Субтитры сделал DimaTorzok", None));
        // Mentioning subtitles in normal speech stays intact
        assert!(!is_whisper_hallucination("Can you turn on the subtitles by the menu?", None));
        // Stock phrases require no_speech_prob >= 0.1
        assert!(!is_whisper_hallucination("Thank you", None));
        assert!(!is_whisper_hallucination("Thank you", Some(0.02)));
        assert!(is_whisper_hallucination("Thank you", Some(0.45)));
        assert!(is_whisper_hallucination("Thank you for watching.", Some(0.15)));
    }

    #[test]
    fn multilingual_self_corrections_and_offline_edit_mode() {
        let dict = CustomDictionary::default();
        let res = process_transcript(
            "meet on Thursday no actually Friday",
            WritingStyle::Clean,
            FillerLevel::Balanced,
            &dict,
        );
        assert_eq!(res.polished_text, "Meet on Friday.");

        assert_eq!(
            apply_edit_command("hello world", "make it uppercase").as_deref(),
            Some("HELLO WORLD")
        );
        assert_eq!(
            apply_edit_command("Ship core. Test APK.", "turn into bullets").as_deref(),
            Some("• Ship core\n• Test APK")
        );
        assert_eq!(
            apply_edit_command("line one\n  line two", "single line").as_deref(),
            Some("line one line two")
        );
        assert!(apply_edit_command("hello", "translate to klingon").is_none());
    }
}
