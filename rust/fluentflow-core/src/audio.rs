use serde::{Deserialize, Serialize};

/// Real-time audio energy and voice activity snapshot computed from PCM16 samples.
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct AudioFrameMetrics {
    /// Normalized RMS level in [0.0, 1.0].
    pub level: f32,
    /// Decibels relative to full scale (clamped to -60.0..=0.0).
    pub dbfs: f32,
    /// Whether this frame likely contains speech.
    pub is_speech: bool,
    /// Peak sample amplitude in [0.0, 1.0].
    pub peak: f32,
}

pub fn analyze_pcm16(samples: &[i16], threshold_dbfs: f32) -> AudioFrameMetrics {
    if samples.is_empty() {
        return AudioFrameMetrics {
            level: 0.0,
            dbfs: -60.0,
            is_speech: false,
            peak: 0.0,
        };
    }

    let mut sum_sq: f64 = 0.0;
    let mut peak: i32 = 0;

    for &s in samples {
        let abs = (s as i32).abs();
        if abs > peak {
            peak = abs;
        }
        let norm = (s as f64) / 32768.0;
        sum_sq += norm * norm;
    }

    let rms = (sum_sq / samples.len() as f64).sqrt();
    let dbfs = if rms > 1e-6 {
        (20.0 * rms.log10()).clamp(-60.0, 0.0) as f32
    } else {
        -60.0
    };

    // Perceptual mapping makes normal speech visually responsive on the Material You orb.
    let level = ((dbfs + 55.0) / 45.0).clamp(0.0, 1.0);
    let peak_norm = (peak as f32 / 32768.0).clamp(0.0, 1.0);

    AudioFrameMetrics {
        level,
        dbfs,
        is_speech: dbfs >= threshold_dbfs,
        peak: peak_norm,
    }
}
