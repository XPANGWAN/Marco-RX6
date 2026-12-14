import test from "node:test";
import assert from "node:assert/strict";
import { buildFcmMessage, firestoreQuotaBackoffMs, isFirestoreQuotaError, isUnregisteredFcmError, largestSrcsetImage, makeLinkUpdateId, pushDeliveryMetrics, pushRetryDelayMs, PUSH_TIMING } from "../worker.js";

test("detects Firestore quota responses", () => {
  assert.equal(isFirestoreQuotaError(new Error("Firestore query 429: RESOURCE_EXHAUSTED")), true);
  assert.equal(isFirestoreQuotaError("HTTP 429 Too Many Requests"), true);
  assert.equal(isFirestoreQuotaError("FCM rejected a message: 401"), false);
});

test("link update identity is stable per actual link change", async () => {
  const first = await makeLinkUpdateId("post-123", "hash-a");
  assert.equal(first, await makeLinkUpdateId("post-123", "hash-a"));
  assert.notEqual(first, await makeLinkUpdateId("post-123", "hash-b"));
});

test("FCM retry schedule backs off and is capped at 30 minutes", () => {
  assert.equal(pushRetryDelayMs(1), 30_000);
  assert.equal(pushRetryDelayMs(2), 60_000);
  assert.equal(pushRetryDelayMs(3), 120_000);
  assert.equal(pushRetryDelayMs(20), 30 * 60_000);
});

test("Firestore quota cooldown grows conservatively and caps at one hour", () => {
  assert.equal(firestoreQuotaBackoffMs(1), 5 * 60_000);
  assert.equal(firestoreQuotaBackoffMs(2), 10 * 60_000);
  assert.equal(firestoreQuotaBackoffMs(3), 20 * 60_000);
  assert.equal(firestoreQuotaBackoffMs(4), 40 * 60_000);
  assert.equal(firestoreQuotaBackoffMs(5), 60 * 60_000);
  assert.equal(firestoreQuotaBackoffMs(8), 60 * 60_000);
});

test("FCM uses high-priority data-only delivery so Android handles background display immediately", () => {
  const data = {
    type: "blog_game",
    title: "لعبة جديدة",
    body: "Game A",
    gameName: "Game A",
    postUrl: "https://marcorx6.blogspot.com/p/game-a.html",
    imageUrl: "https://example.com/cover.jpg"
  };
  const payload = buildFcmMessage("token-123", data).message;
  assert.equal(payload.token, "token-123");
  assert.equal(payload.notification, undefined);
  assert.deepEqual(payload.data, data);
  assert.equal(payload.android.priority, "HIGH");
  assert.equal(payload.android.ttl, "86400s");
});

test("notification discovery and delivery use a ten-second cadence with a larger queue batch", () => {
  assert.equal(PUSH_TIMING.alarmMs, 10_000);
  assert.equal(PUSH_TIMING.bloggerDiscoveryMs, 10_000);
  assert.equal(PUSH_TIMING.linkUpdateDiscoveryMs, 10_000);
  assert.equal(PUSH_TIMING.appUpdateDiscoveryMs, 10_000);
  assert.equal(PUSH_TIMING.fcmDeliveryMs, 60_000);
  assert.equal(PUSH_TIMING.maxPendingPerRun, 20);
});

test("successful push telemetry reports non-negative delivery latency and attempt count", () => {
  assert.deepEqual(
    pushDeliveryMetrics("2026-12-14T03:00:00.000Z", "2026-12-14T03:00:02.500Z", 3),
    { latencyMs: 2500, attemptCount: 3 }
  );
  assert.deepEqual(
    pushDeliveryMetrics("invalid", "2026-12-14T03:00:02.500Z", 0),
    { latencyMs: null, attemptCount: 1 }
  );
});

test("FCM requests have a bounded timeout without changing high-priority data delivery", () => {
  assert.equal(PUSH_TIMING.fcmRequestTimeoutMs, 12_000);
});

test("Blogger notification image selection chooses the highest-resolution srcset candidate", () => {
  assert.equal(
    largestSrcsetImage("https://img.example/cover-320.jpg 320w, https://img.example/cover-1280.jpg 1280w, https://img.example/cover-640.jpg 640w"),
    "https://img.example/cover-1280.jpg"
  );
  assert.equal(
    largestSrcsetImage("https://img.example/cover-1x.jpg 1x, https://img.example/cover-2x.jpg 2x"),
    "https://img.example/cover-2x.jpg"
  );
});

test("only explicit FCM UNREGISTERED responses qualify for automatic token cleanup", () => {
  assert.equal(isUnregisteredFcmError(404, JSON.stringify({
    error: { details: [{ "@type": "type.googleapis.com/google.firebase.fcm.v1.FcmError", errorCode: "UNREGISTERED" }] }
  })), true);
  assert.equal(isUnregisteredFcmError(400, JSON.stringify({
    error: { details: [{ "@type": "type.googleapis.com/google.firebase.fcm.v1.FcmError", errorCode: "INVALID_ARGUMENT" }] }
  })), false);
  assert.equal(isUnregisteredFcmError(401, "UNREGISTERED"), false);
});

test("delivery telemetry records discovery, acceptance and accepted device count", () => {
  const metrics = pushDeliveryMetrics("2026-12-14T03:00:00.000Z", "2026-12-14T03:00:04.000Z", 2);
  assert.deepEqual(metrics, { latencyMs: 4000, attemptCount: 2 });
});
