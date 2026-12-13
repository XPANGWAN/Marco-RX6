import test from "node:test";
import assert from "node:assert/strict";
import { isFirestoreQuotaError, makeLinkUpdateId } from "../worker.js";

test("detects Firestore HTTP 429 responses", () => {
  assert.equal(isFirestoreQuotaError(new Error("Firestore query 429: RESOURCE_EXHAUSTED")), true);
  assert.equal(isFirestoreQuotaError("HTTP 429 Too Many Requests"), true);
});

test("detects Firestore quota error codes without HTTP status", () => {
  assert.equal(isFirestoreQuotaError("RESOURCE_EXHAUSTED: quota exceeded"), true);
  assert.equal(isFirestoreQuotaError("Quota exceeded for quota metric"), true);
});

test("does not classify ordinary errors as quota errors", () => {
  assert.equal(isFirestoreQuotaError("FCM rejected a message: 401"), false);
  assert.equal(isFirestoreQuotaError("Blogger feed returned HTTP 503"), false);
});

test("link update IDs are stable for one change and differ for later changes", async () => {
  const first = await makeLinkUpdateId("post-123", "hash-a");
  const repeated = await makeLinkUpdateId("post-123", "hash-a");
  const later = await makeLinkUpdateId("post-123", "hash-b");
  assert.equal(first, repeated);
  assert.notEqual(first, later);
});
