# MARCO RX6 Notification System Rebuild

Status: implementation in progress. The existing notification path remains active until the replacement passes its acceptance tests.

## Scope

Rebuild the notification delivery and event-discovery layer as one event-driven pipeline. Do not replace Firebase Authentication, Firestore, FCM credentials, account/device identity, or the existing mandatory-update UI.

Supported event types:
- `blog_game`: newly published Blogger game posts.
- `link_update`: changed download links on an existing Blogger post.
- `app_update`: newly available public application releases.
- `app_update_required`: release policy says an installed app version must be blocked until updated.
- Existing social/system notification types already stored under each user's notification inbox.

## Required architecture

1. **Event discovery**
   - Blogger new-post discovery has a durable cursor and a first-run baseline.
   - Link discovery compares normalized download-link sets per Blogger post. Empty/partial feed parses must never overwrite a known-good snapshot or generate false updates.
   - Release discovery reads the public releases source and separates ordinary release announcements from mandatory minimum-version policy.
   - Discovery checkpoints advance only after the event and its recipient fan-out have been durably accepted.

2. **Canonical event**
   - Every event has a stable `eventId`, `type`, `createdAt`, title/body, source identity, and optional deep-link/update metadata.
   - Recipient notification document IDs are deterministic from `uid + eventId`.
   - One event is the source of truth for both the Firestore inbox item and its FCM delivery job.
   - Duplicate discovery, retries, multiple registered devices, and multiple user accounts on one installation must not create repeated visible alerts.

3. **Recipient and device delivery**
   - Respect per-user preferences for blog/link notifications and app-update notifications.
   - Deliver independently per registered device; isolate invalid tokens and transient failures.
   - Use bounded batches, retry with backoff, and dead-letter/terminal diagnostics after the configured attempt limit.
   - Do not use unbounded collection-group scans or repeatedly query Firestore in ways that exhaust read quota.
   - An FCM HTTP acceptance is not reported as device display confirmation.

4. **Android**
   - Keep data payload fields string-only and include a notification fallback for background display.
   - Foreground and background notification handling use the same event identity and dedupe policy.
   - Tapping blog/link notifications opens the relevant game/post; app-update announcements open the official download page.
   - The app's existing startup gate and cached mandatory-update dialog remain authoritative for blocking access. A push is only a prompt; mandatory enforcement must still work if push is missed or notifications are disabled.

5. **Mandatory update**
   - Preserve the current signed/validated update metadata path and official download-host validation.
   - A server-defined minimum supported version/versionCode must be checked during startup before the library is rendered.
   - If the installed version is below the minimum, persist the required state and show the existing non-dismissible mandatory update flow.
   - Ordinary app-update announcements must never accidentally become mandatory updates.

6. **Diagnostics**
   - Expose safe counts and timestamps for each discovery stage, event creation, queue depth, delivery outcomes, retries, invalid tokens, and last error category. The public `/health` response now includes an allowlisted summary of the most recent stage result (scan counts, changed posts, queued events, and FCM outcomes) while excluding raw URLs, user IDs, tokens, and arbitrary result fields.
   - Never expose FCM tokens, Firebase UIDs, service-account data, or raw authorization details publicly.
   - Distinguish queued, FCM-accepted, device-received (only when evidenced), and Android-notification-posted states.

## Rollout and safety

- Backup branch created before changes: `backup/before-notification-rebuild-2027-01-02`.
- Keep the current worker and Android paths available while the new pipeline is tested.
- Do not clear the live pending queue as part of rollout.
- Do not change Firebase rules, secrets, app identity, or the public release repository.
- Switch discovery/delivery over only after unit tests and a real-device acceptance test pass.
- Preserve the stable-release guard: production release publication requires `[publish-release]` in the commit message.

## Acceptance tests

- New Blogger post creates exactly one inbox event per opted-in account and one logical alert per installation.
- Editing only download URLs creates one link-update event and the new link opens correctly.
- Repeated feed scans and worker restarts do not duplicate notifications or lose unprocessed events.
- Ordinary app release creates an update announcement.
- A release with a higher minimum supported version blocks an older installation before library rendering, even with push disabled/offline during release.
- A current installation is not blocked by an ordinary release.
- FCM transient errors retry without losing the Firestore inbox item; unregistered tokens are isolated.
- Direct FCM smoke test and real event tests report acceptance separately from actual Android display.


## Release update policy

The website update API now distinguishes ordinary announcements from mandatory updates:
- Ordinary stable release: no mandatory marker. The Worker sends the normal `app_update` notification; the app does not block entry.
- Mandatory stable release: include `Mandatory-Update: true` (or `[MANDATORY_UPDATE]`) in the GitHub Release body.
- The release's `Version code: N` is used as the minimum required versionCode for a mandatory release unless an explicit `Minimum version code: N` is supplied.
- The Android startup gate compares the installed `BuildConfig.VERSION_CODE` against that minimum and uses the existing non-dismissible update screen. It remains enforced from cached state if the network or push notification is unavailable.
- Do not add the mandatory marker to an ordinary release. Removing the marker from a later stable release clears the mandatory gate on the next successful metadata check.


### Durable queue staging (v8-98)

New notification delivery keys are staged in Durable Object storage with ready=false before the Firestore inbox create is attempted. The FCM drain ignores staged records until Firestore confirms that the inbox document was created or already exists; it then activates the same deterministic queue key.

This closes the crash window where a Firestore notification could be created successfully but the worker could stop before copying it into the FCM queue. If the process stops before confirmation, Blogger/link/app-update discovery retries the same deterministic event and activates the staged key after Firestore confirms the existing document. Legacy queue records without a ready property remain eligible, and the live queue is not cleared.


Recovery also distinguishes a previously staged event from an unrelated pre-existing Firestore duplicate. Only a previously staged event can be reactivated after an ALREADY_EXISTS response; a new temporary stage for an old duplicate is discarded, preventing duplicate push replay after a successful earlier delivery.

### Authenticated dispatch for client-created notifications (v8-99)

Some existing inbox events are created by the Android client rather than Blogger/release discovery: `game`, `follow`, and `message`. After the Firestore batch commits, the app sends the exact recipient UID and notification document IDs to `POST /v1/notifications/dispatch` with its Firebase ID token.

The Worker verifies the Firebase token, reads each exact Firestore document using the trusted service account, and checks that:
- The document path belongs to the supplied recipient.
- The stored actor UID matches the authenticated Firebase UID.
- Only the supported client-created event types are accepted; self-created `game` events must target the same account, while `follow` and `message` events must target another account.

Accepted documents enter the same durable FCM queue. The Durable Object alarm remains the single sender, avoiding a race between request-time sends and scheduled queue draining. Repeated dispatch requests reuse the same queue key and the Firestore `pushStatus` state; per-device delivery receipts continue to suppress duplicate sends. This path does not require a collection-group scan. The FCM Android notification also receives a stable event tag: the same Blogger post, link-update event, or app version replaces its prior tray entry when multiple Firebase accounts/tokens on one phone receive the same logical event. Social events retain their own notification identity.

### Durable Android dispatch handoff

The Android client now persists client-created notification dispatch requests as unique WorkManager jobs after the Firestore batch commits. Each job contains only the actor UID, recipient UID, and exact notification document IDs; it does not duplicate or rewrite inbox content.

- Jobs require network connectivity and use exponential backoff, surviving process death and device restarts.
- The handoff facade does not depend on the current sign-in session: it always persists the original actor/recipient/document IDs after the inbox commit. The worker obtains a Firebase ID token at execution time, verifies that the currently signed-in account is still the original actor, and never dispatches under a different account. If the original actor is signed out or another account is active, the job remains pending with WorkManager backoff instead of being silently discarded.
- A 401/403 response triggers one forced token refresh before retry. Transient HTTP/network failures and malformed/incomplete success responses are retried by WorkManager. A valid response is checked against every requested notification ID and its accepted/skipped/rejected counts; permanent `rejected`/`not_found` results are logged and not retried forever, while successfully queued items remain in the server's durable queue.
- Work is chunked to at most 30 notification IDs and uniquely keyed, so repeated scheduling does not create duplicate work.
- WorkManager remains lazily initialized to preserve the app's existing startup behavior.

This closes the prior in-memory-only retry gap for follow, message, and game notifications. It does not claim that FCM acceptance proves Android displayed the notification; real-device display remains an acceptance test.


## Blogger cursor-gap recovery (v8-104)

- Blogger discovery now explicitly requests `orderby=published`, so edits to older posts do not reorder pages during cursor recovery.
- When the saved post ID is outside the first four feed pages, the Worker stores a durable `bloggerCursorGap:v1` checkpoint with the original cursor, a fixed publication-date window, the upper-bound post, the next page index, and the previous-page anchor.
- The checkpoint resumes across alarm cycles, validates the prior-page anchor, and restarts the bounded scan if the page sequence changes. Newly published posts fall outside the fixed upper bound and therefore do not shift the active scan.
- Each page is queued before its checkpoint advances. Notification IDs remain deterministic, so a retry after a crash is safe against duplicate Firestore notification documents and repeated FCM delivery.
- The saved Blogger cursor advances only after the old cursor is found or the bounded range is exhausted. If the saved cursor timestamp is ahead of the upper bound, the checkpoint remains active and health diagnostics report `cursorTimestampAhead` rather than silently advancing.
- Public health now includes the previously persisted per-stage results, allowing Blogger discovery and FCM delivery to be diagnosed independently.
