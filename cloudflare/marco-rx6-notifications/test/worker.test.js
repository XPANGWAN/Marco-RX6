import test from "node:test";
import assert from "node:assert/strict";
import { buildFcmMessage, firestoreQuotaBackoffMs, isFirestoreQuotaError, makeLinkUpdateId, pushRetryDelayMs } from "../worker.js";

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

test("FCM messages use native Android notification display in background and retain routing data", () => {
  const payload = buildFcmMessage("token-123", {
    type: "blog_game",
    title: "لعبة جديدة",
    body: "Game A",
    gameName: "Game A",
    postUrl: "https://marcorx6.blogspot.com/p/game-a.html",
    imageUrl: "https://example.com/cover.jpg"
  }).message;
  assert.equal(payload.token, "token-123");
  assert.equal(payload.notification.title, "لعبة جديدة");
  assert.equal(payload.notification.body, "Game A");
  assert.equal(payload.notification.image, "https://example.com/cover.jpg");
  assert.equal(payload.android.priority, "HIGH");
  assert.equal(payload.android.notification.channel_id, "marco_social_updates");
  assert.equal(payload.android.notification.click_action, "com.marcorx6.library.OPEN_PUSH_NOTIFICATION");
  assert.equal(payload.data.postUrl, "https://marcorx6.blogspot.com/p/game-a.html");
});

test("FCM notification payload omits unsafe non-HTTPS images", () => {
  const payload = buildFcmMessage("token-123", {
    type: "app_update", title: "Update", body: "8.62", imageUrl: "http://example.com/cover.jpg"
  }).message;
  assert.equal(payload.notification.image, undefined);
  assert.equal(payload.data.type, "app_update");
});
