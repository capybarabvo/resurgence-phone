#version 330

// ResurgencePhone lens: turns the raw world image into the phone picture.
uniform sampler2D InSampler;
uniform sampler2D DepthSampler;

layout(std140) uniform LensInfo {
    vec4 Look;   // x brightness lift, y filter, z portrait strength, w far plane
    vec4 Size;   // xy size in pixels, zw used part of the raw image
};

in vec2 texCoord;
out vec4 fragColor;

vec2 crop(vec2 uv) {
    return 0.5 + (uv - 0.5) * Size.zw;
}

// in this version of the game the depth is 1 near the eye and 0 far away
float dist(vec2 uv) {
    float z = texture(DepthSampler, crop(uv)).r;
    return 0.05 * Look.w / (0.05 + z * (Look.w - 0.05));
}

vec3 portrait(vec3 sharp) {
    float focus = 1.0e6;
    for (int i = -2; i <= 2; i++) {
        for (int j = -2; j <= 2; j++) {
            focus = min(focus, dist(vec2(0.5 + float(i) * 0.035, 0.5 + float(j) * 0.05)));
        }
    }
    float here = dist(texCoord);
    float blur = clamp((abs(here - focus) - 0.8) / (focus * 0.6 + 0.5), 0.0, 1.0);
    vec3 sum = sharp;
    float total = 1.0;
    for (int i = 1; i <= 28; i++) {
        float a = float(i) * 2.39996;
        float r = sqrt(float(i) / 28.0) * 0.022 * blur * Look.z;
        vec2 uv = texCoord + vec2(cos(a), sin(a) * Size.x / Size.y) * r;
        float there = dist(uv);
        // do not smear the subject over the background
        float w = there < focus + 0.8 && here > focus + 0.8 ? 0.05 : 1.0;
        sum += texture(InSampler, crop(uv)).rgb * w;
        total += w;
    }
    return sum / total;
}

void main() {
    vec3 c = texture(InSampler, crop(texCoord)).rgb;
    if (Look.z > 0.0) c = portrait(c);
    c = 1.0 - pow(1.0 - clamp(c, 0.0, 1.0), vec3(1.0 + Look.x));
    float l = dot(c, vec3(0.299, 0.587, 0.114));
    int f = int(Look.y + 0.5);
    if (f == 1) c = c * vec3(1.10, 1.0, 0.82) + vec3(0.03, 0.01, 0.0);
    else if (f == 2) c = c * vec3(0.86, 0.98, 1.14);
    else if (f == 3) c = vec3(smoothstep(0.02, 0.95, l));
    else if (f == 4) c = mix(vec3(0.02, 0.07, 0.10), vec3(0.45, 1.0, 0.96), l) * 0.75 + c * 0.25;
    fragColor = vec4(clamp(c, 0.0, 1.0), 1.0);
}
