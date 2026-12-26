# Play Store readiness — gaps list (audit batch 16, 2026-12-25;
re-checked batch 25 against 0.99.39 and again in batch 27
against 0.99.41 and in batch 28 against 0.99.42,
every gap below still stands)

Report only: nothing here has been submitted, and Prizora is still
sideload-only with in-app updates from GitHub Releases. This is the
honest list of what stands between the current APK and a Play
listing, roughly in the order Play would refuse things.

## Blockers (Play would reject the upload or the review)

1. **targetSdk 34 → 36.** Since 2026-08-31, new phone/tablet apps
   and updates must target Android 16 (API 36); the extension window
   closed 2026-11-01. Prizora targets 34 (minSdk 26 is fine). The
   bump is not just a number: it needs the SDK 36 platform and newer
   build-tools in `toolchain/`, plus a behaviour pass for the
   Android 15/16 changes that switch on with the target — edge-to-
   edge enforcement, predictive back (the app overrides
   `onBackPressed`), foreground-service and media-projection rules,
   exact-alarm and notification changes, and 16 KB page sizes
   (Prizora ships no native code, so that one should be free).
   Every one of those needs a phone check before it ships, exactly
   like any other release.
2. **App bundle, not APK.** Play takes an `.aab`. The manual
   aapt2 → javac → d8 pipeline would need a bundle step
   (bundletool), and Play App Signing would hold the real signing
   key while the current key becomes the upload key. The current
   keystore is a debug-style key; that is survivable as an upload
   key, but it must be decided before the first upload, because
   the Play signing key is effectively permanent. Note the split
   this creates: a Play build and a GitHub build signed by
   different keys cannot update each other, so the two channels
   would need to be told apart plainly in the app.
3. **Self-update must go (Play build).** `REQUEST_INSTALL_PACKAGES`
   plus downloading an APK from GitHub is exactly what Play's
   device-and-network-abuse policy forbids for Play-distributed
   apps: updates come through Play or not at all. A Play flavour
   needs the permission, the updater UI and the update provider
   removed or disabled, not just hidden.
4. **Sensitive-permission declarations.** Each of these needs a
   Permissions Declaration Form with a core-functionality case and
   a demo video, and some are only allowed for particular roles:
   - `READ_SMS` / `READ_CALL_LOG` — restricted to the registered
     default SMS/Phone/**Assistant** handler (or a listed
     exception). Prizora can be the default assistant, but the
     phone-access switches also work when it is not, which is the
     part Play is likely to refuse. Expect to either gate those
     two switches on actually being the default assistant, or drop
     them from a Play build.
   - Accessibility service (`canRetrieveWindowContent`,
     `canPerformGestures`) — declaration plus prominent in-app
     disclosure and consent before the user is sent to Android's
     settings; Prizora is not an accessibility tool, so the
     `isAccessibilityTool` claim must stay false and the case is
     "user-asked screen reading and confirmed taps".
   - `PACKAGE_USAGE_STATS`, notification-listener access, and the
     `mediaProjection` foreground-service type — each has its own
     declaration (the FGS one wants a video of the Circle to Ask
     flow).
   - Precise location, contacts, calendar, camera, microphone —
     ordinary dangerous permissions, but each still has to be
     necessary for a promoted feature and asked in context.
5. **Data safety form + privacy policy URL.** Both are mandatory,
   and Prizora's honest answers are unusual: there is no Prizora
   server and no account, but chat text, photos, files, and (only
   when switched on and asked about) calendar/contacts/texts/call
   log/location/notifications/screen text are sent to whichever
   provider, search service, plugin/MCP server or voice server the
   user configured. That is "shared with third parties" in Play's
   terms even though the user chose the third party, and every
   data type above needs its row, its purpose, and whether it is
   optional. A public privacy-policy page saying the same in plain
   words has to exist at a stable URL. "No tracking" in the
   listing must match the form exactly. Batch 22 wrote the draft
   policy, the form answers and the full network inventory they
   rest on (`docs/PRIVACY_AND_DATA_SAFETY.md`); what remains is
   hosting it at a stable URL with a contact address and effective
   date, and re-checking Play's current type list at submission.
6. **AI-generated content policy.** A chat app that shows model
   output needs an in-app way to report offensive generated
   content without leaving the app, and the listing/content-rating
   answers have to reflect that output is not moderated by
   Prizora. There is currently no report affordance.

## Needed before a listing could go live

7. **Developer account + closed testing.** A personal Play
   developer account must run a closed test with at least 12
   testers opted in for 14 continuous days before production
   access, plus identity verification. Budget real calendar time
   for this; it cannot be rushed at the end.
8. **Store listing assets.** Current screenshots (the README ones
   are labelled as an older version), a feature graphic, short and
   full descriptions, category, contact email, and the content-
   rating questionnaire. The 512px icon exists.
9. **`usesCleartextTraffic="true"`** is deliberate (the user's own
   home servers are plain http), but expect review questions; the
   listing and privacy policy should explain local-network http
   before a reviewer has to guess. A network-security-config that
   scopes cleartext as narrowly as a bring-your-own-server app
   allows would help the case.
10. **Licence.** No licence has been chosen (README says all
    rights reserved). That is fine for Play, but decide before
    inviting outside testers or contributors, because changing it
    later only applies going forward. No third-party code, fonts
    or artwork is bundled, so there is no attribution debt either
    way; brand marks are original glyphs, and provider names in
    the listing must stay nominative ("works with …"), never
    implying endorsement.

## Already in good shape

- No ads, no analytics, no third-party SDKs or libraries at all —
  the data-safety form has no SDK rows to chase.
- `allowBackup="false"`, no `QUERY_ALL_PACKAGES`, no all-files
  access, no background location, no exact-alarm permission.
- Every sensitive switch starts off and is re-checked at read
  time, which is the story the declaration forms want to hear.
- Reproducible builds and a single-file UI make review builds
  easy to reason about.

## Suggested order, if Play is ever wanted

Target-SDK bump with a full phone pass → Play flavour without
self-update (and with SMS/call-log gated or dropped) → privacy
policy page + data-safety draft → declaration videos → closed
test with real testers → listing. None of this is started; the
sideload channel remains the supported one.
