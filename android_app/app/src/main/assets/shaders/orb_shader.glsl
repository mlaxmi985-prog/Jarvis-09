// === VERTEX ===
#version 300 es
layout(location = 0) in vec2 aPosition;
out vec2 vUv;

void main() {
    vUv = aPosition;
    gl_Position = vec4(aPosition, 0.0, 1.0);
}

// === FRAGMENT ===
#version 300 es
precision highp float;

in vec2 vUv;
out vec4 fragColor;

uniform float uTime;
uniform vec2 uResolution;
uniform float uAudioAmp;
uniform float uState; // 0=idle, 1=listening, 2=speaking, 3=thinking
uniform vec3 uMoodColor; // dynamic EmotionEngine mood tint
uniform float uDayFactor; // 0=night deep sapphire, 0.5=daylight crisp cyan, 1=golden sunset
uniform float uThreatAlert; // 1.0 triggers Crimson Iron-Shield alert pulse
uniform float uLowPower; // 1.0 activates lightweight Thermal/Battery Guard mode

float ringGlow(float dist, float radius, float thickness, float sharpness) {
    float d = abs(dist - radius);
    return pow(clamp(thickness / (d + 0.0008), 0.0, 1.0), sharpness);
}

void main() {
    vec2 uv = vUv;
    float aspect = uResolution.x / max(uResolution.y, 1.0);
    uv.x *= aspect;

    float r = length(uv);
    float angle = atan(uv.y, uv.x);

    vec3 col = mix(vec3(0.012, 0.020, 0.044), vec3(0.022, 0.030, 0.056), clamp(uDayFactor, 0.0, 1.0));

    vec3 cyan = max(uMoodColor, vec3(0.0, 0.05, 0.05));
    if (uThreatAlert > 0.5) {
        float strobe = 0.6 + 0.4 * sin(uTime * 11.0);
        cyan = mix(vec3(0.95, 0.06, 0.20), vec3(1.0, 0.28, 0.08), strobe);
    }

    vec3 electricBlue = (uThreatAlert > 0.5)
        ? vec3(1.0, 0.14, 0.22)
        : mix(vec3(0.11, 0.48, 1.0), cyan, 0.35);
    vec3 ambientTint = mix(cyan, vec3(1.0, 0.72, 0.25), smoothstep(0.68, 1.0, uDayFactor) * 0.28);
    vec3 energyAccent = mix(ambientTint, vec3(0.85, 0.98, 1.0), clamp(uAudioAmp * 0.65, 0.0, 0.7));
    if (uState > 1.5 && uState < 2.5 && uThreatAlert <= 0.5) {
        energyAccent = mix(electricBlue, cyan, 0.65 + 0.35 * sin(uTime * 8.0));
    } else if (uState > 2.5 && uThreatAlert <= 0.5) {
        energyAccent = mix(cyan, vec3(1.0, 0.52, 0.12), 0.35 + 0.25 * sin(uTime * 5.0));
    }

    float ampBoost = 0.08 * uAudioAmp;
    float breath = 0.015 * sin(uTime * (uLowPower > 0.5 ? 1.2 : 2.4));

    // Inner Reactor Core Bloom
    float coreRadius = 0.17 + breath + ampBoost * 0.9;
    float core = smoothstep(coreRadius + 0.04, 0.0, r);
    float innerHalo = exp(-r * (4.2 - 1.5 * uAudioAmp));
    col += energyAccent * innerHalo * (0.45 + 0.65 * uAudioAmp);
    col += vec3(0.82, 0.97, 1.0) * core * (uLowPower > 0.5 ? 0.35 : 0.55);

    if (uLowPower > 0.5) {
        // Lightweight GPU shader path during Battery/Thermal Guard
        col += energyAccent * ringGlow(r, 0.36 + ampBoost, 0.010, 1.5) * 0.95;
        col += vec3(0.06, 0.28, 0.55) * ringGlow(r, 0.60, 0.005, 1.6) * 0.5;
    } else {
        // Full 60 FPS Multi-Harmonic Holographic Arc Rings
        float wave1 = 0.014 * sin(angle * 8.0 - uTime * (2.5 + uState * 1.8)) * (0.3 + uAudioAmp * 2.8);
        float seg1 = 0.55 + 0.45 * sin(angle * 6.0 + uTime * 3.0);
        col += energyAccent * ringGlow(r, 0.34 + ampBoost + wave1, 0.012, 1.7) * seg1 * 1.3;

        float seg2 = step(0.15, fract((angle / 6.2831853) * 3.0 - uTime * 0.18));
        col += electricBlue * ringGlow(r, 0.49 + breath * 1.4, 0.008, 1.6) * (0.45 + 0.55 * seg2) * 1.1;

        float pulseSpeed = (uState > 0.5 || uThreatAlert > 0.5) ? 2.8 : 1.1;
        float pulseRadius = fract(uTime * 0.35 * pulseSpeed) * 0.62 + 0.16;
        float pulseFade = (1.0 - smoothstep(0.2, 0.78, pulseRadius));
        col += cyan * ringGlow(r, pulseRadius, 0.007, 1.8) * pulseFade * (0.28 + 0.8 * uAudioAmp);

        col += vec3(0.08, 0.38, 0.75) * ringGlow(r, 0.68, 0.005, 1.8) * 0.65;
    }

    float edgeMask = 1.0 - smoothstep(0.70, 0.95, r);
    col = mix(vec3(0.015, 0.024, 0.048), col, edgeMask);

    fragColor = vec4(col, 1.0);
}
