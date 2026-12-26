#include <jni.h>
#include <android/log.h>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <dirent.h>
#include <fstream>
#include <mutex>
#include <sstream>
#include <string>

#define LOG_TAG "JarvisNativeCpp"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)

namespace {
std::mutex g_cpu_mutex;
uint64_t g_prev_idle = 0;
uint64_t g_prev_total = 0;

struct MemStats {
    long long totalMb = 0;
    long long availMb = 0;
};

MemStats readProcMemInfo() {
    MemStats stats;
    std::ifstream file("/proc/meminfo");
    std::string line;
    long long memTotalKb = 0;
    long long memAvailKb = 0;
    while (std::getline(file, line)) {
        if (line.rfind("MemTotal:", 0) == 0) {
            std::sscanf(line.c_str(), "MemTotal: %lld kB", &memTotalKb);
        } else if (line.rfind("MemAvailable:", 0) == 0) {
            std::sscanf(line.c_str(), "MemAvailable: %lld kB", &memAvailKb);
        }
        if (memTotalKb > 0 && memAvailKb > 0) break;
    }
    stats.totalMb = memTotalKb / 1024;
    stats.availMb = memAvailKb / 1024;
    return stats;
}

double readCpuUsagePercent() {
    std::lock_guard<std::mutex> lock(g_cpu_mutex);
    std::ifstream file("/proc/stat");
    std::string cpu;
    uint64_t user = 0, nice = 0, sys = 0, idle = 0, iowait = 0, irq = 0, softirq = 0, steal = 0;
    if (!(file >> cpu >> user >> nice >> sys >> idle >> iowait >> irq >> softirq >> steal)) {
        return 0.0;
    }
    uint64_t idleAll = idle + iowait;
    uint64_t nonIdle = user + nice + sys + irq + softirq + steal;
    uint64_t total = idleAll + nonIdle;

    uint64_t totalDiff = (total >= g_prev_total) ? (total - g_prev_total) : 0;
    uint64_t idleDiff = (idleAll >= g_prev_idle) ? (idleAll - g_prev_idle) : 0;
    g_prev_total = total;
    g_prev_idle = idleAll;

    if (totalDiff == 0) return 0.0;
    double pct = (100.0 * static_cast<double>(totalDiff - idleDiff)) / static_cast<double>(totalDiff);
    if (pct < 0.0) pct = 0.0;
    if (pct > 100.0) pct = 100.0;
    return pct;
}

int countProcessThreads() {
    int count = 0;
    DIR* dir = opendir("/proc/self/task");
    if (!dir) return 0;
    struct dirent* entry;
    while ((entry = readdir(dir)) != nullptr) {
        if (entry->d_name[0] != '.') count++;
    }
    closedir(dir);
    return count;
}

long long readUptimeSeconds() {
    std::ifstream file("/proc/uptime");
    double up = 0.0;
    if (file >> up) return static_cast<long long>(up);
    return 0;
}
}  // namespace

extern "C" {

JNIEXPORT jfloatArray JNICALL
Java_com_jarvis_mobile_nativecore_JarvisNativeEngine_nativeComputeAudioRmsDsp(
        JNIEnv* env,
        jobject /* thiz */,
        jshortArray pcmArray,
        jint length) {
    jfloatArray out = env->NewFloatArray(4);
    if (!out) return nullptr;

    float metrics[4] = {0.0f, 0.0f, 0.0f, 0.0f};
    if (!pcmArray || length <= 0) {
        env->SetFloatArrayRegion(out, 0, 4, metrics);
        return out;
    }

    jsize arrLen = env->GetArrayLength(pcmArray);
    int n = (length < arrLen) ? length : arrLen;
    if (n <= 0) {
        env->SetFloatArrayRegion(out, 0, 4, metrics);
        return out;
    }

    jshort* samples = env->GetShortArrayElements(pcmArray, nullptr);
    if (samples) {
        double sumSq = 0.0;
        double peak = 0.0;
        int zcr = 0;
        int16_t prev = samples[0];
        for (int i = 0; i < n; ++i) {
            double norm = static_cast<double>(samples[i]) / 32768.0;
            sumSq += norm * norm;
            double absVal = std::fabs(norm);
            if (absVal > peak) peak = absVal;
            if ((samples[i] >= 0 && prev < 0) || (samples[i] < 0 && prev >= 0)) {
                zcr++;
            }
            prev = samples[i];
        }
        env->ReleaseShortArrayElements(pcmArray, samples, JNI_ABORT);

        float rms = static_cast<float>(std::sqrt(sumSq / static_cast<double>(n)));
        float meter = rms * 380.0f;
        if (meter > 100.0f) meter = 100.0f;
        metrics[0] = (rms > 1.0f) ? 1.0f : rms;
        metrics[1] = static_cast<float>((peak > 1.0) ? 1.0 : peak);
        metrics[2] = static_cast<float>(zcr) / static_cast<float>(n);
        metrics[3] = meter;
    }

    env->SetFloatArrayRegion(out, 0, 4, metrics);
    return out;
}

JNIEXPORT jstring JNICALL
Java_com_jarvis_mobile_nativecore_JarvisNativeEngine_nativeReadSystemTelemetry(
        JNIEnv* env,
        jobject /* thiz */) {
    MemStats mem = readProcMemInfo();
    double cpuPct = readCpuUsagePercent();
    int threads = countProcessThreads();
    long long uptimeSec = readUptimeSeconds();

    std::ostringstream oss;
    oss << "{\"cpuPct\":" << static_cast<int>(std::round(cpuPct))
        << ",\"ramTotalMb\":" << mem.totalMb
        << ",\"ramAvailMb\":" << mem.availMb
        << ",\"threads\":" << threads
        << ",\"uptimeSec\":" << uptimeSec
        << ",\"nativeEngine\":\"C++17-NDK-Active\"}";

    return env->NewStringUTF(oss.str().c_str());
}

JNIEXPORT jstring JNICALL
Java_com_jarvis_mobile_nativecore_JarvisNativeEngine_nativeVerifyGgufModelHeader(
        JNIEnv* env,
        jobject /* thiz */,
        jstring modelPath) {
    if (!modelPath) {
        return env->NewStringUTF("{\"valid\":false,\"reason\":\"Null path\"}");
    }
    const char* cPath = env->GetStringUTFChars(modelPath, nullptr);
    std::string pathStr = cPath ? cPath : "";
    if (cPath) env->ReleaseStringUTFChars(modelPath, cPath);

    FILE* fp = std::fopen(pathStr.c_str(), "rb");
    if (!fp) {
        return env->NewStringUTF("{\"valid\":false,\"reason\":\"Cannot open model file\"}");
    }

    char magic[4] = {0, 0, 0, 0};
    uint32_t version = 0;
    uint64_t tensorCount = 0;
    uint64_t kvCount = 0;

    bool okRead = (std::fread(magic, 1, 4, fp) == 4) &&
                  (std::fread(&version, sizeof(uint32_t), 1, fp) == 1) &&
                  (std::fread(&tensorCount, sizeof(uint64_t), 1, fp) == 1) &&
                  (std::fread(&kvCount, sizeof(uint64_t), 1, fp) == 1);

    std::fseek(fp, 0, SEEK_END);
    long long fileSizeBytes = std::ftell(fp);
    std::fclose(fp);

    bool isGguf = okRead && magic[0] == 'G' && magic[1] == 'G' && magic[2] == 'U' && magic[3] == 'F';
    std::ostringstream oss;
    oss << "{\"valid\":" << (isGguf ? "true" : "false")
        << ",\"version\":" << version
        << ",\"tensors\":" << tensorCount
        << ",\"kvCount\":" << kvCount
        << ",\"sizeMb\":" << (fileSizeBytes / (1024LL * 1024LL))
        << "}";

    if (isGguf) {
        LOGI("Verified GGUF v%u (%llu tensors, %lld MB)",
             version,
             static_cast<unsigned long long>(tensorCount),
             fileSizeBytes / (1024LL * 1024LL));
    }
    return env->NewStringUTF(oss.str().c_str());
}

}  // extern "C"
