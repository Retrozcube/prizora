# Obfuscation (ProGuard / R8) — decision, batch 21 (2026-12-25;
re-affirmed in the batch 25 final sweep and again in
batch 27 and batch 28 — the measurements below are
the batch 21 ones, on 0.99.34)

**Decision: do not obfuscate. Keep the plain d8 build.**

## Why it was considered

R8 shrinking/obfuscation is the Android default for release
builds, and Prizora's manual aapt2 → javac → d8 pipeline does
none of it: class and method names ship readable in
`classes.dex`.

## What it would actually buy here

Measured, not guessed: the 0.99.34 classes were run through the
R8 already in the toolchain (`cmdline-tools/latest/lib/r8.jar`,
`--release --min-api 26`) with keep rules for the manifest
components and the `@JavascriptInterface` bridge methods.

- `classes.dex`: 579,500 → 486,224 bytes (−93,276, −16%).
- Compressed (the size that rides in the APK): about 27 KB
  smaller, roughly 3.5% of the 762 KB APK. The bundled
  `assets/index.html` is most of the APK and R8 cannot touch it.
- Secrecy: none. The source is public on GitHub, so readable
  names in the dex reveal nothing a reader cannot already see
  in the repository, with comments.
- Speed: no meaningful change expected; the hot paths are the
  WebView, the network and the model, not dex dispatch.

## What it would cost

- **Keep rules that must never be wrong.** 60
  `@JavascriptInterface` methods are called by name from the
  page; every activity, service and provider is named in the
  manifest; the voice-interaction and shortcuts XML name
  classes as strings. A missed rule does not fail the build —
  it fails on the phone, in the assistant or the bridge, which
  is exactly the surface that is hardest to verify without the
  phone in hand. The experiment above kept the bridge names,
  but "kept in the experiment" is not "kept for every future
  method someone adds".
- **A mapping file to keep forever.** Every release would need
  its `mapping.txt` archived and matched to the version, or
  crash reports and stack traces become unreadable.
- **Reproducible builds get harder.** Batch 10 made the same
  source produce the same APK bytes. R8 is deterministic for a
  pinned version, but it is one more tool whose version, flags
  and keep rules every rebuilder must match exactly.
- **Debugging the sideload channel.** Users report problems
  from the same APK that ships; readable names in a log are
  worth more here than 27 KB.

## When to revisit

- A Play build (see `docs/PLAY_READINESS.md`): Play expects an
  app bundle, and R8 shrinking is the normal, supported path
  there, with Play holding the mapping file. Decide it as part
  of that flavour, with its own phone pass.
- If the source ever stops being public.
- If the dex ever grows enough that 16% of it matters more
  than the risks above — it is currently about a third of a
  sub-megabyte APK.

Until one of those happens, plain d8, readable names, and the
reproducible build stay.
