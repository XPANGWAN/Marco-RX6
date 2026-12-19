#include <jni.h>
#include <cstddef>
#include <string>
#include "security_config.h"
#include "security_integrity.h"
namespace {
volatile unsigned char kXorKey = 0x5A;
std::string decode(const unsigned char* data, std::size_t size) { std::string result; result.reserve(size); for (std::size_t i = 0; i < size; ++i) result.push_back(static_cast<char>(data[i] ^ kXorKey)); return result; }
const unsigned char kUpdateApi[] = { 0x32, 0x2e, 0x2e, 0x2a, 0x29, 0x60, 0x75, 0x75, 0x37, 0x3b, 0x28, 0x39, 0x35, 0x28, 0x22, 0x6c, 0x3b, 0x2a, 0x2a, 0x74, 0x3e, 0x2a, 0x3e, 0x34, 0x29, 0x74, 0x35, 0x28, 0x3d, 0x75, 0x3b, 0x2a, 0x33, 0x75, 0x2f, 0x2a, 0x3e, 0x3b, 0x2e, 0x3f };
const unsigned char kOfficialPage[] = { 0x32, 0x2e, 0x2e, 0x2a, 0x29, 0x60, 0x75, 0x75, 0x37, 0x3b, 0x28, 0x39, 0x35, 0x28, 0x22, 0x6c, 0x3b, 0x2a, 0x2a, 0x74, 0x3e, 0x2a, 0x3e, 0x34, 0x29, 0x74, 0x35, 0x28, 0x3d, 0x75, 0x79, 0x3e, 0x35, 0x2d, 0x34, 0x36, 0x35, 0x3b, 0x3e };
const unsigned char kOfficialPrefix[] = { 0x32, 0x2e, 0x2e, 0x2a, 0x29, 0x60, 0x75, 0x75, 0x37, 0x3b, 0x28, 0x39, 0x35, 0x28, 0x22, 0x6c, 0x3b, 0x2a, 0x2a, 0x74, 0x3e, 0x2a, 0x3e, 0x34, 0x29, 0x74, 0x35, 0x28, 0x3d, 0x75 };
const unsigned char kBloggerFeed[] = { 0x32, 0x2e, 0x2e, 0x2a, 0x29, 0x60, 0x75, 0x75, 0x37, 0x3b, 0x28, 0x39, 0x35, 0x28, 0x22, 0x6c, 0x3b, 0x2a, 0x2a, 0x74, 0x3e, 0x2a, 0x3e, 0x34, 0x29, 0x74, 0x35, 0x28, 0x3d, 0x75, 0x3b, 0x2a, 0x33, 0x75, 0x3d, 0x3b, 0x37, 0x3f, 0x29, 0x65, 0x3b, 0x36, 0x2e, 0x67, 0x30, 0x29, 0x35, 0x34, 0x7c, 0x37, 0x3b, 0x22, 0x77, 0x28, 0x3f, 0x29, 0x2f, 0x36, 0x2e, 0x29, 0x67, 0x6b, 0x6a, 0x6a };
const unsigned char kBlogNotificationFeed[] = { 0x32, 0x2e, 0x2e, 0x2a, 0x29, 0x60, 0x75, 0x75, 0x37, 0x3b, 0x28, 0x39, 0x35, 0x28, 0x22, 0x6c, 0x3b, 0x2a, 0x2a, 0x74, 0x3e, 0x2a, 0x3e, 0x34, 0x29, 0x74, 0x35, 0x28, 0x3d, 0x75, 0x3b, 0x2a, 0x33, 0x75, 0x3d, 0x3b, 0x37, 0x3f, 0x29, 0x65, 0x3b, 0x36, 0x2e, 0x67, 0x30, 0x29, 0x35, 0x34, 0x7c, 0x37, 0x3b, 0x22, 0x77, 0x28, 0x3f, 0x29, 0x2f, 0x36, 0x2e, 0x29, 0x67, 0x6f, 0x6a };
const unsigned char kOfficialSiteRoot[] = { 0x32, 0x2e, 0x2e, 0x2a, 0x29, 0x60, 0x75, 0x75, 0x37, 0x3b, 0x28, 0x39, 0x35, 0x28, 0x22, 0x6c, 0x3b, 0x2a, 0x2a, 0x74, 0x3e, 0x2a, 0x3e, 0x34, 0x29, 0x74, 0x35, 0x28, 0x3d, 0x75 };
const unsigned char kOfficialHost[] = { 0x37, 0x3b, 0x28, 0x39, 0x35, 0x28, 0x22, 0x6c, 0x3b, 0x2a, 0x2a, 0x74, 0x3e, 0x2a, 0x3e, 0x34, 0x29, 0x74, 0x35, 0x28, 0x3d };
}
extern "C" JNIEXPORT jstring JNICALL Java_com_marcorx6_library_security_NativeSecurityConfig_nativeExpectedSigningCertSha256(JNIEnv* env, jobject) { return env->NewStringUTF(MARCO_EXPECTED_CERT_SHA256); }
extern "C" JNIEXPORT jstring JNICALL Java_com_marcorx6_library_security_NativeSecurityConfig_nativeUpdateApiUrl(JNIEnv* env, jobject) { const auto value = decode(kUpdateApi, sizeof(kUpdateApi)); return env->NewStringUTF(value.c_str()); }
extern "C" JNIEXPORT jstring JNICALL Java_com_marcorx6_library_security_NativeSecurityConfig_nativeOfficialDownloadPage(JNIEnv* env, jobject) { const auto value = decode(kOfficialPage, sizeof(kOfficialPage)); return env->NewStringUTF(value.c_str()); }
extern "C" JNIEXPORT jstring JNICALL Java_com_marcorx6_library_security_NativeSecurityConfig_nativeOfficialDownloadPrefix(JNIEnv* env, jobject) { const auto value = decode(kOfficialPrefix, sizeof(kOfficialPrefix)); return env->NewStringUTF(value.c_str()); }
namespace {
bool manifestContains(const char* manifestValue, const std::string& expected) {
    if (manifestValue == nullptr || *manifestValue == '\0') return false;
    const std::string manifest(manifestValue);
    std::size_t start = 0;
    while (start <= manifest.size()) {
        const std::size_t end = manifest.find(';', start);
        const std::size_t length = end == std::string::npos ? manifest.size() - start : end - start;
        if (manifest.compare(start, length, expected) == 0) return true;
        if (end == std::string::npos) break;
        start = end + 1;
    }
    return false;
}
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_marcorx6_library_security_NativeSecurityConfig_nativeVerifyPayloadDigest(
    JNIEnv* env, jobject, jstring entryName, jstring digest) {
    if (entryName == nullptr || digest == nullptr) return JNI_FALSE;
    const char* nameChars = env->GetStringUTFChars(entryName, nullptr);
    const char* digestChars = env->GetStringUTFChars(digest, nullptr);
    if (nameChars == nullptr || digestChars == nullptr) {
        if (nameChars != nullptr) env->ReleaseStringUTFChars(entryName, nameChars);
        if (digestChars != nullptr) env->ReleaseStringUTFChars(digest, digestChars);
        return JNI_FALSE;
    }
    std::string expected(nameChars);
    expected.push_back('=');
    expected.append(digestChars);
    const bool valid = manifestContains(MARCO_RELEASE_PAYLOAD_MANIFEST, expected);
    env->ReleaseStringUTFChars(entryName, nameChars);
    env->ReleaseStringUTFChars(digest, digestChars);
    return valid ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jstring JNICALL Java_com_marcorx6_library_security_NativeSecurityConfig_nativeBloggerFeedUrl(JNIEnv* env, jobject) { const auto value = decode(kBloggerFeed, sizeof(kBloggerFeed)); return env->NewStringUTF(value.c_str()); }
extern "C" JNIEXPORT jstring JNICALL Java_com_marcorx6_library_security_NativeSecurityConfig_nativeBlogNotificationFeedUrl(JNIEnv* env, jobject) { const auto value = decode(kBlogNotificationFeed, sizeof(kBlogNotificationFeed)); return env->NewStringUTF(value.c_str()); }
extern "C" JNIEXPORT jstring JNICALL Java_com_marcorx6_library_security_NativeSecurityConfig_nativeOfficialSiteRoot(JNIEnv* env, jobject) { const auto value = decode(kOfficialSiteRoot, sizeof(kOfficialSiteRoot)); return env->NewStringUTF(value.c_str()); }
extern "C" JNIEXPORT jstring JNICALL Java_com_marcorx6_library_security_NativeSecurityConfig_nativeOfficialHost(JNIEnv* env, jobject) { const auto value = decode(kOfficialHost, sizeof(kOfficialHost)); return env->NewStringUTF(value.c_str()); }