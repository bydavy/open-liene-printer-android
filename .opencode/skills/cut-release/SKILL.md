---
name: cut-release
description: Cut a new release of open-liene-printer-android — the tag-driven GitHub release plus the optional Play upload. Use when asked to release, publish a version, tag, or ship a new version of the app.
---

# Cutting a release

Releases are tag-driven: pushing `vMAJOR.MINOR.PATCH` runs the
**Release Android AAB and APK** workflow, which builds the signed APK/AAB
with SHA-256 files, publishes the GitHub release, and — only when the repo
variable `PLAY_UPLOAD_ENABLED` is `true` — uploads the AAB to the Play
production track.

## Pre-flight

1. `main` is green on Android CI and pushed.
2. CHANGELOG.md has a `## [X.Y.Z] - YYYY-MM-DD` entry (keep-a-changelog
   style) describing the release.
3. Signing secrets exist — `gh secret list` shows `LIENE_KEYSTORE_BASE64`,
   `LIENE_KEYSTORE_PASSWORD`, `LIENE_KEY_ALIAS`, `LIENE_KEY_PASSWORD`. If
   missing, set them from `~/.android-keystores/` following
   docs/play-store-submission.md. Never print secret values.
4. Version rules: `versionName` must be MAJOR.MINOR.PATCH with minor/patch
   ≤ 99; versionCode is derived (major*10000 + minor*100 + patch) and must
   stay monotonic.

## Procedure

```sh
git checkout main && git pull
# commit the changelog entry if needed, then:
git tag -a vX.Y.Z -m "Release vX.Y.Z"
git push origin vX.Y.Z
gh run list --workflow "Release Android AAB and APK" --limit 1
gh run watch <run-id> --exit-status --compact
gh release view vX.Y.Z   # confirm APK + AAB + .sha256 assets
```

## Failure modes

- Build fails with "LIENE_KEYSTORE_BASE64 is not set" → secrets missing or
  wrong. Fix, then delete the tag locally and remotely
  (`git tag -d vX.Y.Z`, `git push origin :refs/tags/vX.Y.Z`), re-tag, and
  re-push.
- The `play` job is skipped → expected while `PLAY_UPLOAD_ENABLED` is unset.
- The first-ever Play release cannot be automated (the Play API cannot
  create the app): follow docs/play-store-submission.md and upload the AAB
  manually; afterwards set `PLAY_UPLOAD_ENABLED=true` for automatic
  production uploads.