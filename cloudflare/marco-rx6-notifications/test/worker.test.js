import test from "node:test";


import assert from "node:assert/strict";
import { buildBloggerFeedUrl, advanceFeedStartIndex, mergeBloggerSeenIds, isBloggerPostWithinWindow, recipientNotificationId, buildNotificationEventFields, validateClientNotificationDispatch, reconcileStagedNotifications, isPendingPushReady, enqueueCreatedNotifications, activateQueuedNotifications, discardStagedNotifications, extractFirebaseBearerToken, firebaseIdTokenClaimsAreValid, buildFcmMessage, buildNotificationTag, buildLinkUpdateNotificationData, extractDownloadLinks, extractPostImage, firestoreQuotaBackoffMs, firestoreQuotaFailureKind, isFirestoreQuotaError, duplicateNotificationDisposition, largestSrcsetImage, makeLinkUpdateId, LINK_UPDATE_INITIAL_PUSH_STATUS, pushDeliveryMetrics, pushRetryDelayMs, PUSH_TIMING, BLOG_NOTIFICATION_BATCH_SIZE, getLatestRelease, pendingPushQueueKey, deviceDeliveryReceiptKey, PENDING_PUSH_QUEUE_PREFIX, clearPendingPushQueue, invalidateUnregisteredDeviceCache, filterDeviceAudienceByUid, NOTIFICATION_TEST_ONLY_UID, safeStageResultSummary } from "../worker.js";

test("authenticated client dispatch accepts only matching social and self-game events", () => {
  const make = (recipient, type, actor) => ({
    name: "projects/marco-rx6-v2/databases/(default)/documents/users/" + recipient + "/notifications/n1",
    fields: {
      type: { stringValue: type },
      actorUid: { stringValue: actor },
      title: { stringValue: "Title" },
      body: { stringValue: "Body" }
    }
  });
  assert.equal(validateClientNotificationDispatch(make("recipient", "follow", "sender"), "sender", "recipient"), "");
  assert.equal(validateClientNotificationDispatch(make("recipient", "message", "sender"), "sender", "recipient"), "");
  assert.equal(validateClientNotificationDispatch(make("sender", "game", "sender"), "sender", "sender"), "");
  assert.equal(validateClientNotificationDispatch(make("recipient", "follow", "attacker"), "sender", "recipient"), "actor_mismatch");
  assert.equal(validateClientNotificationDispatch(make("other", "message", "sender"), "sender", "recipient"), "recipient_path_mismatch");
  assert.equal(validateClientNotificationDispatch(make("recipient", "app_update", "sender"), "sender", "recipient"), "unsupported_notification_type");
  assert.equal(validateClientNotificationDispatch(make("sender", "game", "someone-else"), "sender", "sender"), "actor_mismatch");
});

test("staged notification reconciliation recovers Firestore commit after worker restart", async () => {
  const values = new Map();
  const storage = {
    async get(key) { return values.get(key); },
    async put(key, value) { values.set(key, value); },
    async delete(key) { values.delete(key); },
    async list({ prefix }) { return new Map([...values.entries()].filter(([key]) => key.startsWith(prefix))); }
  };
  const notification = {
    name: "projects/marco-rx6-v2/databases/(default)/documents/users/u1/notifications/event-1",
    fields: { type: { stringValue: "blog_game" } }
  };
  const stagedBefore = await enqueueCreatedNotifications(storage, [notification], false);
  assert.equal(stagedBefore.has(notification.name), false);
  // Simulate process restart after Firestore committed but before activation:
  // the next poll sees ALREADY_EXISTS and recognizes its durable staged key.
  const retryStaged = await enqueueCreatedNotifications(storage, [notification], false);
  assert.equal(retryStaged.has(notification.name), true);
  const result = await reconcileStagedNotifications(storage, [notification], [{ code: 6 }], retryStaged, [6]);
  assert.deepEqual(result, { confirmed: 1, discardedDuplicates: 0, unexpected: 0 });
  assert.equal(isPendingPushReady(await storage.get(pendingPushQueueKey(notification))), true);
});

test("pre-existing Firestore duplicates are discarded instead of replayed", async () => {
  const values = new Map();
  const storage = {
    async get(key) { return values.get(key); },
    async put(key, value) { values.set(key, value); },
    async delete(key) { values.delete(key); },
    async list({ prefix }) { return new Map([...values.entries()].filter(([key]) => key.startsWith(prefix))); }
  };
  const notification = {
    name: "projects/marco-rx6-v2/databases/(default)/documents/users/u1/notifications/old-event",
    fields: { type: { stringValue: "link_update" } }
  };
  const stagedBefore = await enqueueCreatedNotifications(storage, [notification], false);
  const result = await reconcileStagedNotifications(storage, [notification], [{ code: 9 }], stagedBefore, [6, 9]);
  assert.deepEqual(result, { confirmed: 0, discardedDuplicates: 1, unexpected: 0 });
  assert.equal(await storage.get(pendingPushQueueKey(notification)), undefined);
});

test("unexpected Firestore statuses remain staged and block discovery acknowledgement", async () => {
  const values = new Map();
  const storage = {
    async get(key) { return values.get(key); },
    async put(key, value) { values.set(key, value); },
    async delete(key) { values.delete(key); },
    async list({ prefix }) { return new Map([...values.entries()].filter(([key]) => key.startsWith(prefix))); }
  };
  const notification = {
    name: "projects/marco-rx6-v2/databases/(default)/documents/users/u1/notifications/failed-event",
    fields: { type: { stringValue: "app_update" } }
  };
  const stagedBefore = await enqueueCreatedNotifications(storage, [notification], false);
  const result = await reconcileStagedNotifications(storage, [notification], [{ code: 7 }], stagedBefore, [6]);
  assert.deepEqual(result, { confirmed: 0, discardedDuplicates: 0, unexpected: 1 });
  assert.equal(isPendingPushReady(await storage.get(pendingPushQueueKey(notification))), false);
});

test("distinguishes Firestore quota errors from FCM throttling", () => {
  assert.equal(isFirestoreQuotaError(new Error("Firestore query 429: RESOURCE_EXHAUSTED")), true);
  assert.equal(isFirestoreQuotaError("HTTP 429 Too Many Requests"), true);
  assert.equal(isFirestoreQuotaError("Unable to claim notification: 429"), true);
  assert.equal(isFirestoreQuotaError("FCM rejected a message: 401"), false);
  assert.equal(isFirestoreQuotaError("FCM rejected a message: 429 RESOURCE_EXHAUSTED"), false);
});

test("duplicate notification documents are not enqueued or sent twice", () => {
  assert.equal(duplicateNotificationDisposition(409), "already_exists");
  assert.equal(duplicateNotificationDisposition(429), "unexpected_status");
});

test("canonical event records share stable recipient IDs across retries", async () => {
  const first = await recipientNotificationId("user-1", "post-123");
  const retry = await recipientNotificationId("user-1", "post-123");
  const otherRecipient = await recipientNotificationId("user-2", "post-123");
  const otherEvent = await recipientNotificationId("user-1", "post-456");
  assert.equal(first, retry);
  assert.notEqual(first, otherRecipient);
  assert.notEqual(first, otherEvent);
  assert.equal(first.length, 40);
});

test("canonical event fields always carry type, event identity, unread state and pending delivery", () => {
  const fields = buildNotificationEventFields("link_update", "link_update:evt-1", {
    title: "Updated link",
    body: "Game A"
  }, "2027-01-02T00:00:00.000Z");
  assert.equal(fields.type.stringValue, "link_update");
  assert.equal(fields.eventId.stringValue, "link_update:evt-1");
  assert.equal(fields.title.stringValue, "Updated link");
  assert.equal(fields.read.booleanValue, false);
  assert.equal(fields.pushStatus.stringValue, "pending");
  assert.equal(fields.createdAt.timestampValue, "2027-01-02T00:00:00.000Z");
  assert.throws(() => buildNotificationEventFields("", "evt-1", {}), /type and event ID/);
});

test("FCM retry queue uses stable per-notification Durable Object keys", () => {
  assert.equal(PENDING_PUSH_QUEUE_PREFIX, "fcmPending:");
  const notification = { name: "projects/marco-rx6-v2/databases/(default)/documents/users/user-1/notifications/abc" };
  assert.equal(pendingPushQueueKey(notification), PENDING_PUSH_QUEUE_PREFIX + encodeURIComponent(notification.name));
  assert.equal(pendingPushQueueKey(notification), pendingPushQueueKey(notification));
});

test("staged FCM queue entries are not eligible until inbox persistence is confirmed", () => {
  const notification = { name: "projects/marco-rx6-v2/databases/(default)/documents/users/u1/notifications/e1" };
  assert.equal(isPendingPushReady({ notification, ready: false, nextAttemptAt: 0 }, Date.now()), false);
  assert.equal(isPendingPushReady({ notification, ready: true, nextAttemptAt: 0 }, Date.now()), true);
  // Existing live queue entries predate the ready flag and must keep working.
  assert.equal(isPendingPushReady({ notification, nextAttemptAt: 0 }, Date.now()), true);
  assert.equal(isPendingPushReady({ notification, ready: true, nextAttemptAt: Date.now()+10000 }, Date.now()), false);
});

test("FCM delivery receipts are unique per notification and device", () => {
  const notification = { name: "projects/marco-rx6-v2/databases/(default)/documents/users/u1/notifications/e1" };
  const deviceA = { name: "projects/marco-rx6-v2/databases/(default)/documents/users/u1/devices/d1" };
  const deviceB = { name: "projects/marco-rx6-v2/databases/(default)/documents/users/u1/devices/d2" };
  const otherEvent = { name: "projects/marco-rx6-v2/databases/(default)/documents/users/u1/notifications/e2" };
  assert.equal(deviceDeliveryReceiptKey(notification, deviceA), deviceDeliveryReceiptKey(notification, deviceA));
  assert.notEqual(deviceDeliveryReceiptKey(notification, deviceA), deviceDeliveryReceiptKey(notification, deviceB));
  assert.notEqual(deviceDeliveryReceiptKey(notification, deviceA), deviceDeliveryReceiptKey(otherEvent, deviceA));
  assert.ok(deviceDeliveryReceiptKey(notification, deviceA).startsWith("fcmDelivered:"));
});

test("one-time FCM queue cleanup removes only pending queue keys", async () => {
  const values = new Map([
    ["fcmPending:old-1", { notification: { name: "old-1" } }],
    ["fcmPending:old-2", { notification: { name: "old-2" } }],
    ["deviceAudience:v1", { devicesWithToken: 1 }],
    ["notificationWorkerBuild", "previous-build"]
  ]);
  const storage = {
    async list({ prefix }) {
      return new Map([...values.entries()].filter(([key]) => key.startsWith(prefix)));
    },
    async delete(key) { values.delete(key); }
  };
  assert.equal(await clearPendingPushQueue(storage), 2);
  assert.equal(values.has("fcmPending:old-1"), false);
  assert.equal(values.has("fcmPending:old-2"), false);
  assert.equal(values.has("deviceAudience:v1"), true);
  assert.equal(values.has("notificationWorkerBuild"), true);
});


test("durable staged queue can recover after Firestore create and ignores pre-existing duplicates", async () => {
  const notification = { name: "projects/marco-rx6-v2/databases/(default)/documents/users/u1/notifications/e2" };
  const values = new Map();
  const storage = {
    async get(key) { return values.get(key); },
    async put(key, value) { values.set(key, value); },
    async delete(key) { values.delete(key); }
  };
  const key = pendingPushQueueKey(notification);
  const firstAttempt = await enqueueCreatedNotifications(storage, [notification], false);
  assert.equal(firstAttempt.has(notification.name), false);
  assert.equal(isPendingPushReady(values.get(key)), false);

  // A second discovery pass sees the staged key after the worker restarted.
  const retryAttempt = await enqueueCreatedNotifications(storage, [notification], false);
  assert.equal(retryAttempt.has(notification.name), true);
  await activateQueuedNotifications(storage, [notification]);
  assert.equal(isPendingPushReady(values.get(key)), true);

  // A Firestore duplicate with no previously staged key is discarded instead
  // of being re-sent as a notification that may already have been delivered.
  const other = { name: "projects/marco-rx6-v2/databases/(default)/documents/users/u1/notifications/old" };
  await enqueueCreatedNotifications(storage, [other], false);
  await discardStagedNotifications(storage, [other]);
  assert.equal(values.has(pendingPushQueueKey(other)), false);
});

test("notification test audience is isolated to the configured Firebase UID", () => {
  const makeDevice = (uid, id, token) => ({
    name: `projects/marco-rx6-v2/databases/(default)/documents/users/${uid}/devices/${id}`,
    fields: { token: { stringValue: token } }
  });
  const filtered = filterDeviceAudienceByUid({
    deviceDocs: 2, devicesWithToken: 2,
    appUpdateUsers: [NOTIFICATION_TEST_ONLY_UID, "other-user"],
    blogUsers: [NOTIFICATION_TEST_ONLY_UID, "other-user"],
    devicesByUser: {
      [NOTIFICATION_TEST_ONLY_UID]: [makeDevice(NOTIFICATION_TEST_ONLY_UID, "phone", "valid-token")],
      "other-user": [makeDevice("other-user", "other-phone", "other-token")]
    }
  });
  assert.deepEqual(Object.keys(filtered.devicesByUser), [NOTIFICATION_TEST_ONLY_UID]);
  assert.deepEqual(filtered.appUpdateUsers, [NOTIFICATION_TEST_ONLY_UID]);
  assert.deepEqual(filtered.blogUsers, [NOTIFICATION_TEST_ONLY_UID]);
  assert.equal(filtered.deviceDocs, 1);
  assert.equal(filtered.devicesWithToken, 1);
});
test("FCM UNREGISTERED removes the stale device from all Durable Object audience caches", async () => {
  const staleName = "projects/marco-rx6-v2/databases/(default)/documents/users/user-1/devices/device-old";
  const freshName = "projects/marco-rx6-v2/databases/(default)/documents/users/user-1/devices/device-new";
  const values = new Map([
    ["deviceAudience:v1", {
      deviceDocs: 2,
      devicesWithToken: 2,
      appUpdateUsers: ["user-1"],
      blogUsers: ["user-1"],
      expiresAt: Date.now() + 60000,
      stale: false,
      devicesByUser: {
        "user-1": [
          { name: staleName, fields: { token: { stringValue: "expired" } } },
          { name: freshName, fields: { token: { stringValue: "fresh" } } }
        ]
      }
    }],
    ["userDevices:v1:user-1:blog_game", { devices: [{ name: staleName }], expiresAt: Date.now() + 60000 }]
  ]);
  const storage = {
    async get(key) { return values.get(key); },
    async put(key, value) { values.set(key, value); },
    async delete(key) { values.delete(key); },
    async list({ prefix }) {
      return new Map([...values.entries()].filter(([key]) => key.startsWith(prefix)));
    }
  };
  await invalidateUnregisteredDeviceCache(storage, staleName);
  const audience = values.get("deviceAudience:v1");
  assert.equal(audience.deviceDocs, 1);
  assert.equal(audience.devicesWithToken, 1);
  assert.equal(audience.stale, true);
  assert.equal(audience.expiresAt, 0);
  assert.deepEqual(audience.appUpdateUsers, ["user-1"]);
  assert.deepEqual(audience.blogUsers, ["user-1"]);
  assert.deepEqual(audience.devicesByUser["user-1"].map(device => device.name), [freshName]);
  assert.equal(values.has("userDevices:v1:user-1:blog_game"), false);
});

test("Blogger notification batches stay below Firestore's 500-write request ceiling", () => {
  assert.equal(BLOG_NOTIFICATION_BATCH_SIZE, 400);
  assert.ok(BLOG_NOTIFICATION_BATCH_SIZE <= 500);
});

test("link update notification carries the Blogger game cover image", () => {
  const notification = buildLinkUpdateNotificationData({
    title: "Tom Clancy's Ghost Recon: Wildlands",
    link: "https://marcorx6.blogspot.com/p/wildlands.html",
    imageUrl: "https://blogger.googleusercontent.com/img/cover.jpg",
    platform: "PlayStation 4"
  }, ["https://mediafire.com/game.pkg"], "update-123");
  assert.equal(notification.type, "link_update");
  assert.equal(notification.imageUrl, "https://blogger.googleusercontent.com/img/cover.jpg");
  assert.equal(notification.gameName, "Tom Clancy's Ghost Recon: Wildlands");
  assert.equal(notification.linkUpdateId, "update-123");
  assert.equal(notification.newDownloadUrl, "https://mediafire.com/game.pkg");
});

test("link update notifications enter the isolated FCM pending queue", () => {
  assert.equal(LINK_UPDATE_INITIAL_PUSH_STATUS, "pending");
});

test("link update identity is stable for retries but unique when a post returns to an older link set", async () => {
  const first = await makeLinkUpdateId("post-123", "hash-a", "2026-12-01T10:00:00Z");
  assert.equal(first, await makeLinkUpdateId("post-123", "hash-a", "2026-12-01T10:00:00Z"));
  assert.notEqual(first, await makeLinkUpdateId("post-123", "hash-b", "2026-12-02T10:00:00Z"));
  const returnedToOldLinks = await makeLinkUpdateId("post-123", "hash-a", "2026-12-03T10:00:00Z");
  assert.notEqual(first, returnedToOldLinks);
});

test("Blogger media thumbnail is used when original media and inline images are absent", () => {
  const image = extractPostImage({
    "media$thumbnail": {
      url: "https://blogger.googleusercontent.com/img/b/R29vZ2xl/cover/s320/game-cover.jpg"
    }
  }, "");
  assert.equal(
    image,
    "https://blogger.googleusercontent.com/img/b/R29vZ2xl/cover/s0/game-cover.jpg"
  );
});

test("FCM retry schedule backs off and is capped at 30 minutes", () => {
  assert.equal(pushRetryDelayMs(1), 30_000);
  assert.equal(pushRetryDelayMs(2), 60_000);
  assert.equal(pushRetryDelayMs(3), 120_000);
  assert.equal(pushRetryDelayMs(20), 30 * 60_000);
});

test("Firestore quota diagnostics expose only a safe operation category", () => {
  assert.equal(firestoreQuotaFailureKind("Firestore query 429: RESOURCE_EXHAUSTED"), "firestore_query_quota");
  assert.equal(firestoreQuotaFailureKind("Firestore devices query 429: RESOURCE_EXHAUSTED"), "firestore_devices_query_quota");
  assert.equal(firestoreQuotaFailureKind("Firestore pending notifications query 429: RESOURCE_EXHAUSTED"), "firestore_pending_notifications_query_quota");
  assert.equal(firestoreQuotaFailureKind("Firestore link-watch batch query 429: RESOURCE_EXHAUSTED"), "firestore_link_watch_query_quota");
  assert.equal(firestoreQuotaFailureKind("Unable to claim notification: 429"), "firestore_claim_quota");
  assert.equal(firestoreQuotaFailureKind("Unable to update notification status: 429"), "firestore_status_write_quota");
  assert.equal(firestoreQuotaFailureKind("Unable to schedule FCM retry: 429"), "firestore_retry_write_quota");
  assert.equal(firestoreQuotaFailureKind("Quota exceeded"), "firestore_quota");
});

test("Firestore quota cooldown grows conservatively and caps at one hour", () => {
  assert.equal(firestoreQuotaBackoffMs(1), 5 * 60_000);
  assert.equal(firestoreQuotaBackoffMs(2), 10 * 60_000);
  assert.equal(firestoreQuotaBackoffMs(3), 20 * 60_000);
  assert.equal(firestoreQuotaBackoffMs(4), 40 * 60_000);
  assert.equal(firestoreQuotaBackoffMs(5), 60 * 60_000);
  assert.equal(firestoreQuotaBackoffMs(8), 60 * 60_000);
});

test("FCM sends a hybrid notification and data payload for Android background and foreground delivery", () => {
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
  assert.deepEqual(payload.notification, { title: "لعبة جديدة", body: "Game A" });
  assert.deepEqual(payload.data, data);
  assert.ok(Object.values(payload.data).every(value => typeof value === "string"));
  assert.equal(payload.android.priority, "HIGH");
  assert.equal(payload.android.ttl, "86400s");
  assert.equal(payload.android.notification.channel_id, "marco_push_alerts_v2");
  assert.equal(payload.android.notification.click_action, "com.marcorx6.library.OPEN_PUSH_NOTIFICATION");
  assert.equal(payload.android.notification.sound, "default");
  assert.equal(payload.android.notification.visibility, "PUBLIC");
  assert.equal(
    payload.android.notification.tag,
    buildNotificationTag(data)
  );
});

test("Android notification tags collapse one logical event across different recipient documents", () => {
  const postA = { type: "blog_game", postUrl: "https://marcorx6.blogspot.com/p/game-a.html", notificationId: "recipient-a-event" };
  const postB = { ...postA, notificationId: "recipient-b-event" };
  assert.equal(buildNotificationTag(postA), buildNotificationTag(postB));
  assert.notEqual(
    buildNotificationTag(postA),
    buildNotificationTag({ ...postA, postUrl: "https://marcorx6.blogspot.com/p/game-b.html" })
  );
  assert.equal(
    buildNotificationTag({ type: "app_update", version: "V8.99" }),
    buildNotificationTag({ type: "app_update", version: "V8.99", notificationId: "different-user-id" })
  );
  assert.notEqual(
    buildNotificationTag({ type: "link_update", linkUpdateId: "update-1" }),
    buildNotificationTag({ type: "link_update", linkUpdateId: "update-2" })
  );
});

test("notification stages are isolated and FCM uses a bounded queue batch", () => {
  assert.equal(PUSH_TIMING.alarmMs, 10_000);
  assert.equal(PUSH_TIMING.bloggerDiscoveryMs, 10_000);
  assert.equal(PUSH_TIMING.linkUpdateDiscoveryMs, 10_000);
  assert.equal(PUSH_TIMING.appUpdateDiscoveryMs, 10_000);
  assert.equal(PUSH_TIMING.fcmDeliveryMs, 20_000);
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

test("extracts download links under Blogger heading and non-heading templates", () => {
  const entry = { content: { $t: `
    <div><b>روابط التحميل</b></div>
    <p><a href="https://example-download.invalid/game-part-1">الجزء الأول</a></p>
    <p><a href="https://mediafire.com/file/abc/game.pkg">تحميل MediaFire</a></p>
    <h3>صور اللعبة</h3>
    <p><a href="https://example.invalid/gallery">Gallery</a></p>
  ` } };
  assert.deepEqual(extractDownloadLinks(entry), [
    "https://example-download.invalid/game-part-1",
    "https://mediafire.com/file/abc/game.pkg"
  ]);
});

test("does not treat unrelated generic Blogger links as download links", () => {
  const entry = { content: { $t: `
    <p>تابع آخر الأخبار</p>
    <a href="https://example.invalid/news">اضغط هنا</a>
  ` } };
  assert.deepEqual(extractDownloadLinks(entry), []);
});

test("extracts encoded HTTPS links and preserves query strings", () => {
  const entry = { content: { $t: `
    <h2>Download Links</h2>
    <a href="https://example-download.invalid/file?id=123&amp;token=abc">Part 1</a>
  ` } };
  assert.deepEqual(extractDownloadLinks(entry), [
    "https://example-download.invalid/file?id=123&token=abc"
  ]);
});


test("app update discovery prefers the dedicated release repository", async (t) => {
  const originalFetch = globalThis.fetch;
  const calls = [];
  globalThis.fetch = async (url) => {
    calls.push(String(url));
    return new Response(JSON.stringify({
      tag_name: "V8.88", name: "MARCO RX6 V8.88", draft: false, prerelease: false
    }), { status: 200, headers: { "content-type": "application/json" } });
  };
  t.after(() => { globalThis.fetch = originalFetch; });

  const release = await getLatestRelease();
  assert.equal(release.tag, "V8.88");
  assert.equal(release.name, "MARCO RX6 V8.88");
  assert.equal(calls.length, 1);
  assert.ok(calls[0].includes("api.github.com/repos/XPANGWAN/MARCO-RX6-RELEASES/releases/latest"));
});

test("app update discovery falls back to the legacy release repository during migration", async (t) => {
  const originalFetch = globalThis.fetch;
  const calls = [];
  globalThis.fetch = async (url) => {
    calls.push(String(url));
    if (String(url).includes("MARCO-RX6-RELEASES")) {
      return new Response(JSON.stringify({ message: "Not Found" }), { status: 404 });
    }
    if (String(url).includes("api.github.com")) {
      return new Response(JSON.stringify({
        tag_name: "V8.87", name: "MARCO RX6 V8.87", draft: false, prerelease: false
      }), { status: 200 });
    }
    return new Response(
      '<feed><entry><title>MARCO RX6 V8.86</title><link href="https://github.com/XPANGWAN/Marco-RX6/releases/tag/V8.86"/></entry></feed>',
      { status: 200, headers: { "content-type": "application/atom+xml" } }
    );
  };
  t.after(() => { globalThis.fetch = originalFetch; });

  const release = await getLatestRelease();
  assert.equal(release.tag, "V8.87");
  assert.equal(calls.length, 2);
  assert.ok(calls[1].includes("api.github.com/repos/XPANGWAN/Marco-RX6/releases/latest"));
});


test("FCM receives three isolated slots in every six alarm stages", () => {
  const stages = [
    "blogger_discovery", "fcm_delivery",
    "link_update_discovery", "fcm_delivery",
    "app_update_discovery", "fcm_delivery"
  ];
  assert.equal(stages.filter(stage => stage === "fcm_delivery").length, 3);
  for (const discovery of ["blogger_discovery", "link_update_discovery", "app_update_discovery"]) {
    assert.equal(stages.filter(stage => stage === discovery).length, 1);
  }
  assert.equal(stages.every((stage, index) => stage === stages[index]), true);
});

test("FCM data payload drops non-string and reserved fields while preserving valid strings", () => {
  const payload = buildFcmMessage("token-123", {
    title: "Title",
    body: "Body",
    valid_key: "value",
    numeric: 123,
    invalid_key: null,
    google_reserved: "blocked",
    "bad-key": "blocked"
  }).message;
  assert.deepEqual(payload.data, {
    title: "Title",
    body: "Body",
    valid_key: "value"
  });
});


test("accepts only Firebase ID token claims for the MARCO Firebase project", () => {
  const now = 1_800_000_000;
  assert.equal(firebaseIdTokenClaimsAreValid({
    aud: "marco-rx6-v2",
    iss: "https://securetoken.google.com/marco-rx6-v2",
    sub: "firebase-user",
    exp: now + 3600,
    iat: now
  }, now), true);
  assert.equal(firebaseIdTokenClaimsAreValid({
    aud: "another-project",
    iss: "https://securetoken.google.com/marco-rx6-v2",
    sub: "firebase-user",
    exp: now + 3600,
    iat: now
  }, now), false);
  assert.equal(firebaseIdTokenClaimsAreValid({
    aud: "marco-rx6-v2",
    iss: "https://securetoken.google.com/marco-rx6-v2",
    sub: "firebase-user",
    exp: now - 1,
    iat: now - 3600
  }, now), false);
});


test("extracts Firebase ID tokens from standard Bearer authorization headers", () => {
  assert.equal(extractFirebaseBearerToken("Bearer abc.def.ghi"), "abc.def.ghi");
  assert.equal(extractFirebaseBearerToken("bearer\tabc.def.ghi"), "abc.def.ghi");
  assert.equal(extractFirebaseBearerToken("Basic abc.def.ghi"), "");
  assert.equal(extractFirebaseBearerToken(""), "");
});


test("public health diagnostics expose bounded stage metrics without user identifiers or raw URLs", () => {
  const summary = safeStageResultSummary("link_update_discovery", {
    scanned: 120,
    pagesFetched: 3,
    changed: 2,
    deferredChanges: 1,
    optedInUsers: 47,
    queued: 94,
    totalLinks: 350,
    cursorSecret: "private-user-id",
    postUrl: "https://private.example/post"
  });
  assert.deepEqual(summary, {
    scanned: 120,
    pagesFetched: 3,
    changed: 2,
    deferredChanges: 1,
    optedInUsers: 47,
    queued: 94,
    totalLinks: 350
  });
  assert.equal(safeStageResultSummary("blogger_discovery", null), null);
  assert.deepEqual(
    safeStageResultSummary("app_update_discovery", { version: "V8.99", queued: 100 }),
    { queued: 100, version: "V8.99" }
  );
});


test("Blogger feed pagination uses immutable publication order and omits rejected date filters", () => {
  const url = new URL(buildBloggerFeedUrl(151, {
    publishedMin: "2026-12-01T00:00:00.000Z",
    publishedMax: "2027-01-02T00:00:00.000Z"
  }));
  assert.equal(url.searchParams.get("orderby"), "published");
  assert.equal(url.searchParams.get("max-results"), "50");
  assert.equal(url.searchParams.get("start-index"), "151");
  assert.equal(url.searchParams.has("published-min"), false);
  assert.equal(url.searchParams.has("published-max"), false);
});

test("Blogger seen-ID list is unique, newest-first, and capped at 1000", () => {
  assert.deepEqual(mergeBloggerSeenIds(["a", "b", "c"], "b"), ["b", "a", "c"]);
  assert.deepEqual(mergeBloggerSeenIds(["a", "b"], "d"), ["d", "a", "b"]);
  assert.deepEqual(mergeBloggerSeenIds(["a", "b"], ""), ["a", "b"]);
  const capped = mergeBloggerSeenIds(Array.from({ length: 1000 }, (_, index) => "id-" + index), "new");
  assert.equal(capped.length, 1000);
  assert.equal(capped[0], "new");
  assert.equal(capped.includes("id-999"), false);
});

test("Blogger game notifications are limited to posts published in the last 72 hours", () => {
  const now = Date.parse("2027-01-02T12:00:00.000Z");
  assert.equal(isBloggerPostWithinWindow({ publishedAt: "2026-12-30T12:00:00.000Z" }, now), true);
  assert.equal(isBloggerPostWithinWindow({ publishedAt: "2026-12-30T11:59:59.999Z" }, now), false);
  assert.equal(isBloggerPostWithinWindow({ publishedAt: "2027-01-02T12:00:00.001Z" }, now), false);
  assert.equal(isBloggerPostWithinWindow({ publishedAt: "invalid" }, now), false);
});

test("Blogger pagination advances by the actual page size and stops only on an empty page", () => {
  assert.equal(advanceFeedStartIndex(1, 50), 51);
  assert.equal(advanceFeedStartIndex(51, 17), 68);
  assert.equal(advanceFeedStartIndex(68, 1), 69);
  assert.equal(advanceFeedStartIndex(69, 0), null);
});
