# Known limits and remaining risks

Updated in search audit round 17 (2026-12-26), against Prizora
0.99.78. This is the one list of everything the deep-audit
batches (0.99.14–0.99.78) left open, each either fixed, written
down here and where a user would meet it, or waiting on a
decision or a real phone. The per-batch detail is in
`CHANGELOG.md`; this file is the summary that stays current.

## Waiting on a real phone (not code)

- **The audit builds are not phone-verified.** 0.99.4–0.99.78
  were verified by the test suite, driven UI tests in a
  headless browser, and code review — not on a physical phone.
  Lifecycle behaviour, safe-area insets, the real keyboard,
  camera preview, themed icon, device-to-device transfer,
  recognizer silence timing, and whether a given phone's
  WebView honours every seal can only be proved there. Until
  then no release is "verified", however green the suite is.
- **A voice server end to end.** The Kokoro setup guide and
  client are tested against fakes; a real server on a real
  home network, and the phone-voice fallback mid-call, still
  need one live run.
- **Made apps (.apk) not yet installed on a real phone.**
  0.99.76 packages and v2-signs on the phone; the produced
  .apks pass the toolchain's apksigner, aapt2 and zipalign in
  the suite, but Android's installer, the install-permission
  flow, and a made app actually running (touch, localStorage,
  back navigation) still need one live run. Every made app
  wears the same prism icon for now; per-app icons are a later
  step. The made-app signing key lives in Prizora's private
  storage: uninstalling Prizora loses it, and made apps then
  cannot be updated in place (they keep working; re-making
  needs an uninstall of the old copy first).
- **Extreme text sizes.** At the largest combined font and
  display scale the composer is cramped but usable (headless
  measurement, batch 20).

## Waiting on a decision

- **Licence.** None chosen; the code is all rights reserved
  by default (README). Deciding later only applies going
  forward.
- **Play Store.** Everything in `docs/PLAY_READINESS.md`
  stands: targetSdk 34 where Play requires 36, an app bundle
  and Play signing, removing self-update from a Play build,
  sensitive-permission declarations (SMS/call log only for
  the default-assistant role is the hard one), a hosted
  privacy policy with contact and effective date, and an
  in-app report path for generated content. None of it is
  started; sideloading is the supported channel.
- **Privacy policy publication.** The draft, data-safety
  answers and network inventory in
  `docs/PRIVACY_AND_DATA_SAFETY.md` are written from the code
  and re-checked in batches 25 and 27, but not hosted at a public URL
  and with no contact address yet.
- **Obfuscation.** Measured and declined for the sideload
  build; revisit only for a Play build or if the source stops
  being public (`docs/OBFUSCATION.md`).
- **Signing key.** One key signs every release and Android
  only accepts updates signed with it. Losing it strands
  installed copies behind an uninstall/reinstall. The build
  refuses to invent a replacement, and the release script
  checks the certificate fingerprint before publishing.

## Known gaps, said plainly

### Memory

- **Every chat is loaded into RAM at startup** and stays resident
  for the session; there is no lazy load or eviction of inactive
  chats yet. 0.99.64 bounded the growth around that (DOM window
  trims as messages append, delete/condense purge render caches,
  memory-pressure trim, pill drops its chat when hidden), but a
  very large chat history still sets a high baseline, and Android
  may not return freed renderer memory to the OS until the app is
  swiped away.

### Connections and models

- **Azure-style addresses** that need an `api-version` query
  parameter are not supported: the query is preserved in
  storage, not sent, so such an address will not answer.
- **Anthropic replies are capped** under an 8192-token reply
  budget, so a very long answer can still cut off and offer
  Continue.
- **Capability detection is partly a name guess.** Where a
  server does not report vision/tools/thinking support,
  Prizora guesses from the model name and can guess wrong.
- **Prompt wording guides, it cannot guarantee.** A small
  local model may ignore system instructions, tool rules or
  the spoken format; the permission sheet and tap-to-confirm
  cards are the real boundaries, not the prompt.
- **The "Now" line trusts the phone clock and time zone.** A
  wrong clock makes "tomorrow at 9" wrong with it, and a
  local time in the DST fall-back overlap is ambiguous; the
  calendar app confirms the final time.

### Web search

- **Search quality is bounded by the service and the model.**
  Relevance filtering, query rewriting and freshness windows
  are heuristics (rounds 2–15): a good source can be dropped,
  a weak one kept, and a small local model can cite loosely
  or ignore the skim order. On the own-service route citations
  are repaired to point at real rows, but whether the cited row truly supports the
  claim is the model's judgement, not something Prizora can
  prove.
- **Credits are counted, not guaranteed.** Tavily usage is
  Prizora's own per-key, per-month count reconciled with the
  service's report and a manual dashboard sync; searches made
  outside Prizora, or a provider counting differently, can
  still make the numbers disagree. Prizora reads no usage for Brave or
  Serper, so no count is shown for them.
- **Provider-side search stays whole.** With Unsloth or
  OpenRouter search the source list is the provider's, capped
  and deduped but not trimmed to cited rows, because the
  citation numbers are theirs.
- **A follow-up the rewrite heuristic picks costs a small
  model call** before
  the search; if it fails or invents entities, Prizora falls
  back to the raw words, which can search worse.
- **Extra searches are guarded, not free.** With your own
  service, searches total at most five per reply including the
  first, and model-chosen extras are refused when they copy
  private or snippet words; each one that runs can spend a
  credit. Provider-side search (Unsloth/OpenRouter) has no
  Prizora-enforced cap — the provider controls it.

### Plugins and previews

- **Tool budget.** One tool definition is capped at 12k
  characters and the offered set at 64k, so with many large
  plugins a wanted tool can be left out until unused ones
  are switched off. The count of dropped tools is shown.
- **Preview DNS.** The sealed preview blocks addresses that
  name the phone, home network or Tailscale, judged by name
  and IP literal. A public name is not DNS-checked, so a
  name that secretly resolves to a private address is a
  known gap; preview only code you are happy to let talk to
  the public internet.
- **Plain http to a public host.** A model or plugin key
  typed for such an address is warned about, then sent if
  you go ahead. The voice-server key is never sent that way.

### Data, backups, downgrades

- **Future fields.** A field from a newer version whose name
  looks like a secret, and an unknown setting value this
  version cannot honour, do not survive a downgrade — the
  first for safety, the second rather than inventing a
  meaning. The secret-name test is a heuristic: a future
  secret under an innocent name (a bare "value") would ride
  through, and a future field over the size cap is dropped.
- **Save verification.** Ordinary chat/core writes verify the
  landed size, not a content hash, so same-length corruption
  is caught only where exact readback guards dropping the
  old copy (photos, imports, snapshots, recovery).
- **No automatic backup.** If the phone is gone and no backup
  was exported, the chats are gone with it. A very large
  backup is one large JSON file, photos included.
- **Keystore fallback.** If a phone's keystore will not work,
  keys are stored unencrypted in Prizora's private storage
  rather than lost, and Settings → Privacy & about says so.
  Chats are in private storage either way, not encrypted;
  anyone holding the unlocked phone can open Prizora as you.

### Everyday behaviour

- **Renderer recovery reloads the page**, so a reply streaming
  at that moment comes back marked interrupted, exactly as
  after Android reclaims the app. Background replies and
  reply notifications likewise only work while Android keeps
  Prizora running.
- **A file still waiting on its big-or-scanned choice** when
  the app is reclaimed is not kept; only attachments already
  staged in the composer are.
- **An ack means accepted, not opened.** When the shell
  confirms a share/save/picker request, it has accepted the
  work; a chooser that then fails to appear is the phone's
  side, and the terminal event still governs completion.
- **Context counts are estimates.** Only the model has its
  exact tokenizer, search results cannot be counted before a
  search runs, and a provider can still refuse a chat as too
  long; Prizora then stops and offers condense or a new chat
  instead of retrying.
- **No wake word, no background listening, no OCR, no
  browser sign-in (OAuth) plugins, no stdio MCP servers** —
  each said where a user would look for it, in the app and
  the README.
- **Performance is profiled, not phone-measured** (batch 26).
  A streaming paint still re-renders the whole live reply
  (its cadence now slows as the reply grows, and paints stop
  while hidden), and native streaming still crosses the
  bridge per socket chunk. The numbers behind those choices
  are desktop profiles of the same code; a very long reply
  on a slow phone will still paint in visible steps.

## Proof limits (what the tests do not prove)

- Chaos/fault-injection tests are seeded and deterministic;
  they are not proof against every Android or WebView
  failure. Flakiness proof is a handful of green runs under
  contention, other time zones and a Turkish locale — not a
  guarantee.
- Static proof cannot see what a user-configured server, or
  the phone's speech/TTS maker, does with what it is sent.
  The network inventory says exactly what leaves; the far
  end's retention is that service's policy.
- Screenshots in the README use demo data and show an older
  version; they are labelled as such.
