# Prizora privacy policy draft, data-safety answers, and network inventory

Audit batch 22, 2026-12-25, against Prizora 0.99.36;
re-checked in the batch 25 final sweep against 0.99.39
(no endpoint or permission changed in between), and
re-checked again in batch 27 against 0.99.41 and in
batch 28 against 0.99.42 (neither changed a permission
or an endpoint), and in search audit round 16 against 0.99.60
(search copy and inventory corrected; no new endpoint);
every host named in the code is in the inventory below).
This is the working draft a Play listing (or any store) would need, written
from the code, plus the inventory it was written from so the next
audit can re-check it line by line.

**Status: draft, not published.** Nothing here is hosted at a
public URL yet, there is no contact address in it, and it is not
legal advice. Before any store submission it needs a stable URL,
a contact, an effective date, and a read against that store's
current policy wording. The in-app copy (Settings → Privacy &
about, the welcome screen, Settings → Permissions) says the same
things in shorter form; where they ever disagree, that is a bug
in one of them.

The one-sentence version: **Prizora has no account, no server of
its own, no analytics, no telemetry and no tracking; your data
lives on your phone and goes only to the model, search service,
plugin, voice server or app you chose for it — plus a daily
update check to GitHub you can switch off.**

---

## 1. Privacy policy draft (plain words)

### Who this is about

Prizora is an Android app that lets you chat with AI models you
bring yourself: a cloud provider with your own API key, or a
server you run (for example Unsloth, llama.cpp or Ollama on your
own computer). Prizora itself runs no server, has no accounts,
and cannot see your chats, keys or files.

### What Prizora stores, and where

Everything below is stored only in Prizora's private storage on
your phone. Android cloud backup and device-to-device transfer
of Prizora's data are switched off; the only backup is a file
you export yourself (Settings → Storage & backup), which
Prizora never sees.

- Your chats, including drafts, photos you attached, text
  extracted on the phone from documents you attached or shared,
  condensed-chat archives, search sources, labels and counts
  shown under replies, and extra-search queries and results
  shown in tool cards.
- Your connections (provider addresses), assistants, saved
  memories, plugins, and settings.
- Your API keys, search keys, plugin tokens and extra plugin
  headers, and a voice-server key. These are encrypted on the
  phone with AES-256-GCM under a key in Android's keystore
  (StrongBox where the phone has it), each secret separately.
  If the phone's keystore will not work, Prizora says so in
  Settings → Privacy & about and stores keys unencrypted in its
  private storage rather than losing them. Chats themselves are
  in private storage but are not encrypted this way; anyone
  holding your unlocked phone can open Prizora as you.
- If you switch Notifications on in Settings → Permissions, the
  last 15 notifications (app, title and text, one-time codes
  left out) for up to 48 hours, so a question about them can be
  answered. Switching it off deletes the kept copies.
- Small bookkeeping: when updates were last checked and which
  release is waiting, your own per-key count of answered
  Tavily searches this local month (pill and test searches
  included), which phone-access switches you turned off, and a
  downloaded update file waiting to install.

Deleting the app deletes all of it. Individual chats,
connections, memories and plugins can be deleted in the app.
There is no account to delete, because there is no account.

### What leaves the phone, and to whom

Only what a feature you used needs, only to the destination you
chose for it. Every server below also sees your IP address and
the time you connected, as with any app; Prizora identifies
itself with a plain app name and never sends your phone model
or a device identifier. Plain `http` addresses are not
encrypted: Prizora warns where a key would travel over plain
http to a public host, and never sends a voice-server key that
way. A home-network or Tailscale address is the normal way to
reach your own computer.

- **Your model provider or your own server.** When you send a
  message (typed, dictated, or in live talk), Prizora sends that
  chat's history, the system instructions, your saved memories,
  assistant instructions, attached photos and document text,
  search results and plugin results for that chat, and any
  phone-access data your question was about (see below), to the
  connection you chose for the chat, with that connection's key
  and no other. The whole history is re-sent each turn because
  models remember nothing between requests. Testing a
  connection or fetching its model list sends that connection's
  key to that address. Auto-compact, if you leave it on, sends
  the chat to the same model to be condensed. What a provider
  keeps, and for how long, is that provider's policy, not
  Prizora's; a model on your own computer keeps it at home.
- **Web search (off until you switch it on).** Your provider's
  own search runs on that provider. A search service you set up
  (Tavily, Brave, Serper, or your own SearXNG) receives the
  search query and, except SearXNG, your key for that service;
  some follow-up questions are first rewritten using the
  conversation so the query stands on its own, falling back to
  the raw words if the rewrite fails. Opening Settings → Web
  search asks Tavily for your usage with your Tavily key, if
  that is your chosen service and a key is saved, at most once
  a minute.
- **Plugins (MCP servers you added).** Adding or refreshing a
  plugin contacts that server, with its own token and no other
  and Prizora's name and version, to list its tools. After that
  it sees only tool calls you approved (arguments included);
  what it returns goes to the model you are chatting with.
- **Voice.** Speech recognition is Android's recognizer:
  whether audio is processed on the phone or by its maker's
  service depends on your phone's settings; Prizora never
  records or keeps audio. Replies are spoken by the phone's
  text-to-speech (a voice marked "needs internet" may send the
  words to its maker's service) or, if you choose one, your own
  voice server, which receives the words being spoken sentence
  by sentence and your voice key if you set one. Camera photos
  in live talk go only to your model, one still with each thing
  you say, and are not kept in the chat.
- **Phone access (every switch off by default).** In Settings →
  Permissions you can allow the AI to see, only when your
  question is about it and only to the model you chose for that
  chat: upcoming calendar events (14 days, 20 events, title/
  time/place), contacts matching a name you said (5), a rounded
  location (about 100 m, or about 1 km with approximate
  permission), recent notifications, app usage (7 days, top
  10), recent received texts (10, one-time codes hidden),
  recent calls (10), and the words on the current screen
  (password fields never read; tapping only from a card you
  confirm). Android must also grant each one. Turning a switch
  off stops sharing at once.
- **Updates.** After first setup, Prizora asks GitHub once a
  day on open (switchable off in Settings → App updates)
  whether a newer release exists. The check carries no account,
  device id, version or chat detail; GitHub sees your IP
  address and the app name. An update you tap to download comes
  from GitHub, and Android confirms every install.
- **Code previews.** Previewing HTML a model wrote runs it
  sealed from Prizora (no keys, chats or storage; addresses
  naming your phone, home network or Tailscale are blocked,
  but a public name is not DNS-checked, so one that secretly
  resolves to a private address is a known gap) but not from
  the internet: public scripts, images and fetch in that code can
  load, and those servers see your IP address and whatever the
  code sends them.
- **Other apps, only when you tap.** Action cards (calendar,
  maps, alarm, text draft, dialer, open an app, share) open
  your own apps with the details on the card, and nothing is
  saved, sent or called until you confirm there. Links you tap
  open in your browser. Backups and exports go where you save
  or share them.

### What Prizora never does

- No analytics, telemetry, crash reporting, advertising or
  tracking of any kind, and no third-party SDKs or libraries.
- No account, no Prizora server, no sync.
- No background listening and no wake word; the microphone and
  camera open only on your tap.
- No selling or sharing of data; there is no data to sell,
  because none of it reaches Prizora.

### Children, changes, contact

Prizora is a general-purpose chat client for models you bring;
it is not directed at children, and what a model says is that
model's output, not moderated by Prizora. *[To finish before
publishing: contact address, effective date, and how changes
will be announced.]*

---

## 2. Data-safety form answers (draft, Play wording)

Play asks what the app **collects** (sends off the device) and
**shares** (transfers to a third party), including transfers
the user directed to a service they configured. Honest answers
for Prizora are therefore not "no data": the app is a pipe to
user-chosen services, and the form must say so.

- **Does the app collect or share any user data?** Yes — only
  to destinations the user configured or tapped, as below.
  Nothing goes to the developer; there is no developer server.
- **Data types, all optional, all user-initiated, purpose
  "app functionality", none for advertising/analytics:**
  - *Messages / other user content* (chat text, document text,
    memories, assistant instructions) → the model connection
    the user chose; plugin tool arguments → the plugin the user
    approved; search queries → the search service the user set
    up; spoken-reply text → a voice server the user chose.
  - *Photos* (attached photos, live-talk camera stills, Circle
    to Ask crops) → the chosen model.
  - *Audio* (voice input) → Android's speech recognizer, whose
    processing location depends on the device.
  - *Calendar events, contacts, SMS, call log, notifications,
    app usage, screen text* → the chosen model, only with the
    matching switch on, Android's grant, and a question about
    that kind. (Play's type list has no exact rows for
    notifications/app-usage/screen text; nearest is "other
    user content" / "app activity" — confirm at submission.)
  - *Precise location* (rounded to ~100 m; approximate ~1 km
    with coarse grant) → the chosen model, switch-gated as
    above. No background location.
  - *Device or other IDs:* none collected by Prizora. Servers
    the user connects to see the device's IP address, as any
    network connection does; no advertising ID, Android ID or
    device model is sent (batch 22 removed the platform default
    user agent that named the model/build).
  - *App info and performance / crash logs / diagnostics:*
    none. No analytics or crash SDK exists to collect them.
- **Encrypted in transit?** Yes for `https` destinations,
  which every preset uses. User-entered plain-`http` addresses
  (typically their own home/Tailscale servers) are not
  encrypted; the app warns where a key would travel over plain
  http to a public host and withholds the voice key there.
  Answer the form's yes/no with this caveat in the policy.
- **Deletion:** no account; deleting the app deletes all local
  data; in-app deletion for chats/connections/memories/plugins.
  Data already sent to a user-chosen provider is deleted under
  that provider's policy.
- **Independent security review / committed to Play Families:**
  no / not directed at children.

A Play build would additionally need the self-updater removed
and the sensitive-permission declarations — see
`docs/PLAY_READINESS.md`. This draft describes the sideloaded
app as it is.

---

## 3. Network inventory (every endpoint the app can contact)

Verified batch 22 by tracing every network entry point: the
native HTTP bridge (`MainActivity` → `HttpRedirects`), the
assistant dialog client (`AssistantModelClient`), the voice
client (`VoiceServerCore`), the update downloader
(`MainActivity`), the sealed preview WebView, and the system
services (speech recognizer, text-to-speech). There are no
other sockets: no third-party libraries are bundled (the build
is `javac` against `android.jar` only), the bundled page loads
no remote script/style/font/image (its CSP allows only
`data:`/`blob:` for those), and no cookie handler is installed,
so cookies are neither stored nor resent by the native clients.

### Automatic (no tap at the moment it happens)

| When | Where | What is sent |
|---|---|---|
| Once a day on open, after first setup, if left on (default on; **never on the welcome screen**, batch 22) | `GET https://api.github.com/repos/Retrozcube/prizora/releases/latest` | IP address, `User-Agent: Prizora-Android`, Accept header. No account, device id, version, key or chat detail. |
| Auto-compact threshold reached, if left on (default on) | The chat's own model connection (below) | The chat, to be condensed, with that connection's key. |
| Opening Settings → Web search | `GET https://api.tavily.com/usage` (only if Tavily is the chosen service and a key is saved; cached a minute) | Tavily key, IP, plain user agent. |
| Location switch on / a nearby question | The phone's location providers (GPS/network/passive; may involve the OS maker's location service) | One fix requested in the background; shared with the model only on a nearby question, rounded. |
| Notification switch on | — (on-device) | Last 15 notifications kept in private storage up to 48 h; nothing sent until asked. |

Nothing else runs on a timer or in the background. In
particular: no analytics/telemetry/crash endpoint, no push
service, no model-list refresh on open (the picker opens from
cache; refresh is a tap, except the one connection just added),
and no search/plugin/voice contact until the feature is used,
except the Tavily usage check when that settings screen opens.

### User-configured destinations

| Feature | Endpoint | Trigger | Carries |
|---|---|---|---|
| Model chat / condense / live talk / assistant dialog | `{connection base URL}/chat/completions` — presets: `api.openai.com/v1`, `api.anthropic.com/v1`, `generativelanguage.googleapis.com/v1beta/openai`, `openrouter.ai/api/v1`, `api.deepseek.com`, or the user's own Unsloth/llama.cpp/Ollama/custom address | Send, dictation/live turn, auto-compact, assistant question | That connection's key (Bearer, plus `x-api-key` for Anthropic), chat history, system/memory/assistant text, photos, document text, search/plugin results, phone-access data the question was about, thinking/search fields. OpenRouter web search adds `plugins:[{id:"web", max_results:20}]`; Unsloth search adds its tool fields + `X-Unsloth-Events`. |
| Model list / connection test | `GET {base URL}/models` | Test, Fetch/Refresh, saving a new connection | That connection's key. |
| Search service | `POST api.tavily.com/search`, `GET api.search.brave.com/res/v1/web/search`, `POST google.serper.dev/search`, or `GET {user SearXNG}/search` | A searched reply (search on), Test search | Query (some follow-ups rewritten with conversation context; schedule queries date-augmented; model-chosen extra queries), that service's key (SearXNG: none), and per service: Tavily basic depth/no answer box, Brave/Serper count and freshness, SearXNG `format=json&safesearch=1` plus optional time range. |
| Plugins (MCP) | Catalog: `mcp.context7.com/mcp`, `mcp.deepwiki.com/mcp`, `huggingface.co/mcp`, `docs.mcp.cloudflare.com/mcp`, `mcp.docs.astro.build/mcp`, `api.githubcopilot.com/mcp/readonly`, `mcp.supabase.com/mcp?read_only=true`; or any custom Streamable-HTTP address. OAuth catalog entries (`mcp.vercel.com`, `mcp.notion.com`, `mcp.sentry.dev`) are listed as not supported and are never contacted. | Add/refresh (initialize + tools/list), approved tool call, cancel | That plugin's token/extra headers, `User-Agent: Prizora (Android; MCP client)`, initialize carries client name "Prizora" and app version; tool calls carry the approved arguments. Results go to the chat's model. |
| Voice server | `POST {voice base}/audio/speech`, `GET {voice base}/audio/voices` (user's Kokoro or other OpenAI-style voice address) | Spoken reply with server voice, Test voice, Get voices | Words being spoken, model/voice/speed, voice key if set (never over plain http to a public host). |
| Update download | `github.com/Retrozcube/prizora/releases/download/…/Prizora.apk`, redirecting only to `objects.githubusercontent.com` / `release-assets.githubusercontent.com` | Download & install tap | IP, `User-Agent: Prizora-Android`. Size/tag/package/signature checked before install. |

Redirect policy for every native request (`HttpRedirects`, at
most 5 hops): same origin (or same-host http→https upgrade)
keeps the whole request; a different server gets at most a
bodyless GET with public headers only (Accept, Accept-Encoding,
User-Agent) and credential-looking query parameters stripped,
or nothing at all if the request had a body; https→http is
never followed. So a key, chat, query or tool argument is never
carried to a different server because the first one said so.

### System services and other apps

- **Speech recognizer** (Android's, on dictation/live tap):
  audio, language, calling package; on-device or maker service
  per device settings. Offline is preferred in the request.
- **Text-to-speech** (Android's): reply text; network voices
  may send it to the engine maker's service. The engine is
  bound on open to list voices; nothing is spoken until a reply
  or a test.
- **Sealed code preview:** public http/https subresources and
  fetch/XHR named by the previewed code (scripts, images,
  fonts, APIs), with a frozen generic user agent (batch 22),
  third-party cookies refused, no DOM storage/databases/cache,
  WebSockets/WebRTC off, and phone/LAN/link-local/Tailscale
  addresses blocked by name and IP literal in the request
  filter (public names are not DNS-resolved; see the known
  gap above and `docs/KNOWN_LIMITS.md`). Top-frame navigation
  away is refused.
- **Intents on tap:** browser (links), calendar/maps/SMS
  draft/dialer/clock/launcher (action cards), share sheet,
  file pickers and document creation (backup/export/save),
  Android settings screens (permissions, default assistant,
  install-unknown-apps). Each receives only what the card or
  file shows.
- **DNS** for every hostname above goes to the device's
  configured resolver, as with any app.

### Permissions inventory (manifest)

`INTERNET`; `RECORD_AUDIO` and `CAMERA` (asked in context, live
talk/dictation only); `POST_NOTIFICATIONS` (only if reply
notifications are switched on); `REQUEST_INSTALL_PACKAGES`
(self-update, Android confirms); `FOREGROUND_SERVICE` +
`FOREGROUND_SERVICE_MEDIA_PROJECTION` (Circle to Ask capture
fallback, one frame, system prompt first); `SET_ALARM` (clock
app shows its own screen); phone-access reads, each switch-off
by default and asked only when switched on: `READ_CALENDAR`,
`READ_CONTACTS`, `ACCESS_FINE_LOCATION` +
`ACCESS_COARSE_LOCATION`, `READ_SMS`, `READ_CALL_LOG`,
`PACKAGE_USAGE_STATS` (special access), plus notification-listener
and accessibility special access. No background location, no
`QUERY_ALL_PACKAGES`, no all-files access, no exact alarms, no
contacts/calendar/SMS *write* permission (actions open the
user's apps). Rationale copy for every one of these is in
Settings → Permissions (phone-access switches plus "Asked in
context, not here") and at the point of asking.
