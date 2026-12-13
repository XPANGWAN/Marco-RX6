import test from "node:test";
import assert from "node:assert/strict";
import { firestoreQuotaBackoffMs, isFirestoreQuotaError, makeLinkUpdateId, pushRetryDelayMs } from "../worker.js";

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
