# MARCO RX6 release publishing

## Repositories

- Source and Android build: `XPANGWAN/Marco-RX6`
- Public signed APK releases: `XPANGWAN/MARCO-RX6-RELEASES`
- Public download website: `https://marcorx6app.dpdns.org/#download`

The source repository remains unchanged in visibility until the migration has been tested. The release repository contains only the official distribution guide, rights notice, and signed release assets.

## One-time GitHub Actions credential

The source repository workflow needs a narrowly scoped token because the default `GITHUB_TOKEN` cannot publish releases into a different repository.

Create a fine-grained personal access token:

1. Resource owner: `XPANGWAN`.
2. Repository access: only `MARCO-RX6-RELEASES`.
3. Repository permissions: `Contents: Read and write`.
4. Add it to `XPANGWAN/Marco-RX6` under **Settings → Secrets and variables → Actions** as `MARCO_RELEASES_TOKEN`.

Never commit the token or paste it into chat. It is not an APK signing key and must not be reused for unrelated repositories.

## Release flow

On a successful push to `main`, the Android workflow runs unit tests, lint, signed ARM64/ARM32/Universal builds, signing-certificate checks, and native payload-integrity checks. It then creates or updates the matching stable GitHub Release in `MARCO-RX6-RELEASES`, including the three APK variants and release notes.

The release notes must include a line such as `Version code: 105`; the website uses it to expose the version code in its update metadata.

The website update API and APK redirect endpoint prefer the dedicated releases repository. They retain the original source repository as a temporary fallback until the first stable release is present in the new repository. The notification Worker follows the same feed order, preserving the existing FCM pipeline and app-update cursor.

## Rollout order

1. Configure `MARCO_RELEASES_TOKEN` in the source repository.
2. Validate and merge the source publishing and Worker changes.
3. Merge the source publishing changes only after the secret is configured. The normal `main` build will publish the currently configured stable version (currently 8.87) into `MARCO-RX6-RELEASES`; if that build does not run, use **Seed MARCO RX6 releases repository** as a one-time fallback.
4. Confirm the initial release is present in `MARCO-RX6-RELEASES` with all three APK assets and SHA-256 digests.
5. Validate and deploy the website API changes.
6. Confirm the Worker reads the same initial tag without sending a duplicate update alert, then detects a later new tag through the existing FCM app-update pipeline.
7. Test update metadata, each APK redirect, and mandatory update behavior on a real device.
8. Only after successful end-to-end testing, change the source repository visibility to Private.

The existing Android package ID, signing certificate, Firebase project, website design, FCM configuration, and mandatory update UI must remain unchanged.
