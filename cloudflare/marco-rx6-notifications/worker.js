/**
 * MARCO RX6 Push Service.
 * A 10-second Durable Object alarm discovers game, link and release events.
 * Hybrid FCM sends a notification payload for Android background display and
 * data fields for the app's foreground/custom notification handling.
 */
const FEED_URL = "https://marcorx6.blogspot.com/feeds/posts/default?alt=json&max-results=50";
const FEED_PAGE_SIZE = 50;
const MAX_FEED_PAGES_PER_RUN = 4;
const MAX_PENDING_PER_RUN = 20;
const MAX_LINK_UPDATES_PER_RUN = 5;
// All new notifications start pending in Firestore and are copied into the
// Durable Object queue for bounded FCM delivery without a collection-group scan.
export const LINK_UPDATE_INITIAL_PUSH_STATUS = "pending";
const WORKER_BUILD_ID = "v8-109-blogger-remove-rejected-date-filters-2027-01-02";
const CLEAR_PENDING_QUEUE_BUILD_ID = "v8-100-manual-pending-queue-clear-2027-01-02";
const MAX_PUSH_ATTEMPTS = 12;
export const PUSH_TIMING = Object.freeze({
  alarmMs: 10_000,
  bloggerDiscoveryMs: 10_000,
  linkUpdateDiscoveryMs: 10_000,
  appUpdateDiscoveryMs: 10_000,
  fcmDeliveryMs: 20_000,
  fcmRequestTimeoutMs: 12_000,
  maxPendingPerRun: 20
});

/**
 * Hybrid FCM delivery:
 * - In background/killed state, Google Play services displays the notification
 *   payload directly, without relying on the app process being started.
 * - In foreground, FirebaseMessagingService receives the data payload and the
 *   app keeps its localized/custom notification behavior.
 */
export function buildNotificationTag(data) {
  const type = String(data?.type || "notification");
  let identity = "";
  if (type === "blog_game" || type === "game") {
    identity = String(data?.postUrl || "").trim().replace(/\/$/, "").toLowerCase();
    if (!identity) identity = [
      String(data?.platform || "").trim().toLowerCase(),
      String(data?.gameName || "").trim().replace(/\s+/g, " ").toLowerCase()
    ].join(":");
  } else if (type === "link_update") {
    identity = String(data?.linkUpdateId || "").trim();
  } else if (type === "app_update") {
    identity = String(data?.version || "").trim();
  } else {
    identity = String(data?.notificationId || "").trim();
  }
  if (!identity) return "";
  // Stable FNV-1a tag keeps same logical events grouped across multiple
  // Firebase accounts/tokens registered on one physical Android installation.
  let hash = 0x811c9dc5;
  for (let index = 0; index < identity.length; index++) {
    hash ^= identity.charCodeAt(index);
    hash = Math.imul(hash, 0x01000193);
  }
  return "marco-" + type.replace(/[^a-z0-9_-]/gi, "").slice(0, 20) + "-" + (hash >>> 0).toString(16);
}

export function buildFcmMessage(token, data) {
  // FCM HTTP v1 requires every data value to be a string. Keep the payload
  // bounded and omit malformed keys rather than rejecting the whole message.
  const safeData = Object.fromEntries(Object.entries(data || {})
    .filter(([key, value]) =>
      /^[a-zA-Z0-9_]+$/.test(key) &&
      !/^(google|gcm|from|message_type)(?:_|$)/i.test(key) &&
      typeof value === "string"
    )
    .map(([key, value]) => [key, value.slice(0, 4096)]));
  const title = String(safeData.title || "MARCO").slice(0, 80);
  const body = String(safeData.body || safeData.gameName || safeData.version || title).slice(0, 180);
  return {
    message: {
      token,
      notification: { title, body },
      data: safeData,
      android: {
        priority: "HIGH",
        ttl: "86400s",
        notification: {
          ...(buildNotificationTag(safeData) ? { tag: buildNotificationTag(safeData) } : {}),
          channel_id: "marco_push_alerts_v2",
          click_action: "com.marcorx6.library.OPEN_PUSH_NOTIFICATION",
          sound: "default",
          visibility: "PUBLIC"
        }
      }
    }
  };
}
export function pushRetryDelayMs(attempt) {
  return Math.min(30 * 60_000, 30_000 * (2 ** Math.max(0, Math.min(6, Number(attempt || 1) - 1))));
}

export function pushDeliveryMetrics(createdAt, sentAt, attempts = 1) {
  const createdMs = Date.parse(String(createdAt || ""));
  const sentMs = Date.parse(String(sentAt || ""));
  return {
    latencyMs: Number.isFinite(createdMs) && Number.isFinite(sentMs)
      ? Math.max(0, sentMs - createdMs)
      : null,
    attemptCount: Math.max(1, Number(attempts) || 1)
  };
}
let tokenCache = { value: "", expiresAt: 0 };

function base64Url(bytes) {
  let binary = "";
  for (const byte of bytes) binary += String.fromCharCode(byte);
  return btoa(binary).replace(/=/g, "").replace(/\+/g, "-").replace(/\//g, "_");
}
function encodeJson(value) {
  return base64Url(new TextEncoder().encode(JSON.stringify(value)));
}
function decodePem(pem) {
  const body = pem.replace(/-----BEGIN PRIVATE KEY-----|-----END PRIVATE KEY-----|\s/g, "");
  const binary = atob(body);
  return Uint8Array.from(binary, char => char.charCodeAt(0));
}
function fields(data) {
  const result = {};
  for (const [key, value] of Object.entries(data)) {
    if (typeof value === "string") result[key] = { stringValue: value };
    else if (typeof value === "boolean") result[key] = { booleanValue: value };
    else if (typeof value === "number") result[key] = { integerValue: String(value) };
  }
  return result;
}

/**
 * Canonical notification-event primitives.
 * Discovery code supplies a stable source key; all recipient documents and
 * FCM retries derive from that same identity, so retries never create a new event.
 */
export async function recipientNotificationId(userId, eventKey) {
  const uid = String(userId || "").trim();
  const key = String(eventKey || "").trim();
  if (!uid || !key) throw new Error("Notification recipient and event key are required");
  return (await sha256(uid + ":" + key)).slice(0, 40);
}

export function buildNotificationEventFields(type, eventId, payload, createdAt = new Date().toISOString()) {
  const safeType = String(type || "").trim();
  const safeEventId = String(eventId || "").trim();
  if (!safeType || !safeEventId) throw new Error("Notification type and event ID are required");
  return {
    ...fields({
      ...payload,
      type: safeType,
      eventId: safeEventId,
      read: false,
      pushStatus: "pending"
    }),
    createdAt: { timestampValue: createdAt }
  };
}
export function isFirestoreQuotaError(error) {
  const message = error?.message || String(error);
  // FCM throttling (HTTP 429) is a message-delivery failure, not a Firestore
  // quota failure. It must use the notification retry schedule instead of
  // opening the long Firestore stage circuit breaker.
  if (/FCM rejected a message:/i.test(message)) return false;
  return /\b429\b|RESOURCE_EXHAUSTED|Quota exceeded/i.test(message);
}
export function firestoreQuotaBackoffMs(failures) {
  const count = Math.max(1, Math.min(8, Number(failures) || 1));
  return Math.min(60 * 60_000, 5 * 60_000 * (2 ** (count - 1)));
}
export function firestoreQuotaFailureKind(message) {
  const value = String(message || "");
  if (/Firestore pending notifications query/i.test(value)) return "firestore_pending_notifications_query_quota";
  if (/Firestore devices query/i.test(value)) return "firestore_devices_query_quota";
  if (/Firestore link-watch batch query/i.test(value)) return "firestore_link_watch_query_quota";
  if (/Firestore query/i.test(value)) return "firestore_query_quota";
  if (/Unable to claim notification/i.test(value)) return "firestore_claim_quota";
  if (/Unable to update notification status/i.test(value)) return "firestore_status_write_quota";
  if (/Unable to schedule FCM retry/i.test(value)) return "firestore_retry_write_quota";
  if (/Firestore/i.test(value)) return "firestore_operation_quota";
  return "firestore_quota";
}

function readString(document, key, fallback = "") {
  return document?.fields?.[key]?.stringValue ?? fallback;
}
async function accessToken(env) {
  if (tokenCache.value && Date.now() < tokenCache.expiresAt - 60000) return tokenCache.value;
  const account = JSON.parse(env.FCM_SERVICE_ACCOUNT_JSON || "");
  if (
    account.project_id !== "marco-rx6-v2" ||
    typeof account.client_email !== "string" ||
    !account.client_email.endsWith("@marco-rx6-v2.iam.gserviceaccount.com") ||
    typeof account.private_key !== "string" ||
    !account.private_key.includes("BEGIN PRIVATE KEY")
  ) {
    throw new Error("FCM_SERVICE_ACCOUNT_JSON must be a valid service account from project marco-rx6-v2");
  }
  const now = Math.floor(Date.now() / 1000);
  const header = encodeJson({ alg: "RS256", typ: "JWT" });
  const claim = encodeJson({
    iss: account.client_email,
    scope: "https://www.googleapis.com/auth/firebase.messaging https://www.googleapis.com/auth/datastore",
    aud: account.token_uri || "https://oauth2.googleapis.com/token",
    iat: now,
    exp: now + 3600
  });
  const unsigned = header + "." + claim;
  const key = await crypto.subtle.importKey(
    "pkcs8", decodePem(account.private_key),
    { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" }, false, ["sign"]
  );
  const signature = await crypto.subtle.sign("RSASSA-PKCS1-v1_5", key, new TextEncoder().encode(unsigned));
  const assertion = unsigned + "." + base64Url(new Uint8Array(signature));
  const response = await fetch(account.token_uri || "https://oauth2.googleapis.com/token", {
    method: "POST",
    headers: { "content-type": "application/x-www-form-urlencoded" },
    body: new URLSearchParams({
      grant_type: "urn:ietf:params:oauth:grant-type:jwt-bearer",
      assertion
    })
  });
  const body = await response.json();
  if (!response.ok || !body.access_token) throw new Error("Google OAuth failed: " + JSON.stringify(body).slice(0, 500));
  tokenCache = { value: body.access_token, expiresAt: Date.now() + Number(body.expires_in || 3600) * 1000 };
  return tokenCache.value;
}
async function google(env, path, options = {}) {
  const token = await accessToken(env);
  const url = "https://firestore.googleapis.com/v1/projects/marco-rx6-v2/databases/(default)/documents/" + path;
  const retryableRead = !options.method || options.method.toUpperCase() === "GET";
  let lastError;
  for (let attempt = 0; attempt < (retryableRead ? 3 : 1); attempt++) {
    try {
      const response = await fetch(url, {
        ...options,
        headers: {
          authorization: "Bearer " + token,
          "content-type": "application/json",
          ...(options.headers || {})
        },
        signal: options.signal || AbortSignal.timeout(12_000)
      });
      const raw = response.status === 204 ? "" : await response.text();
      let body = {};
      try { body = raw ? JSON.parse(raw) : {}; } catch {
        body = { error: { message: raw.replace(/https?:\/\/\S+/g, "[url]").slice(0, 240) } };
      }
      if (!response.ok && response.status !== 404 && response.status !== 409) {
        const code = String(body?.error?.status || "UPSTREAM_HTTP_" + response.status).slice(0, 80);
        const message = String(body?.error?.message || "").replace(/https?:\/\/\S+/g, "[url]").slice(0, 240);
        lastError = new Error("Firestore " + response.status + " " + code + ": " + message);
        if (!(retryableRead && [502, 503, 504].includes(response.status) && attempt < 2)) throw lastError;
      } else {
        return { status: response.status, body };
      }
    } catch (error) {
      lastError = error;
      const transient = /Firestore (502|503|504)\b|fetch failed|timeout|aborted/i.test(String(error?.message || error));
      if (!(retryableRead && transient && attempt < 2)) throw error;
    }
    await new Promise(resolve => setTimeout(resolve, 300 * (attempt + 1)));
  }
  throw lastError || new Error("Firestore request failed");
}
async function queryGroup(env, collectionId, fieldPath, op, value, limit = 100) {
  const token = await accessToken(env);
  const response = await fetch(
    "https://firestore.googleapis.com/v1/projects/marco-rx6-v2/databases/(default)/documents:runQuery",
    {
      method: "POST",
      headers: { authorization: "Bearer " + token, "content-type": "application/json" },
      body: JSON.stringify({ structuredQuery: {
        from: [{ collectionId, allDescendants: true }],
        where: { fieldFilter: { field: { fieldPath }, op, value } },
        limit
      } })
    }
  );
  const body = await response.json();
  if (!response.ok) throw new Error("Firestore " + collectionId + " query " + response.status + ": " + JSON.stringify(body).slice(0, 500));
  return body.map(item => item.document).filter(Boolean);
}
async function sha256(value) {
  const digest = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(value));
  return Array.from(new Uint8Array(digest), byte => byte.toString(16).padStart(2, "0")).join("");
}
export async function makeLinkUpdateId(postId, linkHash, revision = "") {
  // Blogger's updated timestamp distinguishes a later return to an older link set
  // from the original event, while remaining stable across retries of one edit.
  return (await sha256(String(postId) + ":" + String(linkHash) + ":" + String(revision || ""))).slice(0, 40);
}

function decodeHtml(value) {
  return String(value || "")
    .replace(/&amp;/gi, "&").replace(/&#38;/g, "&")
    .replace(/&quot;/gi, '"').replace(/&#39;|&apos;/gi, "'")
    .replace(/&#x2F;/gi, "/");
}
function fullSizeBloggerImage(value) {
  const decoded = decodeHtml(value).trim().replace(/^["']|["']$/g, "");
  if (!/^https:\/\//i.test(decoded)) return "";
  try {
    const url = new URL(decoded);
    if (!/(^|\.)googleusercontent\.com$/i.test(url.hostname)) return decoded;
    // Blogger's s0 variant requests the original uploaded image. Rewriting
    // s72-c thumbnails to s2048 still left some expanded notification covers soft.
    url.pathname = url.pathname.replace(/\/(?:s\d+(?:-[a-z0-9-]+)?|w\d+-h\d+(?:-[a-z0-9-]+)?)\//i, "/s0/");
    url.pathname = url.pathname.replace(/\/s\d+(?:-[a-z0-9-]+)?$/i, "/s0");
    url.search = url.search.replace(/([?&])(?:w|h|s)=\d+/gi, "$1");
    url.hash = "";
    return url.toString();
  } catch {
    return "";
  }
}
export function largestSrcsetImage(srcset) {
  const candidates = String(srcset || "").split(",").map((part, index) => {
    const pieces = part.trim().split(/\s+/);
    const descriptor = pieces[1] || "";
    const match = descriptor.match(/^(\d+(?:\.\d+)?)(w|x)$/i);
    const score = match ? Number(match[1]) * (match[2].toLowerCase() === "x" ? 100_000 : 1) : index;
    return { url: pieces[0] || "", score };
  }).filter(item => /^https:\/\//i.test(item.url));
  candidates.sort((a, b) => b.score - a.score);
  return candidates[0]?.url || "";
}
export function extractPostImage(entry, html) {
  const mediaContent = Array.isArray(entry?.["media$content"]) ? entry["media$content"] : [];
  const candidates = [...mediaContent.map(item => item?.url)];
  for (const tag of String(html || "").match(/<img\b[^>]*>/gi) || []) {
    for (const attr of ["src", "data-src", "data-original", "data-lazy-src"]) {
      const match = tag.match(new RegExp("\\b" + attr + "\\s*=\\s*[\"']([^\"']+)[\"']", "i"));
      if (match?.[1]) candidates.push(match[1]);
    }
    const srcset = tag.match(/\bsrcset\s*=\s*["']([^"']+)["']/i)?.[1];
    if (srcset) {
      const largest = largestSrcsetImage(srcset);
      if (largest) candidates.push(largest);
    }
  }
  // Blogger feeds often expose the only usable artwork through media$thumbnail.
  // Keep it as a fallback after original media and inline full-size images.
  candidates.push(entry?.["media$thumbnail"]?.url);
  for (const candidate of candidates) {
    const image = fullSizeBloggerImage(candidate);
    if (image) return image;
  }
  return "";
}
function platformLabel(entry) {
  const categories = Array.isArray(entry?.category)
    ? entry.category.map(item => String(item?.term || "")).join(" ")
    : "";
  const match = categories.match(/(?:PLAYSTATION\s*|PS)\s*[-_ ]?([2345])(?:\b|[^A-Z0-9])/i);
  return match ? "PlayStation " + match[1] : "";
}
function parsePost(entry) {
  const id = entry?.id?.$t || "";
  const title = entry?.title?.$t || "";
  const links = Array.isArray(entry?.link) ? entry.link : [];
  const link = links.find(item => item.rel === "alternate" && String(item.href || "").startsWith("https://"))?.href || "";
  const html = entry?.content?.$t || entry?.summary?.$t || "";
  const imageUrl = extractPostImage(entry, html);
  const platform = platformLabel(entry);
  const publishedAt = entry?.published?.$t || "";
  const updatedAt = entry?.updated?.$t || publishedAt;
  return id && title ? { id, title: title.slice(0, 120), link, imageUrl, platform, publishedAt, updatedAt } : null;
}
async function getBlogCursor(env, storage, fallbackPost) {
  if (storage) {
    const cached = await storage.get("bloggerCursor:v1");
    if (cached && cached.id) return cached;
    try {
      const legacy = await google(env, "notificationControl/blogger");
      const cursor = {
        id: legacy.body?.fields?.lastPostId?.stringValue || "",
        publishedAt: legacy.body?.fields?.lastPostPublishedAt?.stringValue || "",
        updatedAt: legacy.body?.fields?.updatedAt?.timestampValue || ""
      };
      if (cursor.id) {
        await storage.put("bloggerCursor:v1", cursor);
        console.log("MARCO Blogger cursor migrated to Durable Object storage");
        return cursor;
      }
    } catch (error) {
      if (!(/\b429\b|RESOURCE_EXHAUSTED|Quota exceeded/i.test(error?.message || String(error)))) throw error;
      console.warn("MARCO Blogger cursor migration blocked by Firestore quota; using feed baseline", error?.message || String(error));
    }
    const baseline = { id: fallbackPost?.id || "", publishedAt: fallbackPost?.publishedAt || "", updatedAt: "" };
    if (baseline.id) await storage.put("bloggerCursor:v1", baseline);
    return baseline;
  }
  const result = await google(env, "notificationControl/blogger");
  return {
    id: result.body?.fields?.lastPostId?.stringValue || "",
    publishedAt: result.body?.fields?.lastPostPublishedAt?.stringValue || "",
    updatedAt: result.body?.fields?.updatedAt?.timestampValue || ""
  };
}
async function saveBlogCursor(env, storage, postId, publishedAt = "") {
  const cursor = { id: postId, publishedAt: publishedAt || "", updatedAt: new Date().toISOString() };
  if (storage) { await storage.put("bloggerCursor:v1", cursor); return; }
  const token = await accessToken(env);
  const response = await fetch(
    "https://firestore.googleapis.com/v1/projects/marco-rx6-v2/databases/(default)/documents/notificationControl/blogger?updateMask.fieldPaths=lastPostId&updateMask.fieldPaths=lastPostPublishedAt&updateMask.fieldPaths=updatedAt",
    {
      method: "PATCH",
      headers: { authorization: "Bearer " + token, "content-type": "application/json" },
      body: JSON.stringify({ fields: {
        lastPostId: { stringValue: postId },
        lastPostPublishedAt: { stringValue: publishedAt || "" },
        updatedAt: { timestampValue: cursor.updatedAt }
      } })
    }
  );
  if (!response.ok) throw new Error("Unable to save Blogger cursor: " + response.status + " " + (await response.text()).slice(0, 300));
}
async function getDeviceAudience(env, storage) {
  const cacheKey = "deviceAudience:v1";
  const cached = storage ? await storage.get(cacheKey) : null;
  if (cached && cached.expiresAt > Date.now() &&
      Array.isArray(cached.appUpdateUsers) && Array.isArray(cached.blogUsers) &&
      cached.devicesByUser && typeof cached.devicesByUser === "object") {
    return cached;
  }
  try {
    const devices = await queryGroup(env, "devices", "platform", "EQUAL", { stringValue: "android" }, 1000);
    const appUpdateUsers = new Set();
    const blogUsers = new Set();
    const devicesByUser = {};
    let devicesWithToken = 0;
    for (const device of devices) {
      if (!readString(device, "token")) continue;
      devicesWithToken++;
      const match = device.name?.match(/documents\/users\/([^/]+)\/devices\//);
      if (!match) continue;
      (devicesByUser[match[1]] ||= []).push(device);
      if (device.fields?.appUpdateNotificationsEnabled?.booleanValue !== false) appUpdateUsers.add(match[1]);
      if (device.fields?.blogNotificationsEnabled?.booleanValue !== false) blogUsers.add(match[1]);
    }
    const audience = {
      // Refresh the device audience frequently so a newly registered phone
      // is not invisible for an hour after an earlier empty/old audience read.
      expiresAt: Date.now() + 15 * 60_000,
      deviceDocs: devices.length,
      devicesWithToken,
      appUpdateUsers: [...appUpdateUsers],
      blogUsers: [...blogUsers],
      devicesByUser,
      stale: false
    };
    if (storage) await storage.put(cacheKey, audience);
    return audience;
  } catch (error) {
    if (cached && Array.isArray(cached.appUpdateUsers) && Array.isArray(cached.blogUsers)) {
      const staleAudience = { ...cached, expiresAt: Date.now() + 15 * 60_000, stale: true };
      if (storage) await storage.put(cacheKey, staleAudience);
      console.warn("MARCO using last known notification audience after Firestore quota/read failure", error?.message || String(error));
      return staleAudience;
    }
    throw error;
  }
}
async function optedInUsers(env, notificationType, storage) {
  const audience = await getDeviceAudience(env, storage);
  const users = notificationType === "app_update" ? audience.appUpdateUsers : audience.blogUsers;
  console.log("MARCO device audience diagnostic", JSON.stringify({
    notificationType,
    androidDeviceDocs: audience.deviceDocs,
    devicesWithToken: audience.devicesWithToken,
    optedInUsers: users.length,
    staleAudience: Boolean(audience.stale),
    audienceCacheExpiresAt: new Date(audience.expiresAt).toISOString()
  }));
  return users;
}
export function duplicateNotificationDisposition(status) {
  return status === 409 ? "already_exists" : "unexpected_status";
}

export const BLOG_NOTIFICATION_BATCH_SIZE = 400;

export async function reconcileStagedNotifications(storage, notifications, statuses, stagedBefore, duplicateCodes = [6]) {
  const duplicates = new Set(duplicateCodes);
  const confirmed = [];
  const staleStages = [];
  let unexpected = 0;
  for (let index = 0; index < notifications.length; index++) {
    const notification = notifications[index];
    const code = Number(statuses[index]?.code || 0);
    if (code === 0) {
      confirmed.push(notification);
    } else if (duplicates.has(code)) {
      if (stagedBefore?.has(String(notification.name))) confirmed.push(notification);
      else staleStages.push(notification);
    } else {
      // Keep an unconfirmed stage non-sendable. The caller must fail the
      // discovery operation so its cursor/snapshot is not acknowledged.
      unexpected++;
    }
  }
  if (confirmed.length) await activateQueuedNotifications(storage, confirmed);
  if (staleStages.length) await discardStagedNotifications(storage, staleStages);
  return { confirmed: confirmed.length, discardedDuplicates: staleStages.length, unexpected };
}

async function queueBlogPostsBatch(env, users, post, storage) {
  const createdAt = new Date().toISOString();
  const writes = await Promise.all(users.map(async userId => {
    const eventId = "blog:" + post.id;
    const id = await recipientNotificationId(userId, post.id);
    const name = "projects/marco-rx6-v2/databases/(default)/documents/users/" +
      encodeURIComponent(userId) + "/notifications/" + id;
    return {
      update: {
        name,
        fields: buildNotificationEventFields("blog_game", eventId, {
          actorUid: "system",
          title: "لعبة جديدة في MARCO RX6",
          body: post.title,
          postUrl: post.link,
          gameName: post.title,
          platform: post.platform || "",
          imageUrl: post.imageUrl || ""
        }, createdAt)
      },
      currentDocument: { exists: false }
    };
  }));

  // One Firestore batch request replaces one HTTP request per recipient.
  // Newly created documents are handed to the Durable Object retry queue;
  // deterministic duplicates are not sent a second time.
  for (let offset = 0; offset < writes.length; offset += BLOG_NOTIFICATION_BATCH_SIZE) {
    const batch = writes.slice(offset, offset + BLOG_NOTIFICATION_BATCH_SIZE);
    const notifications = batch.map(write => ({ name: write.update.name, fields: write.update.fields }));
    // Stage first in Durable Object storage. If the worker stops after the
    // Firestore write, the deterministic retry will activate this same key.
    const stagedBefore = await enqueueCreatedNotifications(storage, notifications, false);
    const statuses = await firestoreBatchWrite(env, batch, "blog notification");
    const reconciled = await reconcileStagedNotifications(
      storage, notifications, statuses, stagedBefore, [6]
    );
    if (reconciled.unexpected) {
      throw new Error("Blogger notification batch contained " + reconciled.unexpected + " unconfirmed write(s)");
    }
    if (reconciled.discardedDuplicates) {
      console.log("MARCO duplicate Blogger notifications skipped (already created)", JSON.stringify({
        postId: post.id, duplicates: reconciled.discardedDuplicates, batchSize: batch.length
      }));
    }
  }
}
export function buildBloggerFeedUrl(startIndex = 1, range = null) {
  const url = new URL(FEED_URL);
  // Publication order is immutable when a post is edited, unlike updated order.
  // This keeps start-index pagination and persisted page anchors stable across cycles.
  url.searchParams.set("orderby", "published");
  url.searchParams.set("max-results", String(FEED_PAGE_SIZE));
  url.searchParams.set("start-index", String(Math.max(1, Number(startIndex) || 1)));
  // Do not send published-min/published-max: Blogger returns HTTP 400 for
  // the cursor-gap range request on this feed. Stable ordering plus the
  // persisted page-anchor check protects resumable pagination without filters.
  return url.toString();
}

async function fetchBloggerPage(startIndex, range = null) {
  const requestUrl = buildBloggerFeedUrl(startIndex, range);
  const response = await fetch(requestUrl, {
    headers: { accept: "application/json" }
  });
  const responseText = await response.text();
  if (!response.ok) {
    const responseBody = responseText.slice(0, 1800);
    console.error("MARCO Blogger feed request rejected", JSON.stringify({
      httpStatus: response.status,
      requestUrl,
      responseBody
    }));
    const error = new Error("Blogger feed returned HTTP " + response.status);
    error.httpStatus = response.status;
    error.bloggerRequestUrl = requestUrl;
    error.bloggerResponseBody = responseBody;
    throw error;
  }
  let feed;
  try {
    feed = JSON.parse(responseText);
  } catch (cause) {
    const error = new Error("Blogger feed returned invalid JSON");
    error.httpStatus = response.status;
    error.bloggerRequestUrl = requestUrl;
    error.bloggerResponseBody = responseText.slice(0, 1800);
    throw error;
  }
  return (feed?.feed?.entry || []).map(parsePost).filter(Boolean);
}

export function selectBloggerPostsAfterCursor(posts, cursor) {
  const list = Array.isArray(posts) ? posts : [];
  const cursorId = String(cursor?.id || "");
  const index = cursorId ? list.findIndex(post => post.id === cursorId) : -1;
  if (index >= 0) return { posts: list.slice(0, index), cursorFound: true };
  const cursorTime = Date.parse(cursor?.publishedAt || cursor?.updatedAt || "");
  if (!Number.isFinite(cursorTime)) return { posts: [], cursorFound: false };
  return {
    posts: list.filter(post => {
      const publishedTime = Date.parse(post?.publishedAt || "");
      // Include timestamp ties: a Blogger feed may contain several posts with
      // identical publication timestamps. Deterministic notification IDs make
      // this overlap safe when the cursor is recovered across pages.
      return Number.isFinite(publishedTime) && publishedTime >= cursorTime;
    }),
    cursorFound: false
  };
}
export function extractDownloadLinks(entry) {
  const html = String(entry?.content?.$t || entry?.summary?.$t || "");
  if (!html) return [];
  const sections = [];
  const sectionPattern = /<h[1-6]\b[^>]*>\s*(?:روابط\s*(?:التحميل|التنزيل)(?:\s*المباشرة)?|تحميل\s*اللعبة|download\s*links?)\s*:?\s*<\/h[1-6]>([\s\S]*?)(?=<h[1-6]\b|$)/gi;
  for (const match of html.matchAll(sectionPattern)) sections.push(match[1]);
  const knownHosts = [
    "mediafire.com","mega.nz","mega.co.nz","drive.google.com","docs.google.com",
    "pixeldrain.com","1fichier.com","uptobox.com","rapidgator.net","4shared.com",
    "gofile.io","terabox.com","1024tera.com","send.cm","katfile.com","userscloud.com",
    "qiwi.gg","krakenfiles.com","filecrypt.cc"
  ];
  const terms = [
    "تحميل","تنزيل","download","direct link","رابط مباشر","رابط التحميل",
    "التحديث","الباتش","باتش","ملف اللعبة","رابط اللعبة","game","update","dlc",
    "mediafire","mega","google drive","drive.google","pixeldrain","1fichier",
    "uptobox","rapidgator","uploaded","filecrypt","4shared","gofile","terabox",
    "send.cm","katfile","userscloud"
  ];
  const downloadContext = /روابط\s*(?:التحميل|التنزيل)|تحميل\s*اللعبة|رابط\s*(?:التحميل|التنزيل|مباشر)|download\s*links?|direct\s*download/i;
  const links = [];
  const anchorPattern = /<a\b([^>]*)>([\s\S]*?)<\/a\s*>/gi;
  for (const match of html.matchAll(anchorPattern)) {
    const href = match[1].match(/\bhref\s*=\s*(["'])(.*?)\1/i)?.[2] || "";
    if (!/^https:\/\//i.test(decodeHtml(href))) continue;
    const safe = decodeHtml(href).trim();
    let host = "";
    try { host = new URL(safe).hostname.toLowerCase(); } catch { continue; }
    const label = decodeHtml(match[2].replace(/<[^>]*>/g, " ")).replace(/\s+/g, " ").trim().toLowerCase();
    const inSection = sections.some(section => section.includes(match[0]));
    // Some Blogger templates use <div>/<p>/<b> instead of heading tags.
    // Inspect nearby text so generic labels such as "Part 1" still count.
    const precedingHtml = html.slice(Math.max(0, (match.index || 0) - 900), match.index || 0);
    // A later section heading (for example "Screenshots") ends the previous
    // download section, even when the template uses a non-heading wrapper.
    const lastHeadingAt = precedingHtml.toLowerCase().lastIndexOf("<h");
    const activeSectionHtml = lastHeadingAt >= 0 ? precedingHtml.slice(lastHeadingAt) : precedingHtml;
    const precedingText = decodeHtml(activeSectionHtml.replace(/<[^>]*>/g, " "))
      .replace(/\s+/g, " ").slice(-520);
    const inDownloadContext = downloadContext.test(precedingText);
    const knownHost = knownHosts.some(value => host === value || host.endsWith("." + value));
    const directFile = /\.(?:zip|7z|rar|iso|pkg|bin|cue|chd|nsp|xci|torrent|apk|xapk|apks)(?:$|[?#])/i.test(safe);
    if (inSection || inDownloadContext || knownHost || directFile || terms.some(term => label.includes(term))) {
      if (!links.includes(safe)) links.push(safe);
    }
  }
  return links.sort();
}
async function getLinkWatches(env, postIds) {
  // Read link-watch snapshots in bounded Firestore IN batches instead of
  // issuing one document GET per Blogger post (which exhausted Worker subrequests).
  const token = await accessToken(env);
  const snapshots = new Map();
  for (let offset = 0; offset < postIds.length; offset += 30) {
    const batch = postIds.slice(offset, offset + 30);
    if (!batch.length) continue;
    const response = await fetch(
      "https://firestore.googleapis.com/v1/projects/marco-rx6-v2/databases/(default)/documents:runQuery",
      {
        method: "POST",
        headers: { authorization: "Bearer " + token, "content-type": "application/json" },
        body: JSON.stringify({ structuredQuery: {
          from: [{ collectionId: "linkWatch" }],
          where: { fieldFilter: {
            field: { fieldPath: "postId" },
            op: "IN",
            value: { arrayValue: { values: batch.map(postId => ({ stringValue: postId })) } }
          } },
          limit: batch.length
        } })
      }
    );
    const body = await response.json();
    if (!response.ok) throw new Error("Firestore link-watch batch query " + response.status + ": " + JSON.stringify(body).slice(0, 400));
    for (const item of body) {
      const document = item.document;
      const postId = document?.fields?.postId?.stringValue;
      if (postId) snapshots.set(postId, document.fields);
    }
  }
  return snapshots;
}
async function firestoreBatchWrite(env, writes, label) {
  if (!writes.length) return [];
  const token = await accessToken(env);
  const response = await fetch(
    "https://firestore.googleapis.com/v1/projects/marco-rx6-v2/databases/(default)/documents:batchWrite",
    {
      method: "POST",
      headers: { authorization: "Bearer " + token, "content-type": "application/json" },
      body: JSON.stringify({ writes })
    }
  );
  const body = await response.json().catch(() => ({}));
  if (!response.ok) {
    throw new Error("Firestore " + label + " batch write " + response.status + ": " + JSON.stringify(body).slice(0, 400));
  }
  const statuses = Array.isArray(body.status) ? body.status : [];
  // Create-only notification writes can report FAILED_PRECONDITION (9) when
  // the deterministic notification document already exists. That is the
  // expected deduplication result; state-document writes must still fail on 9.
  const toleratedCodes = label === "link notification" ? new Set([6, 9]) : new Set([6]);
  const failures = statuses.map((status, index) => ({ status, index }))
    .filter(item => item.status?.code && !toleratedCodes.has(item.status.code));
  if (failures.length) {
    throw new Error("Firestore " + label + " batch write failed: " + JSON.stringify(failures).slice(0, 500));
  }
  return statuses;
}
async function saveLinkWatch(env, id, post, linkHash) {
  const response = await fetch("https://firestore.googleapis.com/v1/projects/marco-rx6-v2/databases/(default)/documents/linkWatch/" + encodeURIComponent(id), {
    method: "PATCH",
    headers: { authorization: "Bearer " + await accessToken(env), "content-type": "application/json" },
    body: JSON.stringify({ fields: {
      postId: { stringValue: post.id }, postUrl: { stringValue: post.link || "" },
      gameName: { stringValue: post.title || "" }, platform: { stringValue: post.platform || "" },
      linkHash: { stringValue: linkHash }, checkedAt: { timestampValue: new Date().toISOString() }
    } })
  });
  if (!response.ok) throw new Error("Unable to save link watch state: " + response.status);
}
async function saveLinkWatches(env, posts) {
  const checkedAt = new Date().toISOString();
  const writes = await Promise.all(posts.map(async post => ({
    update: {
      name: "projects/marco-rx6-v2/databases/(default)/documents/linkWatch/" + encodeURIComponent(post.id),
      fields: {
        postId: { stringValue: post.id },
        postUrl: { stringValue: post.link || "" },
        gameName: { stringValue: post.title || "" },
        platform: { stringValue: post.platform || "" },
        linkHash: { stringValue: await sha256(JSON.stringify(post.downloadLinks || [])) },
        linkCount: { integerValue: String((post.downloadLinks || []).length) },
        checkedAt: { timestampValue: checkedAt }
      }
    }
  })));
  await firestoreBatchWrite(env, writes, "link watch");
}
async function publishLinkUpdate(env, id, post, links, linkHash) {
  const response = await fetch("https://firestore.googleapis.com/v1/projects/marco-rx6-v2/databases/(default)/documents/linkUpdates/" + encodeURIComponent(id), {
    method: "PATCH",
    headers: { authorization: "Bearer " + await accessToken(env), "content-type": "application/json" },
    body: JSON.stringify({ fields: {
      postId: { stringValue: post.id }, postUrl: { stringValue: post.link || "" },
      gameName: { stringValue: post.title || "" }, platform: { stringValue: post.platform || "" },
      linkHash: { stringValue: linkHash }, newDownloadUrl: { stringValue: (links[0] || "").slice(0, 1800) },
      updatedAt: { timestampValue: new Date().toISOString() }
    } })
  });
  if (!response.ok) throw new Error("Unable to publish link update: " + response.status);
}
export function buildLinkUpdateNotificationData(post, links, updateId) {
  return {
    type: "link_update",
    actorUid: "system",
    title: "تم تحديث رابط تحميل لعبة",
    body: post.title || "",
    gameName: post.title || "",
    platform: post.platform || "",
    postUrl: post.link || "",
    imageUrl: post.imageUrl || "",
    newDownloadUrl: (links[0] || "").slice(0, 1800),
    linkUpdateId: updateId,
    read: false,
    pushStatus: LINK_UPDATE_INITIAL_PUSH_STATUS
  };
}

async function queueLinkUpdateBatch(env, users, post, links, linkHash, updateId, storage) {
  const createdAt = new Date().toISOString();
  const entries = await Promise.all(users.map(async userId => {
    const eventId = "link_update:" + updateId;
    const id = await recipientNotificationId(userId, "link-update:" + updateId);
    const name = "projects/marco-rx6-v2/databases/(default)/documents/users/" +
      encodeURIComponent(userId) + "/notifications/" + id;
    const notificationFields = buildNotificationEventFields(
      "link_update", eventId, buildLinkUpdateNotificationData(post, links, updateId), createdAt
    );
    return {
      notification: { name, fields: notificationFields },
      write: { update: { name, fields: notificationFields }, currentDocument: { exists: false } }
    };
  }));
  // Existing deterministic notification IDs are expected duplicates, not errors.
  const notifications = entries.map(entry => entry.notification);
  // Stage deterministic delivery keys before writing inbox documents. A retry
  // after a worker restart can safely activate these same keys after Firestore
  // confirms either a new document or an already-existing duplicate.
  const stagedBefore = await enqueueCreatedNotifications(storage, notifications, false);
  const statuses = await firestoreBatchWrite(env, entries.map(entry => entry.write), "link notification");
  const reconciled = await reconcileStagedNotifications(
    storage, notifications, statuses, stagedBefore, [6, 9]
  );
  if (reconciled.unexpected) {
    throw new Error("Link notification batch contained " + reconciled.unexpected + " unconfirmed write(s)");
  }
  console.info("MARCO link notifications staged and confirmed for FCM queue", JSON.stringify({
    confirmed: reconciled.confirmed, duplicates: reconciled.discardedDuplicates
  }));
}

async function pollLinkUpdates(env, storage) {
  const url = new URL(FEED_URL);
  url.searchParams.set("max-results", String(FEED_PAGE_SIZE));
  url.searchParams.set("orderby", "updated");
  const feedEntries = [];
  let pagesFetched = 0;
  for (let page = 0; page < MAX_FEED_PAGES_PER_RUN; page++) {
    const pageUrl = new URL(url);
    pageUrl.searchParams.set("start-index", String(page * FEED_PAGE_SIZE + 1));
    const response = await fetch(pageUrl.toString(), { headers: { accept: "application/json" } });
    if (!response.ok) throw new Error("Blogger updated feed returned HTTP " + response.status);
    const feed = await response.json();
    const entries = feed?.feed?.entry || [];
    feedEntries.push(...entries);
    pagesFetched++;
    if (entries.length < FEED_PAGE_SIZE) break;
  }
  const posts = feedEntries.map(entry => {
    const post = parsePost(entry);
    return post ? { ...post, downloadLinks: extractDownloadLinks(entry) } : null;
  }).filter(Boolean);
  const cacheKey = "linkWatchCache:v1";
  const snapshots = storage ? (await storage.get(cacheKey) || {}) : null;
  if (storage && Object.keys(snapshots).length === 0) {
    // Durable Object storage can be reset independently from Firestore. Recover
    // the last known hashes before deciding to establish a new baseline, or an
    // update made during a DO reset would silently disappear.
    const persisted = await getLinkWatches(env, posts.map(post => post.id));
    let recovered = 0;
    for (const post of posts) {
      const fields = persisted.get(post.id);
      const persistedHash = fields?.linkHash?.stringValue || "";
      if (persistedHash) {
        snapshots[post.id] = {
          hash: persistedHash,
          linkCount: Number(fields?.linkCount?.integerValue || 0),
          postUrl: fields?.postUrl?.stringValue || post.link || "",
          title: fields?.gameName?.stringValue || post.title || "",
          platform: fields?.platform?.stringValue || post.platform || ""
        };
        recovered++;
      } else {
        snapshots[post.id] = {
          hash: await sha256(JSON.stringify(post.downloadLinks)),
          linkCount: post.downloadLinks.length,
          postUrl: post.link || "",
          title: post.title || "",
          platform: post.platform || ""
        };
      }
    }
    if (recovered === 0) {
      await saveLinkWatches(env, posts);
      await storage.put(cacheKey, snapshots);
      console.log("MARCO link-watch cache initialized from current Blogger baseline", JSON.stringify({ baseline: posts.length }));
      return { scanned: posts.length, pagesFetched, changed: 0, baseline: posts.length, queued: 0, localCache: true, recovered: 0 };
    }
    await storage.put(cacheKey, snapshots);
    console.log("MARCO link-watch cache restored from Firestore", JSON.stringify({ recovered, baseline: posts.length - recovered }));
  }
  const changed = [];
  const emptyLinksHash = await sha256("[]");
  let postsWithLinks = 0;
  let totalLinks = 0;
  let skippedEmptyExtractions = 0;
  const newWatchPosts = [];
  for (const post of posts) {
    const linkHash = await sha256(JSON.stringify(post.downloadLinks));
    const previous = storage ? snapshots[post.id] : null;
    if (post.downloadLinks.length > 0) {
      postsWithLinks++;
      totalLinks += post.downloadLinks.length;
    }
    if (!previous) {
      newWatchPosts.push(post);
      if (storage) snapshots[post.id] = {
        hash: linkHash, linkCount: post.downloadLinks.length,
        postUrl: post.link || "", title: post.title || "", platform: post.platform || ""
      };
    } else if (post.downloadLinks.length === 0 &&
        (Number(previous.linkCount || 0) > 0 || previous.hash !== emptyLinksHash)) {
      // An empty/partial Blogger payload must not erase a previously known
      // download set or create a false "link updated" event with a blank URL.
      // The hash check also protects snapshots written before linkCount existed.
      skippedEmptyExtractions++;
    } else if (previous.hash !== linkHash) {
      changed.push({ post, links: post.downloadLinks, linkHash, updateId: await makeLinkUpdateId(post.id, linkHash, post.updatedAt) });
    }
  }
  const linkDiagnostics = {
    postsWithLinks, totalLinks, emptyLinkPosts: posts.length - postsWithLinks,
    skippedEmptyExtractions, cacheEntries: storage ? Object.keys(snapshots).length : 0
  };
  console.info("MARCO link discovery diagnostic", JSON.stringify(linkDiagnostics));
  if (!changed.length) {
    if (newWatchPosts.length) await saveLinkWatches(env, newWatchPosts);
    if (storage) await storage.put(cacheKey, snapshots);
    return {
      scanned: posts.length, pagesFetched, changed: 0, baseline: 0, queued: 0,
      localCache: Boolean(storage), ...linkDiagnostics
    };
  }
  const changesToProcess = changed.slice(0, MAX_LINK_UPDATES_PER_RUN);
  const deferredChanges = changed.length - changesToProcess.length;
  const users = await optedInUsers(env, "link_update", storage);
  if (!users.length) {
    // Keep old hashes so changes remain discoverable when notifications are enabled later.
    return {
      scanned: posts.length, pagesFetched, changed: changesToProcess.length, deferredChanges,
      optedInUsers: 0, queued: 0, awaitingOptedInUsers: true,
      localCache: Boolean(storage), ...linkDiagnostics
    };
  }
  if (newWatchPosts.length) await saveLinkWatches(env, newWatchPosts);
  for (const item of changesToProcess) {
    // Publish the badge metadata before sending the push. If Firestore rejects
    // this write, no alert is emitted without a corresponding in-app badge.
    await firestoreBatchWrite(env, [{
      update: {
        name: "projects/marco-rx6-v2/databases/(default)/documents/linkUpdates/" + item.updateId,
        fields: {
          postId: { stringValue: item.post.id },
          postUrl: { stringValue: item.post.link || "" },
          gameName: { stringValue: item.post.title || "" },
          platform: { stringValue: item.post.platform || "" },
          linkHash: { stringValue: item.linkHash },
          newDownloadUrl: { stringValue: (item.links[0] || "").slice(0, 1800) },
          updatedAt: { timestampValue: new Date().toISOString() }
        }
      }
    }], "link update");
    await queueLinkUpdateBatch(env, users, item.post, item.links, item.linkHash, item.updateId, storage);
    // Persist the acknowledged snapshot outside Durable Object storage too.
    // The deterministic notification ID makes a retry safe if this write fails.
    await saveLinkWatches(env, [{ ...item.post, downloadLinks: item.links }]);
    if (storage) snapshots[item.post.id] = {
      hash: item.linkHash, linkCount: item.links.length,
      postUrl: item.post.link || "", title: item.post.title || "", platform: item.post.platform || ""
    };
  }
  if (storage) await storage.put(cacheKey, snapshots);
  return {
    scanned: posts.length, pagesFetched, changed: changesToProcess.length, deferredChanges,
    optedInUsers: users.length, queued: changesToProcess.length * users.length,
    localCache: Boolean(storage), ...linkDiagnostics
  };
}

async function pollBlogger(env, storage) {
  const checkpointKey = "bloggerCursorGap:v1";
  const firstPage = await fetchBloggerPage(1);
  if (!firstPage.length) return { queued: 0, baseline: false };
  const newest = firstPage[0];
  const cursor = await getBlogCursor(env, storage, newest);
  const previous = cursor.id;
  console.log("MARCO Blogger feed diagnostic", JSON.stringify({
    entries: firstPage.length,
    newestPostIdPresent: Boolean(newest.id),
    newestPublishedAt: newest.publishedAt || "",
    cursorPresent: Boolean(previous),
    cursorPublishedAt: cursor.publishedAt || "",
    cursorUpdatedAtPresent: Boolean(cursor.updatedAt)
  }));
  if (!previous) {
    await saveBlogCursor(env, storage, newest.id, newest.publishedAt);
    return { queued: 0, baseline: true };
  }

  let checkpoint = storage ? await storage.get(checkpointKey) : null;
  if (!checkpoint) {
    const scanned = [...firstPage];
    let previousIndex = scanned.findIndex(post => post.id === previous);
    let pagesFetched = 1;
    while (previousIndex < 0 && firstPage.length === FEED_PAGE_SIZE &&
           pagesFetched < MAX_FEED_PAGES_PER_RUN) {
      const nextPage = await fetchBloggerPage(pagesFetched * FEED_PAGE_SIZE + 1);
      pagesFetched++;
      if (!nextPage.length) break;
      scanned.push(...nextPage);
      previousIndex = scanned.findIndex(post => post.id === previous);
      if (nextPage.length < FEED_PAGE_SIZE) break;
    }
    if (previousIndex >= 0) {
      if (previousIndex === 0) return { queued: 0, baseline: false, pagesFetched };
      const fresh = scanned.slice(0, previousIndex);
      const users = await optedInUsers(env, "blog_game", storage);
      if (!users.length) return {
        queued: 0, baseline: false, awaitingOptedInUsers: true,
        freshPosts: fresh.length, pagesFetched
      };
      for (const post of fresh.reverse()) await queueBlogPostsBatch(env, users, post, storage);
      await saveBlogCursor(env, storage, newest.id, newest.publishedAt);
      return { queued: fresh.length * users.length, baseline: false, cursorGap: false, pagesFetched };
    }

    // The saved ID is outside the currently visible window. Do not move the
    // cursor. Persist a bounded, resumable scan so posts older than the first
    // 200 feed entries are not silently lost.
    const cursorTime = Date.parse(cursor.publishedAt || cursor.updatedAt || "");
    const upperBoundTime = Date.parse(newest.publishedAt || "");
    const range = {
      publishedMin: Number.isFinite(cursorTime)
        ? new Date(cursorTime - 1000).toISOString() : "",
      publishedMax: Number.isFinite(upperBoundTime)
        ? new Date(upperBoundTime + 1000).toISOString() : ""
    };
    checkpoint = {
      cursorId: previous,
      cursorPublishedAt: cursor.publishedAt || cursor.updatedAt || "",
      upperBoundId: newest.id,
      upperBoundPublishedAt: newest.publishedAt || "",
      publishedMin: range.publishedMin,
      publishedMax: range.publishedMax,
      nextStartIndex: 1,
      previousPageLastId: "",
      scannedPosts: 0,
      createdAt: new Date().toISOString()
    };
    if (!storage) {
      return {
        queued: 0, baseline: false, cursorGap: true,
        cursorPreserved: true, checkpointUnavailable: true,
        scannedPosts: scanned.length, pagesFetched
      };
    }
    await storage.put(checkpointKey, checkpoint);
    console.warn("MARCO Blogger cursor gap checkpoint created", JSON.stringify({
      scannedPosts: scanned.length, pagesFetched, cursorPublishedAtPresent: Boolean(checkpoint.cursorPublishedAt),
      upperBoundPublishedAtPresent: Boolean(checkpoint.upperBoundPublishedAt)
    }));
  }

  if (!storage) return { queued: 0, cursorGap: true, cursorPreserved: true, checkpointUnavailable: true };

  const range = {
    publishedMin: checkpoint.publishedMin || "",
    publishedMax: checkpoint.publishedMax || ""
  };
  let startIndex = Math.max(1, Number(checkpoint.nextStartIndex) || 1);
  let anchorReset = false;

  // Verify the previous page anchor before resuming. If edits or new posts
  // shifted the updated-order offsets, restart from page one safely.
  if (startIndex > 1 && checkpoint.previousPageLastId) {
    const anchorStart = Math.max(1, startIndex - FEED_PAGE_SIZE);
    const anchorPage = await fetchBloggerPage(anchorStart, range);
    const anchorId = anchorPage.at(-1)?.id || "";
    if (anchorId !== checkpoint.previousPageLastId) {
      startIndex = 1;
      checkpoint.nextStartIndex = 1;
      checkpoint.previousPageLastId = "";
      checkpoint.scannedPosts = 0;
      anchorReset = true;
    }
  }

  const users = await optedInUsers(env, "blog_game", storage);
  if (!users.length) return {
    queued: 0, baseline: false, cursorGap: true, cursorPreserved: true,
    awaitingOptedInUsers: true, gapCheckpointActive: true,
    gapCheckpointNextStartIndex: startIndex
  };

  let pagesFetched = 0;
  let queued = 0;
  let scannedPosts = 0;
  let cursorFound = false;
  let rangeExhausted = false;
  let previousPageLastId = checkpoint.previousPageLastId || "";
  const cursorForSelection = { id: checkpoint.cursorId, publishedAt: checkpoint.cursorPublishedAt };

  while (pagesFetched < MAX_FEED_PAGES_PER_RUN) {
    const page = await fetchBloggerPage(startIndex, range);
    pagesFetched++;
    if (!page.length) {
      rangeExhausted = true;
      break;
    }
    scannedPosts += page.length;
    const selection = selectBloggerPostsAfterCursor(page, cursorForSelection);
    const postsToQueue = selection.posts;
    cursorFound = selection.cursorFound;
    for (const post of postsToQueue.reverse()) {
      await queueBlogPostsBatch(env, users, post, storage);
      queued += users.length;
    }
    previousPageLastId = page.at(-1)?.id || previousPageLastId;
    checkpoint.scannedPosts = Number(checkpoint.scannedPosts || 0) + page.length;

    if (cursorFound || page.length < FEED_PAGE_SIZE) {
      rangeExhausted = !cursorFound;
      break;
    }
    startIndex += page.length;
  }

  if (cursorFound || rangeExhausted) {
    const cursorTime = Date.parse(checkpoint.cursorPublishedAt || "");
    const upperTime = Date.parse(checkpoint.upperBoundPublishedAt || "");
    if (!cursorFound && (!Number.isFinite(cursorTime) || !Number.isFinite(upperTime) || upperTime < cursorTime)) {
      // A missing or future-dated cursor timestamp cannot prove that the range
      // contains every new post. Keep the checkpoint instead of silently
      // replacing the acknowledged cursor with a possibly older feed item.
      checkpoint.nextStartIndex = startIndex;
      checkpoint.previousPageLastId = previousPageLastId;
      await storage.put(checkpointKey, checkpoint);
      return {
        queued, cursorGap: true, cursorPreserved: true,
        gapCheckpointActive: true,
        cursorTimestampAhead: Number.isFinite(cursorTime) && Number.isFinite(upperTime) && upperTime < cursorTime,
        cursorTimestampUnknown: !Number.isFinite(cursorTime) || !Number.isFinite(upperTime),
        scannedPosts, pagesFetched, gapCheckpointNextStartIndex: startIndex
      };
    }
    await saveBlogCursor(env, storage, checkpoint.upperBoundId, checkpoint.upperBoundPublishedAt);
    await storage.delete(checkpointKey);
    return {
      queued, cursorGap: false, cursorGapRecovered: true,
      recoveredPosts: checkpoint.scannedPosts,
      scannedPosts, pagesFetched, gapCheckpointCompleted: true,
      anchorReset
    };
  }

  checkpoint.nextStartIndex = startIndex;
  checkpoint.previousPageLastId = previousPageLastId;
  await storage.put(checkpointKey, checkpoint);
  return {
    queued, cursorGap: true, cursorPreserved: true,
    gapCheckpointActive: true,
    gapCheckpointNextStartIndex: startIndex,
    gapCheckpointScannedPosts: checkpoint.scannedPosts,
    pagesFetched, scannedPosts, anchorReset
  };
}
async function listDevices(env, userId, notificationType, storage) {
  const cacheKey = "userDevices:v1:" + encodeURIComponent(userId) + ":" + String(notificationType || "default");
  const cached = storage ? await storage.get(cacheKey) : null;
  if (cached && cached.expiresAt > Date.now() && Array.isArray(cached.devices)) return cached.devices;

  // Reuse the already-fetched global device audience. This avoids one extra
  // Firestore read per recipient during immediate event-driven push delivery.
  if (storage) {
    const audience = await getDeviceAudience(env, storage);
    const userDevices = audience.devicesByUser?.[userId];
    if (Array.isArray(userDevices)) {
      const eligible = userDevices.filter(doc => {
        const enabled = notificationType === "app_update"
          ? doc.fields?.appUpdateNotificationsEnabled?.booleanValue !== false
          : notificationType === "blog_game" || notificationType === "link_update"
            ? doc.fields?.blogNotificationsEnabled?.booleanValue !== false
            : true;
        return Boolean(readString(doc, "token")) && enabled;
      });
      const uniqueTokens = new Map();
      for (const device of eligible) uniqueTokens.set(readString(device, "token"), device);
      const devices = [...uniqueTokens.values()];
      await storage.put(cacheKey, { expiresAt: Date.now() + 60_000, devices });
      return devices;
    }
  }
  try {
    const token = await accessToken(env);
    const response = await fetch(
      "https://firestore.googleapis.com/v1/projects/marco-rx6-v2/databases/(default)/documents/users/" + encodeURIComponent(userId) + "/devices",
      { headers: { authorization: "Bearer " + token } }
    );
    if (!response.ok) throw new Error("Unable to read devices for user " + userId + ": " + response.status);
    const body = await response.json();
    const eligible = (body.documents || []).filter(doc => {
      const enabled = notificationType === "app_update"
        ? doc.fields?.appUpdateNotificationsEnabled?.booleanValue !== false
        : notificationType === "blog_game" || notificationType === "link_update"
          ? doc.fields?.blogNotificationsEnabled?.booleanValue !== false
          : true;
      return Boolean(readString(doc, "token")) && enabled;
    });
    const uniqueTokens = new Map();
    for (const device of eligible) uniqueTokens.set(readString(device, "token"), device);
    const devices = [...uniqueTokens.values()];
    if (storage) await storage.put(cacheKey, { expiresAt: Date.now() + 60_000, devices });
    return devices;
  } catch (error) {
    if (cached && Array.isArray(cached.devices)) {
      const staleDevices = { ...cached, expiresAt: Date.now() + 60_000, stale: true };
      if (storage) await storage.put(cacheKey, staleDevices);
      console.warn("MARCO using last known device tokens after Firestore read failure", error?.message || String(error));
      return cached.devices;
    }
    throw error;
  }
}
async function setPushStatus(env, notification, status) {
  const name = notification.name.split("/documents/")[1] || "";
  const sentAt = new Date().toISOString();
  const previousAttempts = Number(
    notification.fields?.pushAttemptCount?.integerValue ||
    notification.fields?.pushAttemptCount?.stringValue || 0
  );
  const metrics = pushDeliveryMetrics(
    notification.fields?.createdAt?.timestampValue,
    sentAt,
    previousAttempts + 1
  );
  const fields = {
    pushStatus: { stringValue: status },
    pushAttemptAt: { timestampValue: sentAt }
  };
  // Successful delivery records end-to-end server latency and clears retry
  // metadata, while leaving the existing Firestore inbox document intact.
  if (status === "sent") {
    fields.pushSentAt = { timestampValue: sentAt };
    fields.pushLatencyMs = { integerValue: String(metrics.latencyMs ?? 0) };
    fields.pushAttemptCount = { integerValue: String(metrics.attemptCount) };
  }
  const mask = [
    "pushStatus", "pushAttemptAt", "pushNextAttemptAt", "pushLastError",
    "pushFailureReason", "pushLastErrorAt", "pushAttemptCount",
    "pushSentAt", "pushLatencyMs"
  ];
  const params = new URLSearchParams();
  for (const field of mask) params.append("updateMask.fieldPaths", field);
  const token = await accessToken(env);
  const response = await fetch(
    "https://firestore.googleapis.com/v1/projects/marco-rx6-v2/databases/(default)/documents/" + name + "?" + params.toString(),
    {
      method: "PATCH",
      headers: { authorization: "Bearer " + token, "content-type": "application/json" },
      body: JSON.stringify({ fields })
    }
  );
  if (!response.ok) throw new Error("Unable to update notification status: " + response.status);
  if (status === "sent") {
    console.log("MARCO FCM delivery latency", JSON.stringify({
      notificationId: notification.name.split("/").pop(),
      latencyMs: metrics.latencyMs,
      attemptCount: metrics.attemptCount
    }));
  }
}

async function schedulePushRetry(env, notification, error, reason = "send_failed") {
  const previousAttempts = Number(
    notification.fields?.pushAttemptCount?.integerValue ||
    notification.fields?.pushAttemptCount?.stringValue || 0
  );
  const attempts = previousAttempts + 1;
  const documentPath = notification.name.split("/documents/")[1];
  const token = await accessToken(env);
  const terminal = attempts >= MAX_PUSH_ATTEMPTS;
  const delayMs = pushRetryDelayMs(attempts);
  const now = Date.now();
  const message = String(error?.message || error || reason).replace(/Bearer\s+[^\s]+/gi, "Bearer [redacted]").slice(0, 240);
  const fieldsToWrite = {
    pushStatus: { stringValue: terminal ? "failed" : "retry_wait" },
    pushAttemptAt: { timestampValue: new Date(now).toISOString() },
    pushAttemptCount: { integerValue: String(attempts) },
    pushLastError: { stringValue: message },
    pushLastErrorAt: { timestampValue: new Date(now).toISOString() },
    pushFailureReason: { stringValue: reason }
  };
  if (!terminal) fieldsToWrite.pushNextAttemptAt = { timestampValue: new Date(now + delayMs).toISOString() };
  const params = new URLSearchParams();
  for (const key of Object.keys(fieldsToWrite)) params.append("updateMask.fieldPaths", key);
  if (terminal) params.append("updateMask.fieldPaths", "pushNextAttemptAt");
  const response = await fetch(
    "https://firestore.googleapis.com/v1/projects/marco-rx6-v2/databases/(default)/documents/" + documentPath + "?" + params.toString(),
    {
      method: "PATCH",
      headers: { authorization: "Bearer " + token, "content-type": "application/json" },
      body: JSON.stringify({ fields: fieldsToWrite })
    }
  );
  if (!response.ok) throw new Error("Unable to schedule FCM retry: " + response.status + " " + (await response.text()).slice(0, 300));
  console.warn("MARCO FCM retry scheduled", JSON.stringify({
    notificationId: notification.name.split("/").pop(),
    attempts, terminal, retryInMs: terminal ? 0 : delayMs, reason
  }));
  return { attempts, terminal, retryInMs: terminal ? 0 : delayMs };
}

export async function invalidateUnregisteredDeviceCache(storage, deviceName) {
  if (!storage || !deviceName) return;
  const audienceKey = "deviceAudience:v1";
  const audience = await storage.get(audienceKey);
  if (audience && audience.devicesByUser && typeof audience.devicesByUser === "object") {
    let removedCount = 0;
    for (const [userId, devices] of Object.entries(audience.devicesByUser)) {
      const filtered = Array.isArray(devices)
        ? devices.filter(device => device?.name !== deviceName)
        : [];
      if (Array.isArray(devices) && filtered.length !== devices.length) {
        removedCount += devices.length - filtered.length;
        audience.devicesByUser[userId] = filtered;
        if (filtered.length === 0) delete audience.devicesByUser[userId];
      }
    }
    const remainingDevices = Object.values(audience.devicesByUser).flat();
    audience.deviceDocs = Math.max(0, Number(audience.deviceDocs || 0) - removedCount);
    audience.devicesWithToken = remainingDevices.reduce(
      (count, device) => count + (readString(device, "token") ? 1 : 0), 0
    );
    audience.appUpdateUsers = [...new Set(remainingDevices
      .filter(device => readString(device, "token") &&
        device.fields?.appUpdateNotificationsEnabled?.booleanValue !== false)
      .map(device => device.name?.match(/documents\/users\/([^/]+)\/devices\//)?.[1])
      .filter(Boolean))];
    audience.blogUsers = [...new Set(remainingDevices
      .filter(device => readString(device, "token") &&
        device.fields?.blogNotificationsEnabled?.booleanValue !== false)
      .map(device => device.name?.match(/documents\/users\/([^/]+)\/devices\//)?.[1])
      .filter(Boolean))];
    audience.stale = true;
    audience.expiresAt = 0;
    await storage.put(audienceKey, audience);
  }
  // Per-user caches must not retain the token Firestore has just rejected.
  const userCaches = await storage.list({ prefix: "userDevices:v1:", limit: 1000 });
  await Promise.all([...userCaches.keys()].map(key => storage.delete(key)));
}
async function sendOne(env, notification, storage) {
  const parts = notification.name.split("/documents/")[1].split("/");
  const userIndex = parts.indexOf("users");
  const userId = userIndex >= 0 ? parts[userIndex + 1] : "";
  if (!userId) throw new Error("Notification path does not contain a user ID");
  const data = {};
  for (const key of ["title", "body", "type", "postUrl", "gameName", "platform", "actorUid", "conversationId", "messageId", "releaseUrl", "version", "newDownloadUrl", "linkUpdateId"]) {
    const value = readString(notification, key);
    if (value) data[key] = value;
  }
  // Accept the simple "game" field used by manual Firestore smoke tests.
  if (!data.body) data.body = readString(notification, "game") || data.gameName || "";
  if (!data.type && data.body) data.type = "blog_game";
  if (!data.title && data.type === "blog_game") data.title = "لعبة جديدة في MARCO RX6";
  const safeImageUrl = fullSizeBloggerImage(readString(notification, "imageUrl") || readString(notification, "coverUrl"));
  if (safeImageUrl) data.imageUrl = safeImageUrl;
  data.notificationId = parts[parts.length - 1];
  const devices = await listDevices(env, userId, data.type, storage);
  let imageHost = "";
  if (data.imageUrl) {
    try {
      const parsedImageUrl = new URL(data.imageUrl);
      imageHost = parsedImageUrl.protocol === "https:" ? parsedImageUrl.hostname : "non-https";
    } catch {
      imageHost = "invalid-url";
    }
  }
  console.log("MARCO FCM payload diagnostic", JSON.stringify({
    type: data.type || "unknown",
    imagePresent: Boolean(data.imageUrl),
    imageHost,
    imageLength: data.imageUrl ? data.imageUrl.length : 0,
    deviceCount: devices.length
  }));
  if (!devices.length) {
    console.warn("MARCO FCM delivery deferred: no eligible registered devices", JSON.stringify({
      notificationId: data.notificationId,
      type: data.type || "unknown"
    }));
    return "no_devices";
  }
  const token = await accessToken(env);
  let delivered = 0;
  let acceptedPreviously = 0;
  let rejected = 0;
  let unregistered = 0;
  let latestDevice = null;
  const deviceResults = [];
  for (const device of devices) {
    const receiptKey = deviceDeliveryReceiptKey(notification, device);
    if (storage && await storage.get(receiptKey)) {
      acceptedPreviously++;
      deviceResults.push({ status: "accepted_previously", updatedAt: device.fields?.updatedAt?.timestampValue || "" });
      continue;
    }
    const fcmToken = readString(device, "token");
    const updatedAt = device.fields?.updatedAt?.timestampValue || "";
    const response = await fetch("https://fcm.googleapis.com/v1/projects/marco-rx6-v2/messages:send", {
      method: "POST",
      headers: { authorization: "Bearer " + token, "content-type": "application/json" },
      body: JSON.stringify(buildFcmMessage(fcmToken, data)),
      signal: AbortSignal.timeout(PUSH_TIMING.fcmRequestTimeoutMs)
    });
    const responseText = await response.text();
    let result;
    if (response.ok) {
      delivered++;
      // A receipt is scoped to one notification and one device. If another
      // device rejects the same event, retry only the unfinished devices.
      if (storage) await storage.put(receiptKey, {
        acceptedAt: new Date().toISOString(),
        deviceUpdatedAt: updatedAt
      });
      let messageName = "";
      try { messageName = JSON.parse(responseText).name || ""; } catch {}
      result = { status: "accepted", updatedAt };
      console.log("MARCO FCM accepted", JSON.stringify({
        notificationId: data.notificationId,
        messageName,
        type: data.type || "unknown"
      }));
    } else {
      let errorCode = "";
      try {
        const parsed = JSON.parse(responseText);
        errorCode = (parsed.error?.details || []).map(item => item.errorCode || "").filter(Boolean).join(",");
      } catch {}
      if (errorCode.includes("UNREGISTERED") ||
          responseText.includes("UNREGISTERED") ||
          responseText.includes("registration-token-not-registered")) {
        const deviceName = device.name.split("/documents/")[1];
        await google(env, deviceName, { method: "DELETE" });
        await invalidateUnregisteredDeviceCache(storage, device.name);
        unregistered++;
        result = { status: "unregistered", httpStatus: response.status, updatedAt };
        console.warn("MARCO removed expired FCM registration", JSON.stringify({
          notificationId: data.notificationId,
          errorCode: errorCode || "UNREGISTERED"
        }));
      } else {
        rejected++;
        result = { status: "rejected", httpStatus: response.status, errorCode: errorCode || "FCM_ERROR", updatedAt };
        console.error("MARCO FCM rejected device message", JSON.stringify({
          notificationId: data.notificationId,
          type: data.type || "unknown",
          httpStatus: response.status,
          errorCode: errorCode || "FCM_ERROR"
        }));
      }
    }
    deviceResults.push(result);
    if (!latestDevice || Date.parse(updatedAt || "") > Date.parse(latestDevice.updatedAt || "")) {
      latestDevice = result;
    }
  }
  const diagnostic = {
    at: new Date().toISOString(),
    notificationId: data.notificationId,
    type: data.type || "unknown",
    deviceCount: devices.length,
    acceptedCount: delivered + acceptedPreviously,
    acceptedThisAttemptCount: delivered,
    acceptedPreviouslyCount: acceptedPreviously,
    rejectedCount: rejected,
    unregisteredCount: unregistered,
    newestRegisteredDevice: latestDevice?.status || "unknown",
    newestDeviceUpdatedAt: latestDevice?.updatedAt || ""
  };
  if (storage) await storage.put("lastFcmDeliveryDiagnostic", diagnostic);
  console.info("MARCO FCM per-device delivery summary", JSON.stringify(diagnostic));
  if (rejected > 0) {
    throw new Error("FCM rejected " + rejected + " device(s); accepted receipts are retained for retry");
  }
  if (delivered + acceptedPreviously > 0) {
    await setPushStatus(env, notification, "sent");
    return "sent";
  }
  return "no_devices";
}
async function deliverCreatedNotification(env, notification, storage) {
  const queueKey = pendingPushQueueKey(notification);
  try {
    const result = await sendOne(env, notification, storage);
    if (result === "no_devices") {
      const retry = await schedulePushRetry(env, notification, "No eligible registered FCM devices", "no_devices");
      if (retry.terminal) {
        if (storage) await storage.delete(queueKey);
      } else {
        await persistPendingPush(storage, notification, retry.attempts, retry.retryInMs);
      }
    } else if (storage) {
      await clearDeviceDeliveryReceipts(storage, notification);
      await storage.delete(queueKey);
    }
    console.log("MARCO immediate event push complete", JSON.stringify({
      notificationId: notification.name.split("/").pop(),
      type: readString(notification, "type"),
      result
    }));
    return result;
  } catch (error) {
    const message = error?.message || String(error);
    console.error("MARCO immediate event push failed", JSON.stringify({
      notificationId: notification.name?.split("/").pop() || "",
      type: readString(notification, "type"),
      error: message
    }));
    let retry = null;
    try {
      retry = await schedulePushRetry(env, notification, error, "immediate_delivery_failed");
    } catch (retryError) {
      console.error("MARCO immediate push retry state could not be saved", retryError?.message || String(retryError));
    }
    if (retry?.terminal) {
      if (storage) {
        await clearDeviceDeliveryReceipts(storage, notification);
        await storage.delete(queueKey);
      }
    } else {
      await persistPendingPush(storage, notification, retry?.attempts || (Number(notification.fields?.pushAttemptCount?.integerValue || 0) + 1), retry?.retryInMs || pushRetryDelayMs(Number(notification.fields?.pushAttemptCount?.integerValue || 0) + 1));
    }
    return "retry_scheduled";
  }
}

export const PENDING_PUSH_QUEUE_PREFIX = "fcmPending:";
export function isPendingPushReady(item, now = Date.now()) {
  // Legacy records have no ready flag and remain deliverable.
  return Boolean(item?.notification) && item.ready !== false &&
    Number(item.nextAttemptAt || 0) <= now;
}
export function pendingPushQueueKey(notification) {
  return PENDING_PUSH_QUEUE_PREFIX + encodeURIComponent(String(notification?.name || ""));
}
export function deviceDeliveryReceiptKey(notification, device) {
  return "fcmDelivered:" + encodeURIComponent(String(notification?.name || "")) +
    ":" + encodeURIComponent(String(device?.name || ""));
}
async function clearDeviceDeliveryReceipts(storage, notification) {
  if (!storage || !notification?.name) return 0;
  const prefix = "fcmDelivered:" + encodeURIComponent(String(notification.name)) + ":";
  const receipts = await storage.list({ prefix, limit: 1000 });
  await Promise.all([...receipts.keys()].map(key => storage.delete(key)));
  return receipts.size;
}
export async function clearPendingPushQueue(storage) {
  if (!storage) return 0;
  const queued = await storage.list({ prefix: PENDING_PUSH_QUEUE_PREFIX, limit: 1000 });
  const keys = [...queued.keys()];
  for (let offset = 0; offset < keys.length; offset += 100) {
    await Promise.all(keys.slice(offset, offset + 100).map(key => storage.delete(key)));
  }
  return keys.length;
}
export async function enqueueCreatedNotifications(storage, notifications, ready = true) {
  const previouslyStaged = new Set();
  if (!storage || !notifications.length) return previouslyStaged;
  for (let offset = 0; offset < notifications.length; offset += 100) {
    const batch = notifications.slice(offset, offset + 100);
    await Promise.all(batch.map(async notification => {
      const key = pendingPushQueueKey(notification);
      const existing = await storage.get(key);
      if (existing) previouslyStaged.add(String(notification.name));
      await storage.put(key, {
        ...(existing || {}),
        notification,
        attempts: Number(existing?.attempts || 0),
        nextAttemptAt: Number(existing?.nextAttemptAt || 0),
        // Never demote an already-activated queue record during a retry.
        ready: existing?.ready === true ? true : Boolean(ready)
      });
    }));
  }
  return previouslyStaged;
}
export async function discardStagedNotifications(storage, notifications) {
  if (!storage || !notifications.length) return;
  await Promise.all(notifications.map(notification => storage.delete(pendingPushQueueKey(notification))));
}
export async function activateQueuedNotifications(storage, notifications) {
  if (!storage || !notifications.length) return;
  for (let offset = 0; offset < notifications.length; offset += 100) {
    const batch = notifications.slice(offset, offset + 100);
    await Promise.all(batch.map(async notification => {
      const key = pendingPushQueueKey(notification);
      const existing = await storage.get(key);
      await storage.put(key, {
        ...(existing || {}),
        notification,
        attempts: Number(existing?.attempts || 0),
        nextAttemptAt: Number(existing?.nextAttemptAt || 0),
        ready: true
      });
    }));
  }
}
async function persistPendingPush(storage, notification, attempts = 1, delayMs = 60_000) {
  if (!storage || !notification?.name) return;
  const safeAttempts = Math.max(1, Number(attempts) || 1);
  const nextAttemptAt = Date.now() + Math.max(5_000, Number(delayMs) || 60_000);
  const queuedNotification = {
    ...notification,
    fields: {
      ...(notification.fields || {}),
      pushStatus: { stringValue: "retry_wait" },
      pushAttemptCount: { integerValue: String(safeAttempts) },
      pushNextAttemptAt: { timestampValue: new Date(nextAttemptAt).toISOString() }
    }
  };
  await storage.put(pendingPushQueueKey(notification), {
    notification: queuedNotification,
    attempts: safeAttempts,
    nextAttemptAt
  });
}
export async function getLatestRelease() {
  // The releases repository is the single source of truth. GitHub's REST API
  // exposes tag_name directly and avoids brittle parsing of Atom link markup.
  const repositories = ["XPANGWAN/MARCO-RX6-RELEASES", "XPANGWAN/Marco-RX6"];
  for (const repository of repositories) {
    try {
      const response = await fetch("https://api.github.com/repos/" + repository + "/releases/latest", {
        headers: {
          accept: "application/vnd.github+json",
          "user-agent": "MARCO-RX6-Notifications",
          "x-github-api-version": "2022-11-28"
        }
      });
      if (!response.ok) continue;
      const release = await response.json();
      const tag = String(release.tag_name || "").trim();
      if (!tag || release.draft === true || release.prerelease === true) continue;
      return {
        tag,
        name: String(release.name || tag).slice(0, 100),
        url: "https://marcorx6app.dpdns.org/#download"
      };
    } catch (error) {
      console.warn("MARCO GitHub release API lookup failed; trying next source", error?.message || String(error));
    }
  }
  // Atom remains a compatibility fallback for repositories with a release feed
  // but no REST latest-release result.
  const feeds = [
    "https://github.com/XPANGWAN/MARCO-RX6-RELEASES/releases.atom",
    "https://github.com/XPANGWAN/Marco-RX6/releases.atom"
  ];
  for (const feed of feeds) {
    try {
      const response = await fetch(feed, {
        headers: { accept: "application/atom+xml", "user-agent": "MARCO-RX6-Notifications" }
      });
      if (!response.ok) continue;
      const xml = await response.text();
      const entry = xml.match(/<entry\b[^>]*>([\s\S]*?)<\/entry>/i)?.[1] || "";
      const url = entry.match(/<link\b[^>]*href=["']([^"']+)["'][^>]*>/i)?.[1] || "";
      const title = decodeHtml(entry.match(/<title(?:\s+type=["'][^"']+["'])?>([\s\S]*?)<\/title>/i)?.[1] || "").trim();
      const tag = url.match(/\/releases\/tag\/([^/?#]+)/i)?.[1] || "";
      const expectedPrefix = feed.replace(/\.atom$/, "/tag/");
      if (!tag || !url.startsWith(expectedPrefix)) continue;
      return {
        tag: decodeURIComponent(tag),
        name: (title || decodeURIComponent(tag)).slice(0, 100),
        url: "https://marcorx6app.dpdns.org/#download"
      };
    } catch (error) {
      console.warn("MARCO release feed lookup failed; trying fallback", error?.message || String(error));
    }
  }
  throw new Error("No valid stable release found in the official or legacy GitHub release feeds");
}
async function getAppUpdateCursor(env, storage, fallbackTag = "") {
  if (storage) {
    const cached = await storage.get("appUpdateCursor:v1");
    if (cached) return cached;
    try {
      const result = await google(env, "notificationControl/appUpdates");
      const legacy = result.body?.fields?.lastReleaseTag?.stringValue || "";
      if (legacy) { await storage.put("appUpdateCursor:v1", legacy); return legacy; }
    } catch (error) {
      if (!(/\b429\b|RESOURCE_EXHAUSTED|Quota exceeded/i.test(error?.message || String(error)))) throw error;
      console.warn("MARCO app-update cursor migration blocked by Firestore quota; using current release baseline", error?.message || String(error));
    }
    if (fallbackTag) await storage.put("appUpdateCursor:v1", fallbackTag);
    return fallbackTag;
  }
  const result = await google(env, "notificationControl/appUpdates");
  return result.body?.fields?.lastReleaseTag?.stringValue || "";
}
async function saveAppUpdateCursor(env, storage, tag) {
  if (storage) { await storage.put("appUpdateCursor:v1", tag); return; }
  const token = await accessToken(env);
  const response = await fetch(
    "https://firestore.googleapis.com/v1/projects/marco-rx6-v2/databases/(default)/documents/notificationControl/appUpdates?updateMask.fieldPaths=lastReleaseTag&updateMask.fieldPaths=updatedAt",
    {
      method: "PATCH",
      headers: { authorization: "Bearer " + token, "content-type": "application/json" },
      body: JSON.stringify({ fields: {
        lastReleaseTag: { stringValue: tag },
        updatedAt: { timestampValue: new Date().toISOString() }
      } })
    }
  );
  if (!response.ok) throw new Error("Unable to save app update cursor: " + response.status);
}
async function queueAppUpdate(env, userId, release, storage) {
  const eventId = "app_update:" + release.tag;
  const id = await recipientNotificationId(userId, "app-update:" + release.tag);
  const token = await accessToken(env);
  const collectionPath = "users/" + encodeURIComponent(userId) + "/notifications";
  const documentName = "projects/marco-rx6-v2/databases/(default)/documents/" + collectionPath + "/" + id;
  const notificationFields = buildNotificationEventFields("app_update", eventId, {
    actorUid: "system",
    title: "تحديث جديد متاح لـ MARCO",
    body: release.name,
    version: release.tag,
    releaseUrl: release.url
  });
  const notification = { name: documentName, fields: notificationFields };
  // Persist a not-yet-sendable queue record first. If the Firestore create
  // succeeds but the process stops before activation, the next deterministic
  // poll sees HTTP 409 and activates this exact staged record.
  const stagedBefore = await enqueueCreatedNotifications(storage, [notification], false);
  const response = await fetch("https://firestore.googleapis.com/v1/projects/marco-rx6-v2/databases/(default)/documents/" + collectionPath + "?documentId=" + id, {
    method: "POST",
    headers: { authorization: "Bearer " + token, "content-type": "application/json" },
    body: JSON.stringify({ fields: notificationFields })
  });
  if (!response.ok && response.status !== 409) {
    throw new Error("Unable to queue app update (" + response.status + "): " + (await response.text()).slice(0, 300));
  }
  const reconciled = await reconcileStagedNotifications(
    storage, [notification], [{ code: response.ok ? 0 : 6 }], stagedBefore, [6]
  );
  console.info("MARCO app-update notification reconciled", JSON.stringify({
    version: release.tag,
    confirmed: reconciled.confirmed,
    duplicateSkipped: reconciled.discardedDuplicates
  }));
}
async function pollAppUpdate(env, storage) {
  const release = await getLatestRelease();
  const previous = await getAppUpdateCursor(env, storage, release.tag);
  if (!previous) {
    await saveAppUpdateCursor(env, storage, release.tag);
    return { queued: 0, baseline: true, version: release.tag };
  }
  if (previous === release.tag) return { queued: 0, baseline: false, unchanged: true };
  const users = await optedInUsers(env, "app_update", storage);
  if (!users.length) return { queued: 0, baseline: false, awaitingOptedInUsers: true, version: release.tag };
  for (const userId of users) await queueAppUpdate(env, userId, release, storage);
  await saveAppUpdateCursor(env, storage, release.tag);
  return { queued: users.length, baseline: false, version: release.tag };
}
async function deliverPending(env, storage) {
  // Delivery retries are drained from Durable Object storage. No collection-group
  // scan is performed: the previous global Firestore query exhausted read quota
  // before FCM could receive a single message.
  if (!storage) return { sent: 0, checked: 0, retried: 0, queueUnavailable: true };
  const queued = await storage.list({ prefix: PENDING_PUSH_QUEUE_PREFIX, limit: 1000 });
  const now = Date.now();
  const candidates = [...queued.entries()]
    .filter(([, item]) => isPendingPushReady(item, now))
    .slice(0, MAX_PENDING_PER_RUN);
  const dueRetries = candidates.length;
  let sent = 0, skipped = 0, claimed = 0, duplicatesPrevented = 0, retried = 0;
  for (const [, item] of candidates) {
    const result = await deliverCreatedNotification(env, item.notification, storage);
    if (result === "sent") sent++;
    else if (result === "retry_scheduled" || result === "no_devices") retried++;
    else skipped++;
  }
  const remaining = await storage.list({ prefix: PENDING_PUSH_QUEUE_PREFIX, limit: 1000 });
  const summary = {
    sent, skipped, retried, checked: candidates.length,
    queued: remaining.size, dueRetries,
    legacyFirestoreScan: false
  };
  console.log("MARCO FCM delivery summary", JSON.stringify(summary));
  return summary;
}

// Experimental direct path: authenticate the app user, read only that user's devices, and send a one-off FCM ping.
let firebaseJwksCache = { expiresAt: 0, keys: [] };
const pushTestRateLimit = new Map();

function decodeBase64UrlJson(value) {
  const normalized = String(value || "").replace(/-/g, "+").replace(/_/g, "/");
  const padded = normalized + "=".repeat((4 - normalized.length % 4) % 4);
  return JSON.parse(atob(padded));
}

export function firebaseIdTokenClaimsAreValid(claims, nowSeconds = Math.floor(Date.now() / 1000)) {
  return Boolean(
    claims && claims.aud === "marco-rx6-v2" &&
    claims.iss === "https://securetoken.google.com/marco-rx6-v2" &&
    typeof claims.sub === "string" && claims.sub.length > 0 && claims.sub.length <= 128 &&
    Number(claims.exp) > nowSeconds &&
    Number(claims.iat) <= nowSeconds + 60
  );
}

export function extractFirebaseBearerToken(authorization) {
  return String(authorization || "").match(/^Bearer\s+(.+)$/i)?.[1] || "";
}

async function verifyFirebaseIdToken(request) {
  const token = extractFirebaseBearerToken(request.headers.get("authorization"));
  const parts = token.split(".");
  if (parts.length !== 3) throw new Error("missing_or_malformed_firebase_id_token");
  const header = decodeBase64UrlJson(parts[0]);
  const claims = decodeBase64UrlJson(parts[1]);
  if (header.alg !== "RS256" || !header.kid || !firebaseIdTokenClaimsAreValid(claims)) {
    throw new Error("invalid_firebase_id_token_claims");
  }
  if (firebaseJwksCache.expiresAt <= Date.now()) {
    const response = await fetch("https://www.googleapis.com/service_accounts/v1/jwk/securetoken@system.gserviceaccount.com");
    if (!response.ok) throw new Error("firebase_signing_keys_unavailable");
    const body = await response.json();
    firebaseJwksCache = { keys: body.keys || [], expiresAt: Date.now() + 60 * 60_000 };
  }
  const jwk = firebaseJwksCache.keys.find(key => key.kid === header.kid && key.alg === "RS256");
  if (!jwk) throw new Error("unknown_firebase_signing_key");
  const publicKey = await crypto.subtle.importKey(
    "jwk", jwk, { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" }, false, ["verify"]
  );
  const signature = Uint8Array.from(atob(parts[2].replace(/-/g, "+").replace(/_/g, "/") +
    "=".repeat((4 - parts[2].length % 4) % 4)), char => char.charCodeAt(0));
  const valid = await crypto.subtle.verify(
    "RSASSA-PKCS1-v1_5", publicKey, signature, new TextEncoder().encode(parts[0] + "." + parts[1])
  );
  if (!valid) throw new Error("invalid_firebase_id_token_signature");
  return claims;
}

export function validateClientNotificationDispatch(notification, actorUid, recipientUid) {
  if (!notification?.name || !actorUid || !recipientUid) return "invalid_identity";
  const parts = String(notification.name).split("/documents/")[1]?.split("/") || [];
  const userIndex = parts.indexOf("users");
  if (userIndex < 0 || parts[userIndex + 1] !== recipientUid ||
      parts[userIndex + 2] !== "notifications" || !parts[userIndex + 3]) {
    return "recipient_path_mismatch";
  }
  const type = readString(notification, "type");
  const actor = readString(notification, "actorUid");
  if (!["follow", "message", "game"].includes(type)) return "unsupported_notification_type";
  if (actor !== actorUid) return "actor_mismatch";
  if (type === "game" ? actorUid !== recipientUid : actorUid === recipientUid) {
    return "invalid_actor_recipient_pair";
  }
  if (!readString(notification, "title") || !readString(notification, "body")) {
    return "missing_notification_content";
  }
  return "";
}

async function dispatchClientNotifications(env, storage, actorUid, recipientUid, notificationIds) {
  if (!storage) throw new Error("durable_queue_unavailable");
  const results = [];
  for (const notificationId of notificationIds) {
    const path = "users/" + encodeURIComponent(recipientUid) +
      "/notifications/" + encodeURIComponent(notificationId);
    const result = await google(env, path);
    if (result.status !== 200 || !result.body?.name) {
      results.push({ notificationId, status: "not_found" });
      continue;
    }
    const notification = result.body;
    const invalidReason = validateClientNotificationDispatch(notification, actorUid, recipientUid);
    if (invalidReason) {
      results.push({ notificationId, status: "rejected", reason: invalidReason });
      continue;
    }
    if (readString(notification, "pushStatus") === "sent") {
      results.push({ notificationId, status: "already_sent" });
      continue;
    }
    // The Firestore document is the source of truth. Queue the exact committed
    // document only after verifying its recipient, type, and authenticated actor.
    await enqueueCreatedNotifications(storage, [notification], true);
    // The Durable Object alarm is the single FCM sender for all queue items.
    // Do not race an inline send against the scheduled queue drain.
    results.push({ notificationId, status: "queued" });
  }
  return {
    requested: notificationIds.length,
    accepted: results.filter(item => ["queued", "sent", "retry_scheduled", "no_devices"].includes(item.status)).length,
    skipped: results.filter(item => item.status === "already_sent").length,
    rejected: results.filter(item => item.status === "rejected" || item.status === "not_found").length,
    results
  };
}

async function sendDirectPushTest(request, env, storage = null, verifiedUid = "", directToken = "") {
  if (request.method !== "POST") return Response.json({ ok: false, error: "method_not_allowed" }, { status: 405 });
  let claims;
  if (verifiedUid) {
    claims = { sub: verifiedUid };
  } else {
    try {
      claims = await verifyFirebaseIdToken(request);
    } catch (error) {
      return Response.json({ ok: false, error: error?.message || "unauthorized" }, { status: 401 });
    }
  }
  const uid = claims.sub;
  const now = Date.now();
  const previous = pushTestRateLimit.get(uid) || 0;
  if (now - previous < 30_000) {
    return Response.json({ ok: false, error: "rate_limited", retryAfterSeconds: Math.ceil((30_000 - (now - previous)) / 1000) }, { status: 429 });
  }
  pushTestRateLimit.set(uid, now);
  let failureStage = "FCM delivery";
  try {
    // The authenticated app supplies its own current FCM token. This isolated
    // smoke test deliberately avoids Firestore so project read-quota exhaustion
    // cannot prevent us from testing the actual FCM transport.
    const token = String(directToken || "");
    if (token.length < 20 || token.length > 4096) {
      throw new Error("invalid_direct_fcm_token");
    }
    const access = await accessToken(env);
    failureStage = "fcm_send";
    // Give the user time to leave MARCO so this test exercises background delivery.
    await new Promise(resolve => setTimeout(resolve, 8_000));
    const response = await fetch("https://fcm.googleapis.com/v1/projects/marco-rx6-v2/messages:send", {
      method: "POST",
      headers: { authorization: "Bearer " + access, "content-type": "application/json" },
      body: JSON.stringify(buildFcmMessage(token, {
        type: "push_test",
        title: "MARCO RX6",
        body: "اختبار الإشعارات: اتصال FCM يعمل.",
        notificationId: "push-test-" + now
      })),
      signal: AbortSignal.timeout(PUSH_TIMING.fcmRequestTimeoutMs)
    });
    const responseText = await response.text();
    let fcmBody = {};
    try { fcmBody = JSON.parse(responseText); } catch { }
    if (response.ok) {
      return Response.json({
        ok: true, type: "direct_fcm_test", deviceCount: 1,
        acceptedCount: 1, rejectedCount: 0, unregisteredCount: 0,
        results: [{ status: "accepted" }]
      });
    }
    const unregistered = /UNREGISTERED|registration-token-not-registered/i.test(responseText);
    const errorCode = String(fcmBody?.error?.status || fcmBody?.error?.details?.[0]?.errorCode || (unregistered ? "UNREGISTERED" : "FCM_REJECTED")).slice(0, 80);
    const errorMessage = String(fcmBody?.error?.message || "").replace(/https?:\/\/\S+/g, "[url]").slice(0, 180);
    return Response.json({
      ok: false, type: "direct_fcm_test", deviceCount: 1,
      acceptedCount: 0, rejectedCount: unregistered ? 0 : 1,
      unregisteredCount: unregistered ? 1 : 0,
      results: [{ status: unregistered ? "unregistered" : "rejected", httpStatus: response.status, errorCode, errorMessage }]
    }, { status: 502 });
  } catch (error) {
    const message = String(error?.message || error || "");
    const reason = /Google OAuth failed/i.test(message) ? "google_oauth_rejected"
      : /invalid_direct_fcm_token/i.test(message) ? "invalid_direct_fcm_token"
      : /timeout|abort/i.test(message) ? "request_timeout: " + message.slice(0, 110)
      : "upstream_request_failed: " + message.replace(/https?:\/\/\S+/g, "[url]").slice(0, 110);
    console.error("MARCO direct FCM test failed", JSON.stringify({ stage: failureStage, reason, message: message.slice(0, 240) }));
    return Response.json({ ok: false, error: "direct_fcm_test_failed", stage: failureStage, reason }, { status: 502 });
  }
}
async function handleRequest(request, env) {
  const url = new URL(request.url);
  if (url.pathname === "/v1/notifications/dispatch") {
    if (request.method !== "POST") return Response.json({ ok: false, error: "method_not_allowed" }, { status: 405 });
    let claims;
    try {
      claims = await verifyFirebaseIdToken(request);
    } catch (error) {
      return Response.json({ ok: false, error: "unauthorized", reason: error?.message || "invalid_token" }, { status: 401 });
    }
    let body = {};
    try { body = await request.json(); } catch { }
    const recipientUid = String(body.recipientUid || "");
    const notificationIds = Array.isArray(body.notificationIds) ? body.notificationIds.map(String) : [];
    if (!recipientUid || recipientUid.length > 128 ||
        notificationIds.length < 1 || notificationIds.length > 30 ||
        notificationIds.some(id => !/^[A-Za-z0-9_-]{1,150}$/.test(id))) {
      return Response.json({ ok: false, error: "invalid_dispatch_request" }, { status: 400 });
    }
    const id = env.POLLERS.idFromName("marco-rx6-global");
    return env.POLLERS.get(id).fetch("https://poller/dispatch", {
      method: "POST",
      headers: { "content-type": "application/json" },
      body: JSON.stringify({ actorUid: claims.sub, recipientUid, notificationIds })
    });
  }
  if (url.pathname === "/v1/push/test") {
    let claims;
    try {
      claims = await verifyFirebaseIdToken(request);
    } catch (error) {
      return Response.json({ ok: false, error: error?.message || "unauthorized" }, { status: 401 });
    }
    let body = {};
    try { body = await request.json(); } catch { }
    const fcmToken = String(body.fcmToken || "");
    if (fcmToken.length < 20 || fcmToken.length > 4096) {
      return Response.json({ ok: false, error: "invalid_direct_fcm_token" }, { status: 400 });
    }
    const id = env.POLLERS.idFromName("marco-rx6-global");
    return env.POLLERS.get(id).fetch("https://poller/push-test", {
      method: "POST",
      headers: { "content-type": "application/json" },
      body: JSON.stringify({ uid: claims.sub, fcmToken })
    });
  }
  if (url.pathname === "/health") {
    let runtime = { poller: "unavailable" };
    try {
      const id = env.POLLERS.idFromName("marco-rx6-global");
      const response = await env.POLLERS.get(id).fetch("https://poller/status");
      if (response.ok) {
        const status = await response.json();
        // Keep public health intentionally minimal even while an older Durable
        // Object instance is being upgraded to the current status handler.
        runtime = {
          started: Boolean(status.started),
          lastTick: Number(status.lastTick || 0),
          nextAlarm: Number(status.nextAlarm || 0),
          stageBackoff: status.stageBackoff || {},
          pendingPushQueueCount: Number(status.pendingPushQueueCount || 0),
          pendingPushQueueReadyCount: Number(status.pendingPushQueueReadyCount || 0),
          pendingPushQueueStagedCount: Number(status.pendingPushQueueStagedCount || 0),
          pendingPushQueueClearedBuild: status.pendingPushQueueClearedBuild || "",
          bloggerGapCheckpoint: status.bloggerGapCheckpoint || { active: false },
          deviceAudience: status.deviceAudience || null,
          lastStageFailures: status.lastStageFailures || {},
          lastStageResults: status.lastStageResults || {},
          lastCycle: status.lastCycle || null,
          lastCycleError: status.lastCycleError || null,
          lastFcmDelivery: status.lastFcmDelivery || null
        };
      }
    } catch (error) {
      runtime = { poller: "unavailable", diagnosticError: error?.name || "Error" };
    }
    return Response.json({
      service: "marco-rx6-notifications",
      status: "ready",
      build: WORKER_BUILD_ID,
      intervalSeconds: PUSH_TIMING.alarmMs / 1000,
      runtime
    });
  }
  return new Response("Use the scheduled trigger.", { status: 200 });
}

const STAGE_RESULT_NUMBER_FIELDS = Object.freeze([
  "queued", "baseline", "scanned", "scannedPosts", "pagesFetched",
  "freshPosts", "recoverablePosts", "recoveredPosts", "deferredChanges",
  "changed", "optedInUsers", "postsWithLinks", "totalLinks",
  "emptyLinkPosts", "skippedEmptyExtractions", "sent", "skipped",
  "retried", "checked", "dueRetries", "accepted", "rejected",
  "requested", "deviceCount", "acceptedCount", "rejectedCount",
  "unregisteredCount", "gapCheckpointNextStartIndex", "gapCheckpointScannedPosts"
]);
const STAGE_RESULT_BOOLEAN_FIELDS = Object.freeze([
  "cursorGap", "cursorGapRecovered", "cursorPreserved",
  "awaitingOptedInUsers", "unchanged", "localCache", "queueUnavailable",
  "gapCheckpointActive", "gapCheckpointCompleted", "anchorReset", "cursorTimestampAhead", "cursorTimestampUnknown", "checkpointUnavailable"
]);

export function safeStageErrorCode(error) {
  const message = String(error?.message || error || "");
  if (isFirestoreQuotaError(message)) return firestoreQuotaFailureKind(message);
  const feed = message.match(/Blogger feed returned HTTP ([0-9]{3})/i);
  if (feed) return "blogger_feed_http_" + feed[1];
  const cursor = message.match(/Unable to save Blogger cursor: ([0-9]{3})/i);
  if (cursor) return "blogger_cursor_write_http_" + cursor[1];
  if (/Blogger notification batch contained/i.test(message)) return "blogger_notification_batch_unconfirmed";
  if (/fetch failed|network|connection|timeout/i.test(message)) return "upstream_network_error";
  const name = String(error?.name || "");
  if (["TypeError", "ReferenceError", "RangeError", "SyntaxError"].includes(name)) return "runtime_" + name.toLowerCase();
  return "stage_failure";
}
export function safeStageResultSummary(stage, result) {
  if (!result || typeof result !== "object" || Array.isArray(result)) return null;
  const safe = {};
  for (const key of STAGE_RESULT_NUMBER_FIELDS) {
    const value = result[key];
    if (typeof value === "number" && Number.isFinite(value)) safe[key] = value;
  }
  for (const key of STAGE_RESULT_BOOLEAN_FIELDS) {
    if (typeof result[key] === "boolean") safe[key] = result[key];
  }
  if (stage === "app_update_discovery" && typeof result.version === "string") {
    safe.version = result.version.slice(0, 40);
  }
  if (stage === "fcm_delivery" && result.legacyFirestoreScan === false) {
    safe.legacyFirestoreScan = false;
  }
  return Object.keys(safe).length ? safe : null;
}

async function runPushCycle(env, storage) {
  const operations = {
    blogger_discovery: () => pollBlogger(env, storage),
    link_update_discovery: () => pollLinkUpdates(env, storage),
    app_update_discovery: () => pollAppUpdate(env, storage),
    fcm_delivery: () => deliverPending(env, storage)
  };
  const names = Object.keys(operations);
  const now = Date.now();
  if (storage) {
    await storage.delete("firestoreBackoffUntil");
    await storage.delete("firestoreBackoffNoticeAt");
    const previousBuild = await storage.get("notificationWorkerBuild");
    if (previousBuild !== WORKER_BUILD_ID) {
      await storage.put("notificationWorkerBuild", WORKER_BUILD_ID);
      // One-time maintenance for this exact build: discard only queued FCM
      // delivery work so the next live-post test starts with an empty queue.
      // A durable marker prevents this cleanup from running again on restarts.
      const clearedForBuild = await storage.get("pendingPushQueueClearedBuild");
      if (clearedForBuild !== CLEAR_PENDING_QUEUE_BUILD_ID) {
        const clearedCount = await clearPendingPushQueue(storage);
        await storage.put("pendingPushQueueClearedBuild", CLEAR_PENDING_QUEUE_BUILD_ID);
        console.warn("MARCO one-time pending FCM queue cleanup complete", JSON.stringify({ build: CLEAR_PENDING_QUEUE_BUILD_ID, clearedCount }));
      }
      // Reset only the FCM stage circuit breaker; retain cooldowns for every
      // unrelated Firestore stage.
      await storage.delete("firestoreStageBackoffUntil:fcm_delivery");
      await storage.put("firestoreStageQuotaFailures:fcm_delivery", 0);
      const previousFailures = await storage.get("lastStageFailures") || {};
      delete previousFailures.fcm_delivery;
      await storage.put("lastStageFailures", previousFailures);
      console.info("MARCO notification worker build changed; reset legacy FCM scan backoff for the Durable Object queue");
    }
  }

  // Keep discovery isolated, but give FCM three slots in every six alarms so
  // newly queued notifications are delivered promptly without letting a
  // large Blogger scan starve Android push delivery.
  const stageSequence = [
    "blogger_discovery", "fcm_delivery",
    "link_update_discovery", "fcm_delivery",
    "app_update_discovery", "fcm_delivery"
  ];
  const cursor = storage ? Number(await storage.get("pushStageCursor") || 0) : 0;
  const stageName = stageSequence[((cursor % stageSequence.length) + stageSequence.length) % stageSequence.length];
  // FCM now receives a slot every two alarms (~20 seconds); discovery stages
  // retain their own isolated slots and quota backoffs.
  if (storage) await storage.put("pushStageCursor", (cursor + 1) % stageSequence.length);
  const backoffUntil = storage
    ? Number(await storage.get("firestoreStageBackoffUntil:" + stageName) || 0)
    : 0;
  let stageResult;
  console.info("MARCO push stage selected", JSON.stringify({ stage: stageName, cursor, nextStage: stageSequence[(cursor + 1) % stageSequence.length] }));
  if (backoffUntil > now) {
    stageResult = { ok: false, skipped: "stage_quota_backoff", retryAt: new Date(backoffUntil).toISOString() };
  } else {
    // Do not gate a selected stage on its previous success timestamp. The
    // round-robin cursor already enforces the cadence; a stale stageSuccess
    // value must never suppress the FCM delivery slot.
    const startedAt = Date.now();
    try {
      const result = await operations[stageName]();
      stageResult = { ok: true, durationMs: Date.now() - startedAt, result };
      console.log("MARCO push stage complete", JSON.stringify({ stage: stageName, durationMs: Date.now() - startedAt, result }));
      if (storage) {
        await storage.put("stageSuccess:" + stageName, Date.now());
        await storage.put("firestoreStageQuotaFailures:" + stageName, 0);
        await storage.delete("firestoreStageBackoffUntil:" + stageName);
      }
    } catch (error) {
      const message = error?.message || String(error);
      stageResult = { ok: false, durationMs: Date.now() - startedAt, error: message, diagnostic: {
        httpStatus: Number(error?.httpStatus || 0),
        firestoreStatus: String(error?.firestoreStatus || "").slice(0, 80),
        firestoreMessage: String(error?.firestoreMessage || "").slice(0, 240),
        firestoreReason: String(error?.firestoreReason || "").slice(0, 100),
        bloggerRequestUrl: String(error?.bloggerRequestUrl || "").slice(0, 1000),
        bloggerResponseBody: String(error?.bloggerResponseBody || "").slice(0, 1800)
      } };
      console.error("MARCO push stage failed", JSON.stringify({ stage: stageName, durationMs: Date.now() - startedAt, error: message, stack: error?.stack || "" }));
      if (isFirestoreQuotaError(message) && storage) {
        const key = "firestoreStageQuotaFailures:" + stageName;
        const failures = Math.min(8, Number(await storage.get(key) || 0) + 1);
        const retryAt = Date.now() + firestoreQuotaBackoffMs(failures);
        await storage.put(key, failures);
        await storage.put("firestoreStageBackoffUntil:" + stageName, retryAt);
        console.warn("MARCO Firestore stage quota backoff opened", JSON.stringify({
          stage: stageName, failures, retryAt: new Date(retryAt).toISOString()
        }));
      }
    }
  }

  const at = new Date().toISOString();
  const lastStageFailures = storage ? (await storage.get("lastStageFailures") || {}) : {};
  if (!stageResult.ok && !stageResult.skipped) {
    lastStageFailures[stageName] = {
      at,
      error: String(stageResult.error || "unknown").replace(/Bearer\\s+[^\\s]+/gi, "Bearer [redacted]").slice(0, 300),
      ...(stageResult.diagnostic || {})
    };
  } else if (stageResult.ok && !stageResult.skipped) {
    delete lastStageFailures[stageName];
  }
  const stageSummary = {
    at,
    ok: stageResult.ok,
    skipped: stageResult.skipped || "",
    retryAt: stageResult.retryAt || "",
    error: stageResult.error ? String(stageResult.error).split(":")[0].slice(0, 80) : "",
    result: safeStageResultSummary(stageName, stageResult.result)
  };
  const previousStageResults = storage ? (await storage.get("lastStageResults") || {}) : {};
  previousStageResults[stageName] = stageSummary;
  const cycleSummary = { at, stages: { [stageName]: stageSummary } };
  if (storage) {
    await storage.put("lastCycleSummary", cycleSummary);
    await storage.put("lastStageResults", previousStageResults);
    await storage.put("lastStageFailures", lastStageFailures);
  }
  console.log("MARCO push cycle complete", JSON.stringify({ [stageName]: stageResult }));
  return { [stageName]: stageResult };
}

async function startNotificationPoller(env) {
  const id = env.POLLERS.idFromName("marco-rx6-global");
  const stub = env.POLLERS.get(id);
  const response = await stub.fetch("https://poller/start", { method: "POST" });
  if (!response.ok) throw new Error("Unable to start notification poller: " + response.status);
}

export class NotificationPoller {
  constructor(ctx, env) { this.ctx = ctx; this.env = env; }

  async fetch(request) {
    const url = new URL(request.url);
    if (request.method === "POST" && url.pathname === "/dispatch") {
      let body = {};
      try { body = await request.json(); } catch { }
      const actorUid = String(body.actorUid || "");
      const recipientUid = String(body.recipientUid || "");
      const notificationIds = Array.isArray(body.notificationIds) ? body.notificationIds.map(String) : [];
      if (!actorUid || actorUid.length > 128 || !recipientUid || recipientUid.length > 128 ||
          notificationIds.length < 1 || notificationIds.length > 30 ||
          notificationIds.some(id => !/^[A-Za-z0-9_-]{1,150}$/.test(id))) {
        return Response.json({ ok: false, error: "invalid_dispatch_request" }, { status: 400 });
      }
      try {
        const result = await dispatchClientNotifications(this.env, this.ctx.storage, actorUid, recipientUid, notificationIds);
        return Response.json({ ok: true, ...result });
      } catch (error) {
        console.error("MARCO authenticated notification dispatch failed", JSON.stringify({
          actorUidPresent: Boolean(actorUid), recipientUidPresent: Boolean(recipientUid),
          error: String(error?.message || error).split(":")[0].slice(0, 100)
        }));
        return Response.json({ ok: false, error: "notification_dispatch_failed" }, { status: 502 });
      }
    }
    if (request.method === "POST" && url.pathname === "/push-test") {
      let body = {};
      try { body = await request.json(); } catch { }
      const uid = String(body.uid || "");
      const fcmToken = String(body.fcmToken || "");
      if (!uid || uid.length > 128) return Response.json({ ok: false, error: "invalid_user" }, { status: 400 });
      if (fcmToken.length < 20 || fcmToken.length > 4096) return Response.json({ ok: false, error: "invalid_direct_fcm_token" }, { status: 400 });
      return sendDirectPushTest(new Request("https://internal/push-test", { method: "POST" }), this.env, this.ctx.storage, uid, fcmToken);
    }
    if (request.method === "GET" && url.pathname === "/status") {
      const alarm = await this.ctx.storage.getAlarm();
      const stageBackoff = {};
      const stageFailures = await this.ctx.storage.get("lastStageFailures") || {};
      for (const stage of ["blogger_discovery", "link_update_discovery", "app_update_discovery", "fcm_delivery"]) {
        const until = Number(await this.ctx.storage.get("firestoreStageBackoffUntil:" + stage) || 0);
        const failureCount = Number(await this.ctx.storage.get("firestoreStageQuotaFailures:" + stage) || 0);
        const failureMessage = String(stageFailures[stage]?.error || "");
        if (until > Date.now() || failureCount > 0) {
          stageBackoff[stage] = {
            failures: failureCount,
            retryAt: until > 0 ? new Date(until).toISOString() : "",
            reason: /429|RESOURCE_EXHAUSTED|Quota exceeded/i.test(failureMessage)
              ? firestoreQuotaFailureKind(failureMessage)
              : stageFailures[stage] ? "stage_failure" : ""
          };
        }
      }
      const pendingPushQueue = await this.ctx.storage.list({ prefix: PENDING_PUSH_QUEUE_PREFIX, limit: 1000 });
      const pendingPushQueueItems = [...pendingPushQueue.values()];
      const pendingPushQueueReadyCount = pendingPushQueueItems.filter(item => isPendingPushReady(item)).length;
      const pendingPushQueueStagedCount = pendingPushQueueItems.filter(item =>
        item?.notification && item.ready === false
      ).length;
      const audience = await this.ctx.storage.get("deviceAudience:v1") || null;
      const failures = await this.ctx.storage.get("lastStageFailures") || {};
      const cycle = await this.ctx.storage.get("lastCycleSummary") || null;
      const stageResults = await this.ctx.storage.get("lastStageResults") || {};
      const bloggerGapCheckpoint = await this.ctx.storage.get("bloggerCursorGap:v1") || null;
      const cycleError = await this.ctx.storage.get("lastCycleError") || null;
      const lastFcmDelivery = await this.ctx.storage.get("lastFcmDeliveryDiagnostic") || null;
      const safeLastFcmDelivery = lastFcmDelivery ? {
        at: lastFcmDelivery.at || "",
        type: lastFcmDelivery.type || "unknown",
        deviceCount: Number(lastFcmDelivery.deviceCount || 0),
        acceptedCount: Number(lastFcmDelivery.acceptedCount || 0),
        rejectedCount: Number(lastFcmDelivery.rejectedCount || 0),
        unregisteredCount: Number(lastFcmDelivery.unregisteredCount || 0),
        newestRegisteredDevice: lastFcmDelivery.newestRegisteredDevice || "unknown",
        newestDeviceUpdatedAt: lastFcmDelivery.newestDeviceUpdatedAt || ""
      } : null;
      const safeFailures = Object.fromEntries(Object.entries(failures).map(([stage, value]) => {
        const rawError = String(value?.error || "");
        const quota = /429|RESOURCE_EXHAUSTED|Quota exceeded/i.test(rawError) || Number(value?.httpStatus) === 429;
        return [stage, {
          at: value?.at || "",
          error: safeStageErrorCode(rawError),
          ...(value?.httpStatus ? { httpStatus: Number(value.httpStatus) } : {}),
          ...(value?.firestoreStatus ? { firestoreStatus: String(value.firestoreStatus).slice(0, 80) } : {}),
          ...(value?.firestoreMessage ? { firestoreMessage: String(value.firestoreMessage).slice(0, 240) } : {}),
          ...(value?.firestoreReason ? { firestoreReason: String(value.firestoreReason).slice(0, 100) } : {}),
          ...(stage === "blogger_discovery" && value?.bloggerRequestUrl
            ? { bloggerRequestUrl: String(value.bloggerRequestUrl).slice(0, 1000) } : {}),
          ...(stage === "blogger_discovery" && value?.bloggerResponseBody
            ? { bloggerResponseBody: String(value.bloggerResponseBody).slice(0, 1800) } : {})
        }];
      }));
      const safeStages = cycle?.stages ? Object.fromEntries(Object.entries(cycle.stages).map(([stage, value]) => [
        stage,
        {
          ok: Boolean(value?.ok),
          skipped: Boolean(value?.skipped),
          error: value?.error ? "stage_failure" : "",
          result: safeStageResultSummary(stage, value?.result)
        }
      ])) : null;
      return Response.json({
        started: Boolean(await this.ctx.storage.get("started")),
        lastTick: await this.ctx.storage.get("lastTick") || 0,
        nextAlarm: alarm || 0,
        stageBackoff,
        pendingPushQueueCount: pendingPushQueue.size,
        pendingPushQueueReadyCount,
        pendingPushQueueStagedCount,
        pendingPushQueueClearedBuild: await this.ctx.storage.get("pendingPushQueueClearedBuild") || "",
        bloggerGapCheckpoint: bloggerGapCheckpoint ? { active: true, nextStartIndex: Number(bloggerGapCheckpoint.nextStartIndex || 1), scannedPosts: Number(bloggerGapCheckpoint.scannedPosts || 0), hasCursorId: Boolean(bloggerGapCheckpoint.cursorId), hasUpperBound: Boolean(bloggerGapCheckpoint.upperBoundId), hasPreviousPageAnchor: Boolean(bloggerGapCheckpoint.previousPageLastId) } : { active: false },
        // Never expose FCM tokens, Firebase user IDs, or raw backend errors through public health.
        deviceAudience: audience ? {
          deviceDocs: audience.deviceDocs || 0,
          devicesWithToken: audience.devicesWithToken || 0,
          appUpdateUsers: Array.isArray(audience.appUpdateUsers) ? audience.appUpdateUsers.length : 0,
          blogUsers: Array.isArray(audience.blogUsers) ? audience.blogUsers.length : 0,
          stale: Boolean(audience.stale),
          expiresAt: audience.expiresAt || 0
        } : null,
        lastStageFailures: safeFailures,
        lastCycle: cycle ? { at: cycle.at || "", stages: safeStages } : null,
        lastStageResults: Object.fromEntries(Object.entries(stageResults).map(([stage, value]) => [
          stage,
          {
            at: value?.at || "",
            ok: Boolean(value?.ok),
            skipped: Boolean(value?.skipped),
            error: safeStageErrorCode(value?.error || ""),
            result: value?.result || null
          }
        ])),
        lastCycleError: cycleError ? { at: cycleError.at || "", error: "cycle_failure" } : null,
        lastFcmDelivery: safeLastFcmDelivery
      });
    }
    if (request.method !== "POST" || url.pathname !== "/start") {
      return new Response("Not found", { status: 404 });
    }
    const started = await this.ctx.storage.get("started");
    const lastTick = await this.ctx.storage.get("lastTick");
    const alarm = await this.ctx.storage.getAlarm();
    if (!started || (!alarm && (!lastTick || Date.now() - lastTick > 180_000))) {
      await this.ctx.storage.put("started", true);
      await this.ctx.storage.setAlarm(Date.now() + 1_000);
    }
    return Response.json({ ok: true, intervalSeconds: PUSH_TIMING.alarmMs / 1000, alarmScheduled: true });
  }

  async alarm() {
    const cycleStartedAt = Date.now();
    await this.ctx.storage.put("lastTick", cycleStartedAt);
    try {
      await runPushCycle(this.env, this.ctx.storage);
    } catch (error) {
      const message = error?.message || String(error);
      console.error("MARCO fast notification cycle failed:", message);
      await this.ctx.storage.put("lastCycleError", {
        at: new Date().toISOString(),
        error: message.split(":")[0].slice(0, 100)
      });
    } finally {
      // Keep the start-to-start cadence near ten seconds without overlapping
      // cycles. If a cycle runs long, resume one second after it completes.
      const nextAlarm = Math.max(Date.now() + 1_000, cycleStartedAt + PUSH_TIMING.alarmMs);
      await this.ctx.storage.setAlarm(nextAlarm);
    }
  }
}

export default {
  async fetch(request, env) { return handleRequest(request, env); },
  async scheduled(_event, env, ctx) {
    ctx.waitUntil(startNotificationPoller(env).catch(error => {
      console.error("Unable to start MARCO notification poller:", error?.message || String(error));
    }));
  }
};
