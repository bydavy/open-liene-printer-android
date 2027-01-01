# Google Play assets

Everything the Play Console needs (except the contact email and the service
account, which are entered in the Console) lives here.

## Listing

| Field | File / value | Limit |
| --- | --- | --- |
| Title | `play/listing/en-US.md` → Open Liene — Photo Printer | 30 chars (26) |
| Short description | `play/listing/en-US.md` | 80 chars (71) |
| Full description | `play/listing/en-US.md` | 4000 chars (2120) |
| Release notes | `play/listing/en-US.md` | 500 chars (168) |
| Privacy policy | `docs/privacy.md` → `https://bydavy.github.io/open-liene-printer-android/privacy.html` | — |
| Category | Photography | — |

## Graphics

| Asset | File | Spec |
| --- | --- | --- |
| App icon | `play/graphics/icon-512.png` | 512×512, 32-bit RGBA PNG |
| Feature graphic | `play/graphics/feature-graphic-1024x500.png` | 1024×500, 24-bit RGB PNG |
| Phone screenshots | `play/screenshots/01–05*.png` | 1080×2340, 24-bit RGB PNG |

Screenshots are generated from the committed Roborazzi goldens in
`app/src/test/screenshots/`, so they always show the current UI. The 1080×2340
ratio (2.17:1) is within Play's 2.3:1 phone-screenshot limit.

Regenerate everything with:

```sh
./play/graphics/generate-assets.sh
```

This also refreshes `docs/app.png` and `docs/collage.png` for the README.

## Upload order

1. Create the app in Play Console and complete the App content forms.
2. Upload the first AAB manually (see `docs/play-store-submission.md`); this is
   where Play App Signing is configured.
3. Upload the icon, feature graphic, and screenshots under **Store listing**.
4. Paste the title, short description, full description, and release notes.
5. Fill in the contact email field (intentionally not stored in the repo) and
   the privacy-policy URL.
6. Promote the internal release to production, or let the tagged CI workflow
   upload v0.4.0+ to production after the bootstrap release.
