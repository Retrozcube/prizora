# Prizora changelog

## 0.99.79 (versionCode 138)
Latest, one tap to the true bottom. Phone report: after
switching to another app and back, tapping Latest stepped
down the chat one message at a time. A single jump was not
enough -- layout dropped while backgrounded, lazy photos and
code blocks kept growing the height after the jump, so each
tap only advanced a little. Latest now re-asserts the bottom
every frame until the height is stable there (hard frame cap,
the reader's touch cancels it), scroll anchoring no longer
fights the jump, returning to the app puts a pinned reader
back at the bottom, and the button shows by real distance
and hides only at the bottom. While the AI is writing,
Latest lands on the writing point and re-pins follow; once
done, it goes straight to the end of the chat. 3,736 checks.

## 0.99.78 (versionCode 137)
Preview at the bottom too. A long code generation ends far
from the Preview tab at its top, so previewable code blocks
now carry the same Preview button in a bar at the bottom of
the block as well -- and Make APK beside it for HTML apps,
same scroll pain, same fix. Identical handlers and behaviour;
plain code and still-streaming blocks get neither. 3,717
checks.

## 0.99.77 (versionCode 136)
Context meter honesty. Phone report: the meter read about
double. It was adding a 1,500-token allowance for search
results that had not happened yet on top of the real count,
which roughly doubles a small search-on chat, while skipping
the search orders and built-in search/photo tool definitions
the next request really carries. The allowance is auto-compact
headroom only now; the meter shows what the chat holds, search
orders and tool definitions included. Each reply also stores
the provider's reported prompt size beside Prizora's estimate
of that same prompt, and the meter anchors to that ratio
(clamped, so unseen provider extras cannot inflate it and a
nonsense figure cannot shrink it). Cached and reasoning detail
counts are no longer added on top of totals that already
include them; cache reads/writes are added once where the
provider excludes them. 3,701 checks.

## 0.99.76 (versionCode 135)
Make APK: an HTML app or game in a reply can become a real
installable .apk, packaged entirely on the phone. A Make APK
button sits on HTML code blocks (HTML+CSS+JS in one reply
combine; the + sheet explains the ask), opening a sheet with
the app name prefilled from the page title and an internet
switch that starts off. Prizora fills a blank shell app packed
inside it (shell/ in the repo, built every build), rewrites
the package, label and -- when internet is off -- the INTERNET
permission in the compiled manifest, and signs with APK
Signature Scheme v2 using a key generated on the phone and
kept in private storage. The .apk lands in Downloads with
Install and Share beside it; install permission is asked
plainly with the Android setting offered. Same name again
updates the installed app in place and keeps its data, a
different name is a second app, and the made app runs in its
own sandbox with no bridge and no access to Prizora, chats or
keys. Every made app wears the same prism icon for now, said
on the sheet. The model is told to write apps as one
self-contained HTML file. Also fixed: a CSS block naming the
page's own ids/classes never absorbed into the combined page
(greedy quote regex ate the id). 3,686 checks.

## 0.99.75 (versionCode 134)
Photos on the no-key route, reliably. Phone report: photos
worked only rarely -- a follow-up like "paste a photo in the
chat rather than sending me links" names no subject, so
relevance scored candidates against those words and rejected
every topical source; only pages whose title already matched
were fetched; a fan wiki's bot wall or generic site preview
ended the hunt; and image tokens bundled beside a text delta
were dropped. Now the topic comes from the ask, the reply's
own promise, the cited titles, then the conversation; image
capture handles JSON-string tool results, image arrays and
extensionless wiki CDN URLs; cited pages give preview AND
large content images, with a wiki's own API as the route past
a bot wall; a topical video page's thumbnail counts, borrowed
thumbnails and site wordmarks still do not. No photo found
now says so instead of silently promising one. 3,632 checks.

## 0.99.74 (versionCode 133)
No more lone pulsing bar. Phone report: some smooth-reveal
replies were left with the blinking cursor under the finished
text. Backgrounding the app during the reveal tail cancelled
it without repainting, and returning only repainted a live
stream -- so the cursor, and the sources, stats and actions
the tail was holding back, stuck in that state. Ending a
reveal now always repaints the finished reply, returning to
the app clears any stale cursor node, a paint fault ends the
reveal cleanly instead of stranding it, and the cursor only
shows while words are still behind. 3,612 checks.

## 0.99.73 (versionCode 132)
Smooth reveal, metered. Phone report: 0.99.72 still looked
like fast streaming, because its pace chased the backlog and
a local model sends far faster than anyone reads. Now the
buffered reply is revealed word by word at a steady readable
pace (about 18 words a second, a small chunk every tick with
a short fade on the new words and a blinking cursor), however
fast the model sends it, with smooth autoscroll that pauses
when you scroll up. Only gentle catch-up -- a backlog past
about 600 words, or a reply finished several seconds ago --
so nobody waits minutes, and the reveal keeps its pace after
the model finishes instead of dumping the tail, then sources,
photo cards and code land exact and whole. Streaming is
unchanged; reduced-motion phones still get plain streaming.
3,608 checks.

## 0.99.72 (versionCode 131)
Web-search default and reply style, both the user's choice.
Settings -> Web search now says plainly what its switch always
did: "On by default" or "Off by default" for new chats (the
assistant pill starts from the same default), while each chat
keeps its own on/off in the + sheet and 3-dots menu, existing
chats are never flipped, and a custom assistant's own switch
still governs its chats. The shipped default stays off; a
phone that already had the switch on keeps on. New Settings ->
Reply style (Chat group): Streaming, exactly as before, or
Smooth reveal -- the reply is buffered and revealed slowly at
a steady word-by-word pace, speeding up when the
model gets far ahead so it never lags far behind, and the
finished reply (sources, photo cards, code) lands exact and
whole. Thinking text is unchanged; reduced-motion phones
always get plain streaming. 3,604 checks.

## 0.99.71 (versionCode 130)
Relevant photos, with or without a search-service key. Phone
report: the photo on the Unsloth route was coming from the
Tavily fallback -- its first image taken unchecked, an
unrelated video thumbnail on a game-cover ask -- and removing
the Tavily key removed photos entirely, because Unsloth's
default browsing hands Prizora sources, not usable images.
Now every photo candidate is scored against the ask (title,
caption, source and URL terms), video-thumbnail/avatar/logo
junk is rejected unless its own title names the whole ask,
captions come from image metadata instead of defaulting to
the query, and no card beats a wrong card. When provider
browsing returns no relevant image, a relevant cited page's
own preview image (og:image / twitter:image, https public
hosts only, capped fetch) serves with no key and no credit;
the user's search service is an enhancement after that, not
the only route. Search off still fetches nothing. 3,590 checks.

## 0.99.70 (versionCode 129)
Photo cards on provider-side search. 0.99.69's find_image
only existed on the user's-own-search-service route; on
Unsloth/OpenRouter the server searches itself, hands the
model image results, and the model answered with a raw
[[img:<id>]] placeholder (phone screenshot). Prizora now
captures images from provider search events (images arrays,
thumbnail/og fields, id+url pairs, bare image URLs), resolves
the placeholder -- and its image-colon and bare
img-colon spellings -- to the photo card, and strips the raw token
always, matched or not, search on or off; old replies render
clean too. When provider results carry no image but the user
asked for a picture, the user's own search service finds one
instead, counted against the same per-reply search cap;
search off means no network call. Only https images on
public hosts are kept, secret parameters stripped. The
auto-context meter from 0.99.69 is unchanged (confirmed on
the phone: ~2.8k / 131k). 3,572 checks.

## 0.99.69 (versionCode 128)
Auto context limit and AI photo cards. The meter no longer
sits at "context limit unknown" on local servers whose
/models list omits the served window: Prizora now asks
llama.cpp/Unsloth /props (default_generation_settings.n_ctx),
Ollama /api/show (num_ctx over the trained length), and a
per-model /models/<id>, caches the answer per connection and
model, and re-probes after a reply so a switch-by-request
model is measured once it is really loaded; a /props answer
naming a different loaded model is never stored under the
picked name, and a limit set by hand still wins. With web
search on, the model also has a find_image tool on the same
search service and switch: when a photo would help -- a
cover, product, place or person -- it can add up to two
photo cards to the reply, each with caption and source,
tap to open the source; each photo search counts against
the reply's search cap and the Tavily counter. Only https
images on public hosts are kept. Model-written markdown
images never auto-load (a crafted URL could carry chat text
to a tracker); they render as a tap-to-load card naming the
host first. 3,543 checks.

## 0.99.68 (versionCode 127)
Screen access over another app, second attempt. 0.99.67
walked the interactive windows, but on the phone the pill
over another app still answered "Prizora itself is in
front": a service enabled before that update can keep the
configuration Android cached when it was switched on, and
without the interactive-windows flag Android returns no
window list at all. The flag is now also applied at
runtime when the service connects and before every window
walk, so no off/on toggle is needed. The walk itself is
hardened: application windows first, then window types
this build does not know (never the keyboard, system bars
or overlays), the app that was in front before the pill
opened preferred, and a big application window with no
package name can still be read (never tapped). As a second
path that does not depend on the window list at all, the
pill notes the words under it as it opens -- only with
Screen access on and granted, never over the lock screen,
kept in memory only, dropped when the pill closes, shared
only if a screen question is asked; the Permissions copy
says so. When no other app's screen can be read, the note
now says which fault it was (no window list at all, with
the toggle fix, or only Prizora's pill among the windows
seen) and names the app that was in front. Also fixed a
date check that used the real clock instead of the date it
was handed, which the calendar caught. 3,510 checks.

## 0.99.67 (versionCode 126)
Screen access actually answers "can u see my screen". That
plain ask matched no relevance pattern, so no screen text was
shared and the model said it could not see the screen even with
the switch on. See/read/look-at/describe my/the/this screen,
what's on screen, what's showing, what app am I in, and what
does this say now count in chat and the assistant pill; a
cracked screen, screen time, and "don't look at my screen"
still share nothing. The pill also read Prizora's own overlay
window instead of the app underneath: the accessibility
service now walks the interactive windows (application windows
only, never the keyboard or another overlay, Prizora's own
package skipped) so the home screen or app behind the pill is
what gets read, and tap cards bind to that app too. The shared
block tells the model plainly that the Screen text section is
what Prizora read from the current screen, that it CAN read
that provided text and must not claim it cannot see the
screen, and that it is words only, not a screenshot. The chip
under the reply reads "Shared with the model: Screen text".
3,506 checks.

## 0.99.66 (versionCode 125)
Thinking effort now depends on the service and model in use.
The + sheet, Settings -> Thinking and the assistant form show
that service's real levels with its own labels: llama.cpp is
Off/On (gpt-oss Low/Medium/High), Unsloth and Ollama are
None/Low/Medium/High, Gemini 3 Flash adds Minimal and Gemini 3
Pro is Low/High, DeepSeek is None/High/Max, Anthropic tops out
at Max, OpenRouter at XHigh, and OpenAI follows the model
(GPT-5.0 starts at Minimal, GPT-5.1 can switch off, GPT-5.2
adds Extra high; models with no thinking level show none).
A stored choice from another service maps to the nearest level
the current one offers, with a note saying so, and is kept for
services that do offer it. Chat and the assistant pill send
only levels the service really takes. 3,464 checks.

## 0.99.65 (versionCode 124)
Thinking effort audited, and the Fast answer switch removed --
it only ever meant No thinking, so old Fast chats and assistants
migrate to thinking None and the + sheet and assistant form just
show the five levels. The audit found why No thinking could do
nothing on a home server: a llama.cpp server added under the
OpenAI or Custom card was treated as OpenAI, so no thinking
fields were ever sent and the model thought anyway. A
private-network address under those labels is now detected as a
local server (Ollama on its own port) in chat and the pill, and
local servers get enable_thinking and reasoning_effort both at
the top level and in chat_template_kwargs. None is now explicit
everywhere it can be: Anthropic gets thinking type disabled
instead of trusting a default, GPT-5.1 and later get a real
reasoning_effort none, and models that cannot switch thinking
off (o-series, GPT-5.0, Gemini Pro/3) get the lowest level with
a note in the + sheet saying so. 3,458 checks.

## 0.99.64 (versionCode 123)
Memory fixes after RAM was seen growing through a session and
not dropping when a chat was cleared or deleted. The chat DOM
now trims to the newest 80 messages as new ones append (it only
windowed on a full render, so a long sitting kept every node,
hidden reasoning, sources and decoded photos); streamed replies
no longer keep a duplicate copy of their HTML; code blocks are
byte-budgeted, not just count-budgeted; deleting or condensing a
chat purges the render caches that held its content, and the
drawer search index is capped and clearable; a backup import
preview is released when leaving Settings. The shell disables
the useless WebView HTTP cache, answers Android memory pressure
by dropping caches, and bounds its request thread pool. The
assistant pill drops its chat, views and config when hidden,
recycles crop thumbnails, stops re-rendering every prior reply
on each question, and stops retaining the raw response body once
deltas are streaming. 3,450 checks.

## 0.99.63 (versionCode 122)
Near-identical search sources collapse before the model sees
them, in chat and the assistant pill, for every model: different
sites returning the same schedule list or syndicated text with a
word or two changed used to reach the model as separate sources,
and it reviewed every copy in its thinking. Word-shingle
similarity keeps the best-ranked copy (merging the longer snippet
or a date from the copies dropped) and lets diverse sources take
the freed slots; an extra search re-finding wording already shown
maps to the earlier citation number instead of sending it again.
Sources whose numbers disagree (a different date, score, or
model number) or that disagree on a negation are different facts
and never merge, and neither do same-words opposite results.
Citations renumber with no gaps. 3,446 checks.

## 0.99.62 (versionCode 121)
Search audit round 18, fuzzing the extra-search
exfiltration guard and citation trimming against hostile
markdown: copied words encoded as homoglyphs, leet,
percent/HTML entities or one concatenated token no longer
slip the guard, and a long copied number split into groups,
separated by letters, encoded or spelled out is refused,
prior hops included. Citation trimming now leaves ~~~
fences, multi-backtick code, indented code, HTML
code/comments, link titles/destinations, reference
labels/definitions and bare URLs untouched, no longer
counts a reference label as a cited source, and no longer
rewrites every double space in the reply. App and pill.
3,435 checks.

## 0.99.61 (versionCode 120)
Search audit round 17, fuzz and mutation sweep of the search
parsers and guards (28,000 hostile queries and result shapes):
underscore-joined secrets no longer slip the query scrub
(scrub, split underscores, scrub again, in app and pill),
spaced label spellings ("api key:") are stripped, greedy
token patterns can no longer eat a secret's label and leave
the value, junk SearXNG answer entries no longer crash the
parser, and __proto__/constructor hosts no longer bypass
the per-domain source cap. 3,410 checks.

## 0.99.60 (versionCode 119)
Search audit round 16, final sweep: full regression suite
re-run (also under a UTC+13 time zone), and every search claim
in the README, privacy inventory, known-limits list and in-app
copy checked against the code and corrected — Auto does not
fall back mid-reply, a failed search is noted plainly rather
than naming a service, the own-service cap is five searches
in total including the first while provider search is
provider-controlled, Tavily counting is per key/month with
pill and test searches included, some (not all) follow-ups
are rewritten, and the live-talk spoken search trigger is
named wherever "off" is claimed. Known limits gained a web
search section. 3,389 checks.

## 0.99.59 (versionCode 118)
Search audit round 15: Tavily counts get per-key, per-month
buckets, so switching keys or crossing a month never wipes
another bucket, and a search counts to the key it spent on
even if the service changed mid-flight. Pill searches from
last month merge into last month's bucket instead of sitting
unmerged until evicted; stale and malformed pending entries
are pruned. The pending clear is atomic: a native
compare-and-clear under the shared write lock, tombstone
first, so a pill search mid-merge is never deleted unmerged
and a crash cannot double-count or resurrect the count from
the .bak. A dashboard sync waits while a Tavily search is in
flight, and a stale usage fetch cannot land after a sync.
Extra searches: packed camelCase/digit phrases, zero-width
splits, two-letter chunks and fresh dates all spend the
novel-term budget; a generic first query anchors nothing
unless the extra names the topic the first search found; a
lone long copied number is refused and copied words cap
across the reply. Plugin results the model saw in full --
including the tail the stored card truncates -- join the
untrusted corpus. Chat and pill. 3,385 checks.

## 0.99.58 (versionCode 117)
Search audit round 14: the clean retry keeps its promises. A
refused thinking field no longer takes Unsloth's tools switch
(or OpenRouter's search plugins) with it — the first clean retry
keeps enable_tools exactly as chosen, and only a second refusal
goes truly bare, saying plainly when no search ran. Chat,
condense, query rewrite and the pill all follow the same rule;
the pill's retry guard is per-round, its empty-reply retry
forces thinking off, and a restored verify answer claims no
clean retry. Locked keys count once (the search mirror is one
key), forgetting them restores on a failed save, a removed key
or revoked phone-access switch is scrubbed from the previous
save too, and import preview no longer adopts locked keys
before you agree — dropped and kept locked keys are named
separately, and the export screen warns before, not after.
The pill drops stale queued setup on a fresh chat and blocks
model/web switches while a question is waiting. Tavily sync
merges pill searches first and only claims success on save;
merging never wipes another key's count, invalid duplicate
counts cannot suppress valid ones, and a failed clear retries
without double-counting. 3,361 checks.

## 0.99.57 (versionCode 116)
Search audit round 13: locked-secret identity. Duplicate
connection/plugin ids are deduped before any secret is read, so
two locked keys can no longer cross over or eat each other.
Imported locked ciphertext is adopted into the live vault and
counted in the preview instead of dying with a throwaway vault;
a failed import rollback restores the vault, so locked keys
survive it. Address matching keeps path case (/Alice is not
/alice) for key carry-over. Export summary warns when locked
keys could not be included; forgetting locked keys only claims
success when the save lands. The verify redo now gets its clean
retry without optional fields. 3,322 checks.

## 0.99.56 (versionCode 115)
Search audit round 12: remaining items. The empty-reply retry
gets its one clean retry without optional fields, and a verify
redo refused for those fields restores the original answer
plainly instead of spending a second unverified request, chat
and pill. The pill re-reads its config every turn, so a search
service, key, toggle or connection changed in the app between
turns is honoured instead of the old setup being sent again.
Duplicate Tavily pending entries are one count, merged and
written once, never double-counted. Extra searches are grounded
to the first query: prior extra queries no longer legitimise
copied snippet words, a wholly novel topic is refused, novel
terms are budgeted across the reply, dot-joined/plural copied
words count, and plugin results join the untrusted corpus.
Locked-secret identity keeps path case: /Alice and /alice are
different binds, host case still folds. 3,315 checks.

## 0.99.55 (versionCode 114)
Search audit round 11: remaining addendum items. A server
dripping response headers is cut off by a watchdog at the
read-timeout budget instead of holding the turn for ever
(chat, pill, voice). The pill reads its config under the
shared write lock, so it cannot resurrect the previous save
from the rename window, and a mid-reply search-mode change
stops extra searches. A locked (blank) Tavily key no longer
wipes the stored local/synced count, syncing with no key is
a no-op, and a null usage answer is unreadable rather than
a confident zero. Extra searches refuse reordered copied
private words, query stripping covers more key prefixes,
JWTs, spaced ID/card numbers and whole passphrases, and a
rewritten query must be grounded in the conversation --
invented entities/years and dropped exclusions fall back
to the raw words. 3,305 checks.

## 0.99.54 (versionCode 113)
Search audit round 10: pill parity with the app. "Don't look
it up" no longer searches in the assistant dialog. An invalid
JSON answer from a search service is a failed search, not
"found nothing", and it trips the circuit breaker. Search HTTP
errors speak about the search service (SearXNG gets no invented
API key). A typed Unsloth reply that skipped searching is redone
once, told plainly; voice never redoes. A slow-drip search body
times out whole instead of trickling forever. A saved search key
that could not be opened is refused plainly instead of ignored.
Extra-search privacy matches the app (only the first query's
wording is allowed; a query carrying the reply's actual keys
never runs), and an extra search is refused when the search
service changed mid-reply. 3,294 checks.

## 0.99.53 (versionCode 112)
Search audit round 9: round-8 addendum fixes, chat and pill.
Extra-search snippets survive the same-reply retry instead of
vanishing after credits were spent gathering them. An extra
search is refused before paying when the reply's context budget
cannot hold its snippets. Provider-side search is capped (20
sources, deduped, no second paid search on the empty-reply
retry). The near-duplicate guard lets distinguishing searches
run (different opponent, model variant, episode number).
Citations glued to numbers ("104[2]") count, and fake ones are
stripped. CamelCase secret parameters (accessToken, apiKey,
clientSecret) are blanked in source URLs, fragments and pasted
queries, while "author=" survives. Freshness covers last night,
standings, injury reports, exchange rates and long-named price
asks. 3,283 checks.

## 0.99.52 (versionCode 111)
Search audit round 8: end-to-end journeys. Concept, history,
date/time and percent-maths asks ("what is gravity", "who wrote
Hamlet", "what is today's date", "15% of 200") no longer spend a
search; greetings with a name, poems/jokes about the news, and
"what did I say about the news?" skip too, while changing facts
(population, president, game time) still verify -- chat and pill.
A down or unreachable search provider now trips the circuit
breaker like a refused key, instead of the model retrying it up
to five rounds. Voice replies whose search found nothing or
failed are told to say they could not check online. A search
whose query strips to nothing private runs no provider call.
3,272 checks.

## 0.99.51 (versionCode 110)
Search audit round 7. The assistant pill web-search switch no
longer flips mid-reply, and its status says Searching only while
a search really runs. Search key and SearXNG address save as
they are left, like voice-server fields; Save claims success
only when the save worked. A typed Tavily dashboard sync number
survives usage re-renders. Web search on with no runnable route
says so in Settings, and the unavailable note re-arms when the
service setup changes.

## 0.99.50 (versionCode 109)
Search audit round 6: search UX and settings. A read-only extra
web search no longer counts as a landed plugin write, so a
failed regenerate or edit restores the old chat as promised.
Extra searches now work in Auto with Unsloth, plugins and your
own search service together (the config snapshot is taken after
that reroute, not before). Old extra-search snippets are no
longer replayed into later turns. Blocked searches show a plain
"did not run" instead of model instructions. Test search says
it can spend a credit and its result is bound to the key/address
it tested. SearXNG refusals no longer blame an API key it does
not have, and the assistant settings copy admits the pill has
its own web-search switch.

## 0.99.49 (versionCode 108)
Search audit round 5, chat and assistant pill. The pill now
actually trims its sources to the ones the answer cited (the
route reset after the pre-search meant it never did).
Attached and consecutive citations ("claim[3]", "[3][4]")
count again, while "arr[2]" stays an index and "a wrapped numeric link"
stays a link. A hostile snippet can no longer talk the model
into searching for words copied from results or tool output --
queries leave the phone, so verbatim runs the user never asked
about are refused. Provider frames only inject citable sources
on a provider-search route, never when search is off or the
user's own service ran. Double-encoded entities stay literal,
secret-named URL parameters (client_secret, signatures,
fragment tokens) are blanked, source text cannot forge a
markdown link, only date-shaped provider dates survive, long
off-topic answer-box rows face relevance like everything else,
and U+2028/U+2029 are stripped. 3,260 checks.

## 0.99.48 (versionCode 107)
Search audit round 4: citations, credits and hostile results,
chat and assistant pill. A model citing [99] when eight sources
exist no longer leaves a dangling number pointing at no row --
citation tokens rebuild from the numbers that really exist, a
token with none is removed, and "arr[3]" or a numeric markdown
link is not a citation. Hostile snippets cannot forge a trusted
marker with entity-encoded brackets, zero-width or bidi
characters, or fullwidth role markers; those are stripped or
defanged before the model sees them. Credits: a 2xx answer
counts even if the body then stalls or is stopped; counting
against a replaced key no longer wipes the new key's totals;
pill pending counts keep an entry per key/month instead of one
slot a new key wiped, a failed-save merge that grows merges
only the difference, and a corrupt pending file recovers its
backup count. A final key, credit or rate-limit failure stops
further model-chosen searches that reply instead of retrying
the same failure four more times. 3,246 checks.

## 0.99.47 (versionCode 106)
Search audit round 3: provider request/response edges, chat and
assistant pill. Freshness is by intent, not keyword alone -- "how
to update Windows", "current account vs savings" and "how to
schedule a cron job" no longer earn a week/month window (or
date-aware schedule terms) that hid the evergreen answer, while
"breaking" and "live" asks now get the week window they missed.
Brave: on a fresh ask the news block leads instead of dying past
the 20-source cap behind 20 web rows, and the same page in both
blocks merges its date and longer snippet instead of discarding
one copy. Serper: the answer box and knowledge graph are the
service's direct answer, so a terse answer is no longer dropped
by the lexical relevance filter; its date is kept and it merges
with its organic twin. Extra searches the model chooses are
validated before a credit is spent: topic-less ("latest news"),
paste-length, and near-duplicate queries (same words reordered,
or one generic word added) are refused plainly. 3,229 checks.

## 0.99.46 (versionCode 105)
Search audit round 2: query rewrite and relevance edges, chat
and assistant pill. A year or bare number no longer counts as
a name, so follow-ups like "is the 2027 return still on?" and
"how much is the 1080?" get their names filled in by the
rewrite instead of searching literally; filler words ("any",
"other", "did", "again") are no longer distinctive, while
named models (GTX 1080, iPhone 17) still search as-is. The
rewrite cleanup strips markdown emphasis, "here's a standalone
query:" preambles and URLs the model sometimes adds. Relevance:
date-aware schedule terms (schedule, upcoming, month names,
day-of-month) no longer pollute the distinctive-word filter,
and wrong-model sources drop -- a GTX 1070 page or 1080p
monitor page no longer survives a GTX 1080 search, unless the
search service is confident. 3,211 checks.

## 0.99.45 (versionCode 104)
Search fixes from the next phone test. The model searched,
searched again, reviewed every snippet in its thinking, then
sent no reply text -- a dead-end error over 30 sources. Now an
empty reply after searching or tool use retries once with tools
off, thinking off, and a plain order to answer from the gathered
results, in the chat and the assistant pill. Schedule questions
search with an explicit after-today date, sources whose only
dates are already past rank last, and a schedule round caps at
8 sources instead of 20. The skim order is now a flat ban on
listing or reviewing snippets in thinking.

## 0.99.44 (versionCode 103)
Search fixes from a real phone test. A next/upcoming/schedule
question now searches date-aware on the first try -- schedule
terms plus the current month and year appended, month freshness
window on every service -- instead of a bare query whose first
20 sources were mostly past events, forcing a second paid
search. The model is told to skim results, check only the
promising ones, and never review snippets one by one in its
thinking. Weekdays: the system prompt spells out the next 14
days, search orders say to check against that list, and a wrong
weekday on a full date ("Tuesday, December 26, 2026") is
repaired deterministically before the reply is saved, in the
chat and the assistant pill. 3,181 checks.

## 0.99.43 (versionCode 102)
Sources no longer pop up the moment a search returns. While a
searched reply streams, the chat and the assistant pill show
only the searching/thinking status; the sources chip arrives
with the finished answer, trimmed to the sources the answer
actually cited, in citation order, each row keeping its
original number so [7] in the text still points at row 7, and
the line reads honestly -- "8 sources used". A reply that
cited nothing keeps the sources that survived filtering under
the plain "sources" label rather than claiming they were used,
and provider-side search lists stay whole because their
citation numbers are the provider's. The relevance filter
already ran before the model saw anything, so filtered-out
sources never spent tokens; this release fixes the showing,
not the spending, and the extra-search card now says "kept
after filtering". 3,152 checks.

## 0.99.42 (versionCode 101)
Deep-audit batch 28: mutation-style spot checks and
boundary values for every cap and limit. Six mutants were
run against the suite on a copy -- per-domain cap 6->7,
pinned-scroll <=72 -> <72, update-check >=day -> >day and
relevance score<0.1 -> <=0.1 were killed at once, but
context-limit <=10M -> <10M and speech-restart errors>=5
-> >5 survived the whole suite; their exact boundaries
are now pinned, and both mutants die against the new
checks. Probing caps at cap-1/cap/cap+1 across the page
and the Java cores found four real edges, all fixed:
adding a saved model past the 2,000-entry or 500-char
bounds that load enforces reported success, then the
model silently vanished on the next load (the manual-add
toast now says plainly when it cannot save);
cleanSourceText with a max of exactly 0 returned 600
chars instead of none; a tiny remaining search-context
budget sliced the budget-full note mid-word and sent the
fragment as the tool answer, in both the app and the
assistant dialog -- the whole note is the minimum honest
answer, and an explicit budget of 0 now means no room
rather than the full block; and an attachment claiming
fewer chars than its kept text made the token meter lie
about a document that then went out whole. Everything
else probed -- chat/list windows, swipe and camera
thresholds, source and per-domain caps, clause/tool/
toolset caps, migration and backup count caps, staged
photo/file caps, LRU eviction, formatting edges, compact
thresholds, SSE recovery -- was already exact and is now
pinned by tests so an off-by-one cannot ship quietly.
3144 checks. Same signing key, additive data only. Not
yet verified on a phone.

## 0.99.41 (versionCode 100)
Deep-audit batch 27: final verification pass. The full suite
ran twice at 0.99.40 (3107 checks both times; only a reminted
random id and timing lines differed, so no flakiness showed),
a clean rebuild was byte-identical to the published 0.99.40
release asset -- downloaded from GitHub and compared, same
SHA-256 -- and the APK inspected end to end: versionCode 99,
minSdk 26 / targetSdk 34, v2+v3 signing with the pinned
certificate, zipaligned, the embedded page byte-identical to
source, no personal names in page or dex, no keystore or APK
ever in git history, every manifest permission and every
host named in the code present in the privacy inventory,
exported services all system-bind-protected except the
recognition stub that refuses at once, and Java compiling
with only deprecation warnings. The one real find was docs
drift: docs/KNOWN_LIMITS.md still said the audit batches
ended at 0.99.38 and the privacy, Play and obfuscation
re-check stamps stopped at batch 25, though batch 26 had
shipped since -- corrected, re-checked against this version
(batch 26 changed no permission and no endpoint), and pinned
by tests so the summary cannot silently fall behind the
version again. No app behaviour changes. Honest limits:
unchanged, and still the list in docs/KNOWN_LIMITS.md --
above all, not yet verified on a phone. 3113 checks. Same
signing key, additive data only.

## 0.99.40 (versionCode 99)
Deep-audit batch 26: performance profiling -- hot paths,
startup, streaming render cost, battery. Profiled before
changing anything (markdown and token estimates at several
sizes, adversarial markdown shapes, save serialisation at
several database sizes: a full save of 100 chats was ~14ms
of serialising on a desktop, a one-chat save ~0.4ms; a 100k
prose reply renders in ~7ms, so the paint cadence, not the
parser, was the cost). Real finds, all fixed: the streaming
paint re-rendered the whole live reply every 120ms however
long it grew -- and kept painting while the app was hidden,
since the WebView stays awake for the reply to finish and
notify. Paints now slow as the reply grows (120ms to 600ms),
stop while hidden, and repaint on return; the final render
is still immediate. The live DOM patch serialised the whole
existing reply (outerHTML) to compare it on every paint; it
now compares a remembered signature. The mid-stream save
rewrote and fsynced the whole chat file every 1.5 seconds
however big the chat; its interval now grows with the file
(1.5s to 10s, a few more seconds of tokens at risk if the
app is killed mid-reply). A draft flush serialised every
chat in the database on every typing pause; the debounce
and blur flushes now write only the chat whose draft
changed, while pagehide, backgrounding and the shell's
onPause still save everything. Startup read and parsed the
whole legacy localStorage blob on every cold start even
when the native files loaded fine; native storage now loads
first and the blob is read only as fallback or migration
source. The phone's speech engine was bound on every cold
start, voice user or not; it now initialises on demand
(live talk, voice settings, first spoken clause, which the
shell queues). Older stored copies were parsed whole at
600ms after startup, right as tapping began; that is idle
work now, with a hard timeout. The token estimate ran a
regex for every ASCII character; it classifies by char code,
same classes. Battery: the assistant dialog's level bars
woke the UI thread eight times a second in waiting and
muted phases to set the same scale -- the loop now stops in
still phases and restarts when one animates -- and every
location question restarted GPS warming even with a fix
seconds old; a fix under two minutes old is used as-is.
Honest limits: a paint still re-renders the whole live
reply (incremental markdown was not attempted), native
streaming still crosses the bridge per socket chunk, and
none of this is measured on a phone -- the numbers above
are desktop profiles of the same code. 3107 checks. Same
signing key, additive data only. Not yet verified on a
phone.

## 0.99.39 (versionCode 98)
Deep-audit batch 25, the final sweep: every remaining known
risk from batches 14-24 verified either fixed or documented,
and docs/changelog completeness. The consolidated list now
lives in docs/KNOWN_LIMITS.md -- what still needs a real
phone (the audit builds, a live voice server, extreme text
sizes), what waits on a decision (licence, Play Store and
its targetSdk/bundle/self-update/declaration gaps, hosting
the privacy draft, obfuscation, the single signing key),
and the known gaps said plainly (Azure api-version, the
Anthropic 8192-token cap, capability name-guessing, prompt
limits, the phone-clock Now line, the plugin tool budget,
preview DNS, plain-http keys, future-field and downgrade
drops, size-only save verification, no automatic backup,
the keystore fallback, renderer-recovery interruption, the
waiting-file reclaim exception, ack-means-accepted, context
estimates, and what seeded tests and static proof cannot
prove). Real finds, all fixed: README and in-app preview
copy claimed the local network was simply blocked, hiding
the batch 26 gap that a public name resolving to a private
address is not DNS-checked -- qualified in the app, README
and privacy doc; README never mentioned the keystore-
failure fallback, the Azure gap, the Anthropic cap,
capability guessing, the tool budget (now also in the app's
plugin honest-limits copy), the waiting-file exception,
downgrade field drops, or that a plain-http public key is
warned about then sent; its build-from-source list omitted
docs/OBFUSCATION.md. Verified complete: changelog newest-
first with consecutive versionCodes 1-98 and no silent gap,
every relative doc link resolves, manifest/page/changelog
versions agree, every manifest permission and endpoint host
still in the privacy inventory (re-checked against this
version, as were the Play and obfuscation docs), settings
paths and numeric claims (templates, file/source caps,
phone-access limits, bridge-method count) match the code,
and no TODOs anywhere. Honest limits: this batch documents
risks, it does not retire them -- the phone pass and the
decisions above are still outstanding, and the screenshots
still show an older version, labelled as such. 3097 checks.
Same signing key, additive data only. Not yet verified on
a phone.

## 0.99.38 (versionCode 97)
Deep-audit batch 24: chaos/fault injection (random failures at
every bridge call), partial writes, and clock/timezone fuzz.
Real finds, all fixed: a bridge call that threw stranded JS
state for the whole session -- the file guard never released
after a dead export/save/backup-share, a leaked attachment
target staged the next pick into the wrong chat, permission
asking and phone-access pending flags stuck, TTS init never
retried, live speech and dictation sat listening to nothing,
and an app action that never ran was marked used so its card
could not be tried again. Stateful bridge calls now ack with
a boolean (accepted, not finished -- terminal events still
govern completion, and the native finishing paths emit them
instead of returning silently), and JS rolls its guard, queue
or pending flag back on anything but true. Circle consent
switches commit and read back before claiming on or off, and
phone on/off retries and is believed only on ack. A stopped
HTTP request settles even when the shell has no cancel.
Partial writes: a truncated write that claimed success
poisoned the write cache with the truncated size, so the hole
was never rewritten; landed size is now checked against the
text's real byte length and a mismatch fails the save without
caching. Photos, imports, safety snapshots and their promote,
recovery cores, plaintext-bak scrubs and re-encrypted copies
are verified by exact readback before the old copy is dropped
or success is claimed, local-storage saves read back too, and
a delete sweep that silently kept a chat file now fails the
save so Retry sweeps again. Clock fuzz: elapsed time (voice
watchdog, waiting hints, token timing, throttles) runs on a
monotonic clock, uid carries a per-session counter so a frozen
clock cannot repeat an id, absurd or negative token rates are
dropped, Tavily month counting rejects month 00/13 and an
invalid clock, and Java token life, the whole-reply deadline,
screen freshness and screen-action bindings run on monotonic
time so a clock moved backwards cannot stretch them.
Honest limits: an ack means the shell accepted the work, not
that a chooser opened; ordinary chat/core writes verify size,
not a content hash, so same-length corruption is caught only
where exact readback guards dropping the old copy; chaos tests
are seeded and deterministic, not proof against every Android
or WebView failure; a local time in the DST fall-back overlap
stays ambiguous and is confirmed in the calendar app.
3073 checks. Same signing key, additive data only.
Not yet verified on a phone.

## 0.99.37 (versionCode 96)
Deep-audit batch 23: adversarial regression review of the
0.99.14-0.99.36 diff (the seams between batches, not each batch
alone), plus suite flakiness and timing. The suite ran green
three times in parallel under contention, once at UTC+14, and
once in a New York timezone with a Turkish locale; a single run
is about 106 seconds, roughly half of it fixed sleeps. Real
finds, all fixed: batch 17's future-secret drop covered only
the top field name on whitelisted records, so a secret nested
inside an innocuous future field -- and any future secret field
at all on a connection, chat, message, memory, settings or
voice record, which migration keeps whole -- rode through in
the clear into plain storage and keyless backups; one scrub now
covers unknown fields on every record type at any depth, the
keyless-backup stripper uses it too, and the import preview
counts a future secret as keys included. Oversize unknown
fields on those same records were unbounded (most of an import,
rewritten on every save) and are now capped like the rest.
Known secrets and token counts are untouched, and innocent
future fields still ride through. Batch 22's welcome gate
stranded the first daily update check until a later open, so a
first session that stayed open never checked, against the
welcome copy's promise; leaving welcome by looking around or
saving the first connection now schedules it for that session,
daily gate unchanged. Bare Java case conversions folded ASCII
protocol names by phone locale -- on a Turkish-locale phone the
Mcp-Session-Id response header lowercased to a dotless-i name
the page never looks up, so MCP sessions silently never carried
over; all case conversion is Locale.US now, pinned by a test.
The Turkish-locale suite run also caught five test expectations
that assumed English decimal separators and weekday names; the
app was right and the tests now compute expectations in the
phone's own locale. Honest limits: the secret-name test is a
name heuristic, so a future secret under a name that looks like
nothing (a bare "value", say) still rides; a future field over
the cap still does not survive a downgrade; flakiness proof is
five green runs, not a guarantee. 3003 checks. Same signing
key, additive data only. Not yet verified on a phone.

## 0.99.36 (versionCode 95)
Deep-audit batch 22: data safety and privacy-policy draft
accuracy, permissions rationale copy, first-run consent,
telemetry verification, and a full network traffic inventory
(docs/PRIVACY_AND_DATA_SAFETY.md: draft policy, Play
data-safety answers, and every endpoint the app can contact,
what triggers it and what it is sent -- a test now fails if a
host or manifest permission appears in code but not in the
inventory). Telemetry, proven as far as static proof goes: no
third-party libraries (framework and JDK only), no analytics/
crash/ad SDK, no remote subresources in the bundled page, no
cookie store, no device or advertising identifiers read.
Real finds, all fixed: the daily GitHub update check fired
1.2 seconds after the very first render, before a connection
was added or the check was ever mentioned -- nothing is
contacted while the welcome screen is up now, and the welcome
copy says what starts after setup and where to switch it off;
"sends nothing about you" overstated the update check, which
like every request shows GitHub an IP address -- copy corrected
in the app and README; Android's default HttpURLConnection
user agent named the phone model, Android version and build
fingerprint to every model, search and voice server that did
not set its own -- native requests now default centrally to a
plain "Prizora-Android", and the sealed code preview sends a
frozen generic user agent instead of the WebView default;
rationale copy understated collection in five places and now
says it plainly -- location warming on switch-on and each
nearby question (sharing still only on asking, rounded, no
history), notifications kept as the last 15 for up to 48 hours
with one-time codes left out and deletion on switch-off,
plugin add/refresh contacting the server with its token and
Prizora's name and version to list tools before any tool call
is approved, phone text-to-speech voices marked "needs
internet", code previews talking to the public internet, and
search queries rewritten with conversation context (plus
Tavily usage checked when its settings page opens); the
Permissions tab now also covers the in-context permissions
(microphone, camera, reply notifications, installing updates,
Circle to Ask capture) instead of only the phone-access
switches; the SearXNG form warns when queries would travel
plain http to a public host. Honest limits: the policy and
data-safety answers are a draft -- not hosted at a public URL,
no contact address yet, and Play's type list must be
re-checked at any submission; static proof cannot see what a
user-configured server or the phone's speech/TTS maker does
with what it is sent, and the inventory says so. 2993 checks.
Same signing key, additive data only. Not yet verified on a
phone.

## 0.99.35 (versionCode 94)
Deep-audit batch 21: native Android code (activities and
services lifecycle, leaks, threading, intents), the manifest
and resources, and a ProGuard/obfuscation decision. Real
finds, all fixed: the attachment worker's one core thread
never timed out and was never shut down, so after the first
share or pick it pinned the Activity and its WebView for the
rest of the process; a dead WebView renderer left the
microphone listening, the voice speaking, HTTP streaming, the
screen kept awake and permission asks queued for a page that
no longer existed -- all stop with the page now, and shares
queue again until the fresh page is ready; the location
warm-up held the Activity in a static listener field
indefinitely when no fix arrived; a failed second screen
capture judged the previous request's generation, so it
cancelled nothing and left the pill waiting for a frame that
was never coming, and the consent screen going away without
an answer left the same dangling request; accessibility
screen reads recycled only the root node, leaving up to 400
borrowed nodes per summary, and an unbound accessibility
service still counted as running; share/save completions
could pop a chooser or picker over whatever the user had
left to; the assistant session's queued timers outlived its
destroy. Manifest: location, GPS and telephony were implied
as required features by the phone-access permissions,
filtering the app out for devices without them -- all
optional now, like camera and microphone; allowBackup=false
did not stop Android 12+ device-to-device transfer carrying
chats and keys to a new phone, so data-extraction rules now
exclude everything from cloud backup and device transfer
(the in-app backup the user shares themselves is the only
way data moves); a language or carrier change recreated
every screen and threw away its state -- those config
changes resize instead; the launcher icon gains a monochrome
prism for themed icons. Obfuscation was measured, not
guessed: R8 with bridge/component keep rules shrinks the dex
579,500 to 486,224 bytes, about 27 KB compressed in a 762 KB
APK, and buys no secrecy while the source is public, against
keep-rule, mapping-file and reproducible-build costs -- the
decision and its revisit triggers are in
docs/OBFUSCATION.md. Honest limits: lifecycle fixes are
code-reviewed and statically pinned, not phone-verified;
themed-icon and device-transfer behaviour need a real
launcher and a real migration to prove. 2972 checks. Same
signing key, additive data only. Not yet verified on a
phone.

## 0.99.34 (versionCode 93)
Deep-audit batch 20: visual and layout, every screen driven in a
real DOM (headless Chrome, seeded with long names, tables, code,
sources, staged files and photos) at 280-800px wide and
360-1280px tall, text size Normal and Extra-large, measuring
horizontal overflow, touch targets, text contrast, clipping and
same-layer overlap. Real finds, all fixed: landscape live talk
was broken -- the short-screen shrink rules sat before the live
rules they meant to override, so they never applied and the orb
painted over the header while captions slid under the controls
(captions measured 0px tall at 740x360); the storage and update
banners shared one fixed slot, stacking on each other and over
the header, whose buttons were then untappable -- for the
storage banner, which has no dismiss, for as long as the error
lasted -- now one banner at a time, the app makes room below
it, and a deferred update notice returns when storage clears;
settings tiles and rows ellipsised their own labels at narrow
widths and Extra-large ("Con...", "Plugi...") -- labels wrap,
quick tiles stack icon over label, and a row's value drops
under its title instead of starving it; the thinking choices
squeezed Medium to an ellipsis at 280px -- they wrap 3+2 until
the sheet is wide enough for five; the context-meter label ran
off a 280/320px screen at Extra-large, and a long unbroken
assistant or model name ran off the empty state -- both wrap;
touch targets below the app's own 44px floor (the Fast pill and
its x at 38/34px, photo-remove at 36px and hanging over the
meter row, chat options, suggestion chips, camera zoom, both
banner x buttons, Details summaries at 25px) are all 44px now;
a white assistant initial or icon on the bright assistant
colours measured 1.8-2.7:1 contrast -- the dark glyph is
4.5:1 or better on every colour; banners, toast, undo and live
captions ignored the text-size setting, the header model name
truncated to a few letters at Extra-large (its scale is capped
so it stays readable), reduced motion looped infinite
animations at .01ms instead of stopping them, and a
higher-contrast preference now lifts the faintest text.
Re-measured after the fixes: no overflow, no sub-44px target,
no contrast failure and no clipped text on any screen at any
size tested, including a combined system-plus-app font scale
of about 1.69. Honest limits: measurements are headless
Chrome, not the phone WebView; safe-area insets, the real
keyboard and camera preview still need the phone; at the
extreme combined font scale the composer is cramped but
usable. 2959 checks. Same signing key, additive data only.
Not yet verified on a phone.

## 0.99.33 (versionCode 92)
Deep-audit batch 19: the system prompt itself -- every
instruction block, contradictions between them, token cost,
tool descriptions, assistant-template quality, the search
prompt, and phone-context labelling. Real finds, all fixed:
no prompt carried the current date or time, so "tomorrow at 9"
calendar cards and anything time-relative were model guesses,
while the search orders repeated a separately computed date
that could disagree at midnight -- one Now line (date, time,
zone) now rides every typed, voice and assistant-dialog
prompt, and the search orders point at it; the file note
allowed a preamble line that would print inside the generated
file -- file replies now start at the title; the app-action
note forbade texting or calling any number except one the user
typed, contradicting contacts lookup by name, and its example
carried a concrete date a small model could copy -- numbers
from phone data shared for the question are allowed, example
values are never to be copied, and missing or ambiguous
numbers must be asked about; spoken format now explicitly
wins over assistant instructions below it; an assistant name
or multi-line memory could forge new system-prompt lines --
names are sanitised to a label and memory continuations stay
indented under their bullet; OpenRouter search was described
as results attached to the user's message with numbered
citations, which Prizora never attaches there -- it now says
the provider supplies them and citations follow its labels;
the web_search tool description carried no privacy line, so
chat, file or phone content could be steered into a query --
public search terms only, in the app and the dialog; search
context trusted titles, snippets and URLs raw at block-build
time and a newline in a URL could forge a fresh line -- all
re-cleaned where the block is built; plugin results, past
tool activity and attached files could forge Prizora's own
[Prizora: ...] notes -- defanged to [data: ...]; plugin tool
definitions had no size budget at all (128 bloated tools
measured over 1.2M characters, roughly 312k tokens, sent every
request) -- one definition is capped at 12k characters with
schema simplification first, the offered set at 64k, drops are
counted and the note now says to switch unused tools off
instead of claiming only the first 128 were offered, and
descriptions are one line with truncation shown; the condense
summariser was sent the assistant's instructions, which are
resent every request anyway and could steer the summary --
it gets the name and model only, and its prompt labels the
transcript as material, never instructions; phone context
claimed it was read "just now" over texts and notifications
that can be days old, items could forge sections or Prizora
notes, contacts silently hid matches past five, and the
notifications block never said its 48-hour window -- all
labelled and indented honestly, screen lines collapsed to one
line each. Assistant templates tightened: Coder must not
invent APIs, Everyday must say when it cannot check something
current, Writing helper must not invent details. The typed
system prompt is smaller than before despite the new Now line
(about 600 estimated tokens, was 616). Honest limits: prompt
wording guides a model, it cannot guarantee a small local
model obeys; the tool budget can leave a wanted tool out
until unused ones are switched off; the Now line trusts the
phone clock and time zone. 2951 checks. Same signing key,
additive data only. Not yet verified on a phone.

## 0.99.32 (versionCode 91)
Deep-audit batch 18: real provider protocol variants --
Anthropic/Gemini native shapes leaking through OpenAI-compat
gateways, Ollama/llama.cpp/Unsloth quirks, model capability
detection (vision/tools/thinking), and error mapping per
provider. Real finds, all fixed: a native endpoint or bare known
host pasted as the base address (Anthropic /v1/messages, Gemini
/v1beta or a :generateContent address, Ollama /api/chat,
llama.cpp /completion, a bare OpenAI/Anthropic/OpenRouter host)
404ed for ever -- it now maps to the one compatible address it
meant, in the form, in migration, and in the assistant dialog,
while a custom gateway path is never rewritten and a stored
query string is never stripped; Anthropic Messages events,
Gemini candidates (thought parts, whole function calls that
used to merge into one, a blocked prompt reading as empty
success), Ollama /api/chat frames, llama.cpp /completion
objects, Responses-API deltas and completions-style choices
all read as replies now, streamed and whole, in the app and
the dialog, with usage counted however the provider counts it
(input/output tokens, usageMetadata, eval counts); a thinking
block inside a content array is reasoning, not reply text;
the thinking choice now reaches Gemini and Ollama as
reasoning_effort (none only where Gemini can really switch
off), Anthropic as its thinking budget (reasoning_effort is
documented as ignored there), llama.cpp as chat-template
kwargs, and DeepSeek none/medium/max instead of dropping
them, with the note under the choice matching what is sent;
Gemini's native model list no longer offers embedding-only
models or ids with a models/ prefix the chat endpoint refuses;
capability a /models entry itself reports (OpenRouter
modalities/supported_parameters, LM Studio capabilities,
Anthropic capability flags) is kept, shown in the picker, and
beats the name guess for the photo warning both ways, and the
name guess itself no longer passes blind family members
(Gemma 3 1B, Claude 2, o1-mini, Ministral, Grok 2 text, small
Llama 3.2); error advice follows the provider's dialect, not
just the status -- Gemini's bad-key 400, Anthropic's 529
overload, out-of-credit 429, Ollama's pull-it 404, llama.cpp's
still-loading 503 and missing-mmproj, tools/thinking/vision
unsupported, permission vs key, 413 and 501. Honest limits:
Azure-style addresses that need an api-version query are still
not supported (the query is preserved in storage, not sent),
Anthropic thinking budgets are capped under an 8192-token
reply so a long Claude answer can still cut off and offer
Continue, and a capability no server reports is still a name
guess. 2926 checks.

## 0.99.31 (versionCode 90)
Deep-audit batch 17: property-based storage round-trips, backup
export/import fidelity for every data type, chat export/import,
settings migration from old versions simulated era by era, and
downgrade/upgrade compatibility. Real finds, all fixed: a
duplicated chat id moved the active chat to the duplicate copy
(references now mean the first record that kept the id, in every
list); a duplicate assistant was dropped outright while every
other record type kept theirs under a fresh id; fields a newer
Prizora adds to an assistant, plugin, tool, snapshot, saved
model or attachment were stripped by this version's whitelists,
so a downgrade-then-upgrade silently lost them -- they now ride
through bounded, except secret-named fields, which are dropped
because the keyless-backup machinery only knows this version's
secrets and must never carry a future one in the clear (form-only
fields never ride either); impossible timestamps (Infinity,
negative) survived migration on assistants, plugins, memories
and archives and then turned into null in JSON; storage written
by a newer schema was read and would have been overwritten by an
older copy -- it is now refused by name and left untouched, with
a plain notice to update; a garbled or negative backup version
became the stored version, it now reads as version 1 while a
newer version is still refused; archive metadata kept naming a
photo the backup did not carry, so every later backup reported
it missing forever (and in a browser import the stale names did
the same); and markdown chat export labelled imported system,
tool and other-role messages as the assistant and dropped
message notes. Proven by tests: a rich database with every data
type round-trips exactly through storage files (twice, archives
and staged attachments included) and through a backup (exact
except plugin allowances, which never import), merging your own
backup changes nothing, a single chat imports whole into an
empty phone, 500 seeded hostile databases migrate and
backup-validate idempotently, a pre-feature database upgrades
with the search-off flip running once only, and a v1-shaped
downgrade copy upgrades back whole. Honest limit: a field whose
name looks like a secret, and an unknown enum value this version
cannot honour (a future thinking level, say), still do not
survive a downgrade -- the first for safety, the second because
inventing a meaning for it would be worse than the default.
2897 checks.

## 0.99.30 (versionCode 89)
Deep-audit batch 16: code quality and dead code, duplicated
JS/Java logic drift, comment accuracy, TODOs (none anywhere),
dependency/toolchain, licence/attribution, and a Play Store
readiness gaps list (docs/PLAY_READINESS.md -- report only,
nothing submitted). Dead code removed: three PDF export wrappers
nothing called, two CSS rules for classes nothing emits, an
unused circle drawable, an unused import, and five Java helpers/
constants with no caller. Drift fixed where the assistant dialog
had fallen behind the app: a long single-quoted paste is now
stripped from a search query there too (the app already did), a
bogus stored thinking level maps to medium instead of reaching
the provider verbatim, header values are capped at the app's
8192, and a redacted error message never ends on half an emoji.
The mirrored caps were checked against each other (search 20/5/
240/6, context 10000/20000, clause 280, reply 400000) and agree.
Comments/docs corrected: a title javadoc sat on the wrong
method, and the README claimed a local build generates a fresh
keystore when the build has refused a missing one for a while;
it now also says plainly that no third-party code, fonts or
artwork is bundled. Toolchain is JDK 17 + SDK 34 with no
dependencies at all; the Play list's headline gaps are
targetSdk 34 where Play now requires 36, an app bundle and Play
signing, removing self-update from a Play build, sensitive-
permission declarations (SMS/call log only for the default
assistant role is the hard one), the data-safety form and
privacy policy, and an in-app report path for generated
content. Honest limit: dead-code removal is behaviour-neutral
by construction, so the phone-visible change in this release
is only the dialog drift fixes above.
2862 checks.

## 0.99.29 (versionCode 88)
Deep-audit batch 15: long-running stability, scale (many chats,
connections, assistants, plugins), storage quota/full disk,
clock skew, timezone travel, Android version paths (minSdk 26)
and WebView version differences. Real finds, all fixed: the
drawer built every chat row (up to 20,000), every assistant,
and Settings built every connection/assistant/plugin/memory --
opening them on a big database froze the WebView building DOM
nobody could scroll to, and drawer filtering compared every
chat against every connection and assistant per keystroke.
Lists now build one page with a plain "Show more (N more)",
search still searches everything, and lookups go through maps.
The save cache held the serialised copy of every chat saved
this session, so a long-running app carried the database twice
in memory; it is now bounded, and a cache hit must match the
recorded file size -- a chat or core file truncated to empty
by a full disk was previously trusted as saved and never
rewritten. A compact backoff dated far in the future (clock
set ahead, then corrected) blocked auto-compact until that
date arrived; it is clamped to the longest real backoff.
Flying west across a month boundary reset the Tavily search
count and its dashboard sync, then reset it again flying
home; a stored month one step ahead is now kept. The main
WebView had no renderer-death recovery (the preview already
did), so a renderer crash killed the whole app; it now
rebuilds over the same files. Every dvh size gained a vh
fallback, so a pre-2022 WebView still sizes the app instead
of leaving it height:auto. Screen-action bindings are bounded
like every other cache. Driven at scale in tests: 350 chats,
150 connections, 80 assistants/plugins/memories through the
real UI, 500 streaming saves, full-disk failure at the chat
and core stages with a clean retry, and 12 send cycles in one
session. Honest limit: renderer recovery reloads the page, so
a reply streaming at that moment comes back marked
interrupted, exactly as after an app reclaim.
2853 checks.

## 0.99.28 (versionCode 87)
Deep-audit batch 14: every Settings control driven and then
restart-simulated (a fresh page over the same stored database),
chat operations, the composer and + sheet, attachments,
dictation, and the drawer. The real find was in the composer:
a draft survived a restart, but a photo or file staged beside
it did not -- Android reclaiming the app in the background
silently dropped the chips. Staged attachments now ride on
their chat like the draft, normalised to the same caps as a
sent message (three photos, five files), extracted to media
files on a native save, counted as referenced so backups carry
them and housekeeping sweeps never eat them, renamed and
missing-checked on import like sent attachments, and reloaded
from the imported chats after an import instead of the old
database's in-memory lists writing over them. Sending clears
them, so a sent attachment never stages itself again. Two
smaller stale-tap fixes ride along: removing a staged file
with a stale index took the last file away (splice(-1,1))
instead of none, the way removing a photo already refused;
and a stale Condensed-originals tap opened the active chat's
archives, offering undo/delete for originals nobody asked
about. Dictated words now persist on the same debounced flush
as typed ones, so an app reclaim mid-dictation keeps what was
already heard. Everything else held: thinking, text size,
auto-compact and its percent, context limits, memory, web
search mode/service/keys, voice pick/speed/server, fast
voice, notifications, every phone-access switch, update
checking, plugin permission mode, Circle to Ask, assistants,
connections and model choice all survive a restart showing
what was chosen; edit/regenerate/continue/condense with
archive undo, copy/share/export in every kind, offline
regenerate keeping the reply, drawer search/pin/rename/
export/per-chat switches/drafts, and new-chat defaults all
behave. Honest limit: a file still waiting on its big-or-
scanned choice when the app is reclaimed is not kept -- only
attachments already staged in the composer are.
2809 checks.

## 0.99.27 (versionCode 86)
Deep-audit batch 13: end-to-end journeys, driven through the
real UI -- first run to connect to chat to search to export to
backup to restore, the pill, voice, and error recovery (server
down mid-stream, wrong key, missing model, offline). Two real
journey breaks fixed. Restoring a backup by merge -- the
default -- onto a fresh phone left the imported chats in the
drawer, new chats with no connection, and the empty first chat
in front: merge now adopts the backup's default connection and
model and its active chat where this phone has nothing of its
own to keep, and the import preview names that adoption before
it happens; a phone with a real default or a real chat keeps
both, exactly as merge always promised. And model-list work in
the connection form was not a draft: fetching models against an
edited-but-unsaved address, or curating the list there, rewrote
the saved connection even when the user backed out without
saving, so the picker remembered another server's models for
the old address. Fetching and curating in the form now stay in
the form until Save adopts them (a draft fetched list also
survives going offline before Save). The journeys themselves
are now driven tests: wrong key at setup and at chat, missing
model, offline, search down and back, mid-stream drop with the
partial kept, voice failure and recovery inside one call, pill
adoption, and the full restore round trip.
2757 checks.

## 0.99.26 (versionCode 85)
Deep-audit batch 12: security re-audit end to end -- malicious
model output, malicious backup, malicious MCP/search/plugin
server, malicious file, network attacker, other apps -- and
whether the recent fixes compose. The import preview is the
consent screen for a file somebody else may have made, so
nothing security-relevant hides past its 20-line cap any more:
the default connection and model after a replace, every enabled
plugin, every plain-http-to-a-public-host endpoint, the search
server address and the voice server are named outright, with
cleartext warnings, and assistants/memories are flagged as
instructions the model will follow. Sensitive address parameters
are recognised however spelled (client_secret, accessToken,
sig, api%5fkey, semicolon-separated) in backup stripping,
previews and cross-server redirects alike, and embedded
credentials are stripped by the pill, search and voice paths
themselves, not only by the app's migration. Every key that
becomes a header -- model, search, voice, as MCP already did --
is single-line cleaned, so a pasted or imported newline cannot
smuggle a second header. Error redaction now also hides
client_secret-style labels, more key shapes, URL userinfo,
cookies and private-key blocks. The main page carries a
Content-Security-Policy (no remote images, objects, workers,
form targets or base moves) and its navigation is exact-page
plus http/https/mailto only, so a rendered link cannot fire an
arbitrary app intent. The update check is size-capped like
every other answer. Phone access fails closed if its deny list
cannot be read, one-time codes are redacted from texts and
screen summaries as they already were from notifications,
plugin extra headers get the same screenshot protection as a
shown key, and pill/preview copies are marked sensitive like
the main app's. Known limits stay as they were: a preview page
may still fetch public http(s) (a public name resolving to a
private address is not DNS-checked), and a model/plugin key
typed for a public plain-http address is warned about, then
sent if the user goes ahead.
2722 checks.

## 0.99.25 (versionCode 84)
Deep-audit batch 11: battery and performance, memory leaks,
network efficiency, startup, large-chat rendering, scrolling,
keyboard/IME, split-screen/foldable resizing, theme contrast
and large font scaling. A long chat no longer builds every
message on open: the newest 60 render, "Show earlier messages"
widens the window a page at a time with the scroll anchor kept,
so markdown parsing and synchronous photo reads for thousands
of old messages are gone from startup and Settings returns.
The rendered-markdown cache is bounded (160 replies, about 4M
characters) instead of keeping every reply's HTML for the
session, token estimates are memoised per message so the
context meter stops re-reading the whole history on every
send, and per-chat scroll/window state is pruned when a chat
is deleted. The spectrum strip drifts by transform instead of
repainting every frame, and backgrounding pauses every CSS
animation (the WebView stays unpaused so replies can finish
and notify). Contrast: faint text now clears 4.5:1 on the
lightest surface too (it was 4.37:1), and white text on the
primary gradient, chosen chips and the destructive red clears
4.5:1 (was 4.35:1 and 3.91:1). Enter confirming an IME
candidate on a hardware or foldable keyboard no longer sends
the draft, the chat scroll listener is passive, and fold/
unfold, split-screen dividers, hardware keyboards and Android
font/display-size changes resize the app instead of recreating
it and losing a streaming reply. Extra-large text now reaches
message buttons, hints, timestamps and the footer. Network
was already lean: non-streaming requests allow gzip, only
streams ask for identity so tokens are not buffered.
2695 checks.

## 0.99.24 (versionCode 83)
Deep-audit batch 10: concurrency re-audit, regression hunt over
0.99.14-0.99.23, test-suite quality, build reproducibility, APK
size and the permissions manifest. Two pill sessions each held
their own store lock, so concurrent saves could interleave the
rename dance and lose a chat, and the Tavily pending count could
lose increments; one process-wide write lock now covers pill
saves, the pending count and the app's storage writes. The
phone-access deny list was read-modify-write without a lock (two
switches at once could lose a recorded no), its toggle cache
could be read torn between stamp and kinds, and location warming
could register a listener after switch-off. A share arriving
just as the page became ready could overtake the queued share
ahead of it, resume events during page load were lost despite a
comment claiming they queued, a stale export result could steal
the next export's flight, and cancelling an update before its
connection existed did nothing until the read timeout. Batch 9's
unknown-switch drop let switches named "constructor" or
"toString" through the prototype. Builds are reproducible: same
source, same APK bytes (sorted inputs, pinned dex time and
locale, explicit source encoding, v1 signing explicitly off --
minSdk 26 verifies v2/v3, and the timestamped META-INF files
were 4 KB nothing used). The legacy launcher PNGs are gone --
at minSdk 26 the adaptive icon always wins, so they were 70 KB
nothing could display -- and ACCESS_NETWORK_STATE, which nothing
read, is out of the manifest. The release privacy scan now
covers untracked files too, since the release commit is
`git add -A` (a pending deletion no longer masks a hit), and an
existing tag or release is refused before
anything is pushed. The test suite's equality check no longer
calls NaN equal to null, a hung check fails instead of exiting
silently green, Java test temp folders are cleaned up, and a
broken bundled JDK no longer skips the native tests quietly.
2675 checks.

## 0.99.23 (versionCode 82)
Deep-audit batch 9: README and in-app copy honesty, settings
defaults, provider and plugin catalogs, assistant templates, brand
detection and context limits. Copy that said chats and keys "stay on
this device" now says stored there and sent only to the provider
chosen, in the welcome, the chat footer, Privacy and the README;
the README also stops claiming no calendar/contacts/SMS permission
(the opt-in Permissions switches exist, off by default), an app
"about half a megabyte" (it is under a megabyte), free tiers for
every search service (Brave's allowance needs a card), and
screenshots of the current layout (they show an older version).
Ollama and llama.cpp no longer wear the Meta mark — both names
contain "llama" — and Grok, Kimi, GLM, Cohere, Ernie, MiniMax,
Nemotron, Granite, Jamba, Falcon and SmolLM get their own brand
colours; a bare "phi" and "qvq" are recognised too. The context
meter takes the smallest reported limit instead of the headline
when a provider reports both, knows loaded_context_length and more
field spellings, and caps at the same 10M storage accepts, so a
reported limit no longer vanishes on reload. DeepSeek's default
address is the documented bare host; Ollama and llama.cpp warn
that localhost means the phone, not your computer. GitHub plugins
start at GitHub's read-only address, Supabase's notes say its own
route is a browser sign-in Prizora cannot do yet, and Context7's
anonymous allowance can run out. Imported settings that arrive as
arrays no longer lose their fields on save, unknown phone-access
switches are dropped, duplicating a long-named assistant keeps its
"copy", and the desktop version fallback, stale since 0.99.21,
matches the manifest again. This changelog is now newest-first
throughout, with the missing 0.2.2, 0.11.7 and 0.11.8 entries
restored. 2666 checks.

## 0.99.22 (versionCode 81)
Deep-audit batch 8: localization, dates, drawer, tokens, photos,
camera, overlay layout, updates, errors and empty states. Search
folds accents and case properly (cafe finds café, istanbul finds
İstanbul), matches word by word in any order, and looks through
sources, tools and the assistant/connection names the drawer shows;
search inputs no longer re-render under an IME composition, pinning
keeps your search, an empty rename keeps the old name and says so,
and empty searches offer a clear button. Token estimates weight
Arabic, Cyrillic, Thai and other scripts and emoji honestly, only
the three photos actually sent count, and a poisoned auto-compact
guard can no longer disable condensing for ever. Numbers promote
when they round (1 MB, not 1024 KB; 1M, not 1000k) and decimals,
clocks, weekday names and dates follow the phone's locale; the
export date is the local date, a title cannot forge export
headings, source links survive brackets, and non-Latin chat titles
keep their export filename. Transparent photos flatten onto white
in the browser path too, photos keep selection order, and failures
are named. Camera zoom snaps to the track's step and camera errors
name their real cause. Side safe-area insets and short-landscape
rules keep controls clear of cutouts, and the assistant pill's
scroll area yields in landscape with the keyboard up instead of
pushing its header off-screen. Update progress clamps and derives
from bytes, and provider, network, MCP and voice errors are plainer:
out of credit, too long, refused and cleartext each say what to do,
and HTML error pages and machine codes are not quoted. RTL message
text gets plaintext bidi. 2626 checks.

## 0.99.21 (versionCode 80)
Deep-audit batch 7: document export and extraction, notifications,
key handling and drafts. Nested numbered lists in Word export keep
the parent sequence instead of restarting it, spreadsheet formulas
carry their cached values (and a formula in a table or CSV header
is live), and markdown headings, setext headings, escaped
punctuation and HTML entities survive export as written. RTF
attachments decode in their own codepage (Cyrillic, Japanese and
font-table charsets), an embedded object's visible result is kept
without its binary data, and XML attachments keep CDATA while
comments can no longer smuggle fake text. A hostile PDF ToUnicode
map scans in linear time, mixed-width codes decode by width, and
form XObjects merge the page's resources and keep their graphics
state to themselves. Reply notifications redact secret-shaped
text, say only "A reply is ready" on the lock screen, and tapping
one opens the chat that replied, proved by a one-time token. The
window is screenshot-proof only while a key or password is
revealed. Drafts flush on blur, backgrounding and page hide, not
just on a timer. New encrypted backups use 600k PBKDF2 rounds,
obvious passwords are refused, and a backup whose encryption
settings are out of bounds is refused plainly instead of being
silently clamped. If the phone keystore recovers mid-session,
locked keys unlock without a restart. Filenames refuse Windows
device names and bidi overrides. 2567 checks.

## 0.99.20 (versionCode 79)
Deep-audit batch 6: plugins/MCP, custom assistants, condense and
the context meter, memory, live camera, dictation, notifications,
shortcuts/share, first-run setup, the model picker, thinking/Fast
modes and the sealed code preview. The preview seal had a hole:
model code could open a srcdoc iframe or blob worker — a fresh
realm the socket/WebRTC hook never disarmed — so child frames,
workers, plugin objects, base retargeting and form posts are now
refused by CSP, and the private-host guard also refuses the other
IPv4 spellings (127.1, octal 0177.0.0.1, hex, percent-encoded).
A hostile MCP server dribbling tiny SSE lines froze the app for
seconds (the scanner re-joined its buffer per chunk; now linear,
~8s to ~30ms on the probe), its session id/protocol version and a
pasted token could smuggle a second header, duplicate extra
headers went out in both spellings, contradictory schema bounds
(minLength above maxLength) could get the whole tool list refused,
tool arguments were not checked against schema ranges, and a
looping tools/list cursor was followed without saying the list
was truncated. Models, tools, assistants and memories literally
named "constructor"/"toString" were silently dropped by
prototype-backed seen maps; a hostile /models answer was unbounded
(and an oversize one said the wrong thing); an imported chat's
bogus thinking level went to the provider verbatim; the context
meter counted every stored tool instead of the capped, cleaned
set actually sent, so plugin chats auto-compacted early; a NaN
token count auto-compacted; imported tool activity could bloat
every later request; and inbox-style notifications contributed
only their "5 new messages" summary to "what did I miss" instead
of their lines. Live camera transitions, dictation draft
freezing, share/shortcut staging and first-run setup were driven
and probed with no other bugs found. 2,525 checks.

## 0.99.19 (versionCode 78)
Deep-audit batch 5, fuzzing, performance and accessibility. A
reply full of "[" characters, or a bare URL ending in thousands of
closing parentheses, froze markdown rendering for seconds — and
streaming re-renders constantly, so the whole app hung; both are
now linear. A bare URL touching a code span or a markdown link no
longer swallows it into the link address, and code blocks no
longer print invisible control bytes a model emitted. Touch
targets that were under 44px (settings switches, message actions,
code Copy/Save, pill and photo remove buttons, the context meter)
are now 44px or close to it, keyboard focus is visible, the
faintest text colour meets 4.5:1 contrast on every surface, and
search/memory/slider fields have proper labels for screen
readers. Fuzzing the pure helpers (markdown, actions, search
relevance, migration, URLs, filenames, dates) with over 100,000
hostile inputs, driving every settings section, and checking
process-death restore found no other bugs.

## 0.99.18 (versionCode 77)
Deep-audit batch 4, search and providers. The pill's stream parser
now caps an endless line and tool-call accumulation (index, count,
per-call and total argument caps), and interleaved tool fragments
land on the call they belong to in both the app and the pill.
A 301/302 redirect answering a POST is no longer resent — only
307/308 resend a body, so a plain "moved" cannot run a tool call
twice — and a sensitive token in a cross-server redirect address
is stripped before following. Search citations can no longer
collide when the reply's source list is full: results that cannot
join the list are left out and named as left out, tail-dropped
sources leave the list and the block says not to cite beyond what
it kept, and all search blocks in one reply share a 20,000
character budget. Tool arguments are type-checked against the
tool's own schema before any permission sheet, and a web_search
query must be a string. The pill sanitizes tool-call ids, notes
calls beyond four instead of dropping them silently, and flattens
gathered search snippets into a plain message if the provider
refuses tools mid-reply; the app's flattened fallback now carries
the search snippets themselves, not just a source count. Provider
error shapes (nested, array, detail), refusals and
reasoning_details are read consistently, so a refusal is visible
text instead of an empty reply. A timeout is no longer reported
as the user pressing Stop, and the pill has a whole-reply
deadline across rewrite, searches and rounds. Query rewrites keep
a leading year or model number, and the rewrite request uses
max_completion_tokens without a set temperature on OpenAI
reasoning models. Secret redaction also hides Brave-shaped keys,
Basic credentials, and JSON/header labels such as x-api-key and
X-Subscription-Token.

## 0.99.17 (versionCode 76)
Deep-audit batch 4, storage and import. A failed import now rolls
back: files it created are removed so its chats cannot be adopted
as orphans on the next load, the previous database is restored,
and the safety copy is staged and only becomes the undo once the
import succeeds — a failed import never overwrites the last undo,
and undo itself swaps instead of destroying. A safety copy that
cannot read a condense archive refuses the import rather than
losing those originals on undo. Same-size photos and documents
are compared by content, not length. Import renames stay inside
the name cap and archive photo/file lists are remapped with them.
The unused-file sweep counts backup copies and protects anything
named by the safety copy, a recovery copy or a waiting assistant
chat, and asks first. Merge caps apply to what is stored and
future chat dates are clamped where stored. Credentials embedded
in connection, plugin, voice and search addresses are treated as
secrets: stripped on migrate and in keyless backups, counted as
included keys, and redacted in the import preview. Saving the old
or unreadable recovery copy warns it can contain keys. Share
files prune on startup. The updater accepts only the exact
Prizora.apk asset of the offered tag, the shell acknowledges a
download start, download state survives an activity recreate,
the offered version persists beside the APK, and the download is
synced before it is renamed. Unknown oversize fields and absurd
counts are capped in migrate and backup validation. Atomic
writes use unique temp names and sync their directory. Export
claims success only after the save or share lands, and import
and export wait for live talk, an open pill chat, a stale
preview read and a double tap. Attachment import checks the
batch cap from the provider's declared size before reading,
streams under the remaining cap, times out a hung provider, and
the decoded photo/document caches are byte-budgeted.

## 0.99.16 (versionCode 75)
Deep-audit batch 3, pill, permissions and voice. Phone-access
consent is never read back from a backup copy, and turning a
switch off records a native no first, so "off" is only claimed
when it is true. Screen actions are bound to the app the model
saw, named on the card, one-use and two minutes at most, and
Prizora's own window is never read or tapped. Pill speech
callbacks carry a generation, so interrupted speech cannot eat
the next reply's count. Location warming checks the switch,
forgets its fix when switched off, and respects coarse-only
permission. One-time-code notifications are never kept, the
existing shade is captured when the listener reconnects, and
negated or pasted asks ("I don't want you to read my texts",
a trigger inside a pasted email) share nothing. Circle to Ask
fails closed on the lock screen everywhere, screenshots expire
after a minute, capture frames carry a request generation,
crops are recycled and encoded off the UI thread, and crop
thumbnails are size-capped. Pill dictation lands in the draft
for review like the main app and prefers on-device
recognition; live talk and the mic no longer race a reply, lose
words, or silently consume a circled photo. The WebView camera
gate checks origin and a fresh tap, and permission asks are
serialized. Retry is latest-error only, a circled photo is
re-sent only on its own turn and asks again for a new model,
and the shared-data note survives. A voice-server key never
travels plain http to a public host, a rejected clause is
re-spoken by the phone voice, and a locked key refuses the
server. Pill search matches the app: freshness, Brave news,
Serper top stories, SearXNG answers, word-boundary relevance
with diacritics, rewrite cleaning, and a context budget that
drops whole sources from the tail.

## 0.99.15 (versionCode 74)
Deep-audit batch 2, exports and imports. Word, PowerPoint and
Excel text now spends the stored-text budget once, so long
documents no longer shrink as they grow; an XML part over the
decode cap is reported truncated and decoded consistently.
Invisible text stays out: PDF render mode 3/7 (the OCR layer)
and Word w:vanish runs are not extracted. Spreadsheet cells read
as their number format shows them -- date and time serials,
percents and currency -- instead of bare serials. Zip entry
names and sheet relationship targets are normalised (case,
backslashes, dot segments), a missing sheet target falls back
to workbook order, and an all-hidden presentation says so.
Export parsing is bounded: link/tag floods stay linear, nested
links are depth-capped, and markdown past the export cap is cut
with a note in the document. Spreadsheet export has a total
cell cap, a code-only reply exports its code and headings in
order, and wide tables fit the Word/PDF page with smaller type;
the PDF header repeat cannot loop and the document closes on
every path. The picker and shares read content:// only, never
file:// with the app's privileges. The sealed preview parses
IPv6 hosts properly (expanded loopback, mapped, NAT64 and 6to4
forms of private addresses are blocked) and survives its
renderer dying. PDF preview renders coalesce to the latest page
and closing it never blocks on a render. Saves write a temp
file and replace where the provider allows, orphaned pending
Downloads rows are swept, and share-backup writes off the UI
thread. Transparent photos flatten onto white instead of black,
and a HEIC photo the phone cannot decode says exactly that.

## 0.99.14 (versionCode 73)
Deep-audit fixes: locked keys are bound to their address, so
editing a connection or plugin URL while its key will not open --
or importing a backup that reuses an id at a new address -- drops
the locked ciphertext instead of resurrecting it under the new
server; backup ciphertext only opens for the same address already
on the phone, otherwise it is blanked and the preview says so.
Recovery no longer deletes what it could not read: missing or
wrong-shape chat/core files consult their .bak, rescued chats and
unreadable files survive the first save, a parseable-but-invalid
core gets a recovery copy, and the storage rebuild restores the
core that was there and asks before sweeping unnamed chat files.
The import preview names every connection and plugin with its
address and shows phone-access, web-search and plugin-permission
diffs; "keys included" is computed from the fields, not the
file's claim, and imported phone-access switches never turn on
by themselves. Pill Tavily searches now actually merge into the
app count on load and resume (race-safe, no double count), count
only after a 2xx answer, and a failed first search counts toward
the 5-search cap in app and pill. Streamed tool-only replies keep
their web_search call. Search config is snapshotted at entry and
parsed/counted against the snapshot; search and usage responses
are size-capped. Extra plugin headers are never silently trimmed:
the form enforces its limit with a message, and oversize imported
headers are blanked and reported in the preview.

## 0.99.13 (versionCode 72)
Deep-audit round 2, voice and pill lifecycle: re-showing the pill
now ends the previous invocation first -- microphone, voice, a
streaming turn, a circled crop and its thumbnail, a half-drawn
loop, the voice-server fallback and chat ownership -- instead of
leaving them live in the fresh pill, and a recreated pill rebuilds
its conversation. Setup callbacks landing after the pill hid no
longer answer or speak while hidden, and one question cannot start
two turns while the setup loads. Speech clauses are bounded in app
and dialog (a one-chunk reply no longer hands TTS or a voice
server the whole remainder as one utterance), speech queues are
capped, flushed phone-TTS groups are settled with errors instead
of silence, and a failed voice engine is retried. Permission asks
are one at a time with waiters that leave on timeout; late grants
open no microphone after backgrounding, ending a call or starting
live talk, and a second dictation tap cancels a pending one.
Circle capture discards frames nobody waits for, bounds its size
and loop points, stacks no second consent dialog, and raises no
pill on failure nobody asked for. Only real replies notify,
notifications expire, emptied notifications leave nothing stale,
and a muted camera frame is never sent as live.

## 0.99.12 (versionCode 71)
Deep-audit round 2, phone data and files: contraction
apostrophes are no longer eaten as quotes, so "don't check my
texts, what's on my calendar" shares nothing, and more negated
verbs (tell/show/give/sharing/using/reading/checking) count.
"texts from today/the server/this week" and "notifications
from today" name no sender and share nothing instead of the
unfiltered latest, with per-kind names ("texts from Alex,
calls from Maria"). A two-word name needs a compatible surname
("Sam Lee" never matches "Samuel Jones"), substring contacts
hide beside an exact one, and sender matching is whole-token
("Ann" is not announcement/Hannah, "Sam" is not Samsung).
"contact lens care", "who is Alex in my novel", "what do I have
to do to reset this", "my meeting notes template" and "am I
free in this game" share nothing. Pill action cards are one-use
with screen cards latest-reply-only, matching the web chat, and
used state survives adoption. Export is single-flight until its
terminal result, not a 4-second timer, so overlapping preview
and save cannot cross documents. Spreadsheet formulas must parse
whole (=SUM(, =A1+, =SUM(A1) B2 and =1..2 stay text, =$A$1 is a
formula), percent keeps its written decimals, -$5 is numeric,
and 1,2,3 / $1,200% stay text instead of being rewritten.

## 0.99.11 (versionCode 70)
Deep-audit round 2, web search: pill Tavily searches now count toward
the usage total the app shows (pending count merged on load). Search
queries strip more secret shapes (Tavily/Brave keys, api_key/token/
password assignments, SSNs, phone numbers, URL tokens, quoted walls)
in app and pill. An explicit "search the web for..." works with a
photo/file/crop attached; timeless capital/unit-conversion questions
skip paid search. Relevance filtering runs before the per-domain cap
(registrable domain, so subdomains cannot evade it), source URLs are
credential/token-stripped and capped, the search context budget holds
even with long URLs, rewrite output is validated, a later successful
search clears the stale "model alone" note, duplicate-query guard is
punctuation-insensitive, Tavily sync rejects empty/huge values, fresh
queries ask providers for recent results, and SearXNG local-host
detection is exact (localhost.evil.com is not local).

## 0.99.10 (versionCode 69)
Deep-audit round 2, settings and consent: phone-access switches save
consent only after Android grants and only for the latest tap, all
kinds reconcile on resume, and resume events queue until the page is
ready. Model fetches and connection tests are bound to the exact
address/key/provider they tested; editing a plugin's address, token or
headers clears its stale tool list and retests; plugin toggles are
draft-only until Save; catalog adds are busy per plugin. Memories are
capped, deduped and delete-confirmed; poisoned settings values are
coerced on migration; a second connection added from Settings no
longer hijacks the current chat or default; the update install resume
expires and a cancelled download never auto-installs.

## 0.99.9 (versionCode 68)
Deep-audit round 2, hostile files: Office/PDF extraction now spends
one output budget while parsing (repeated shared strings and form
XObjects cannot expand without bound), zip bombs count every inflated
byte including skipped entries, malformed XML is walked linearly,
hidden sheets/rows/columns/slides and tracked deletions stay out,
sheet names follow workbook relationships, and partial extraction is
reported. Shares accept content URIs only, extraction runs on one
bounded queue with batch/storage caps, hostile intent extras cannot
crash the shell, scanned-PDF page bitmaps are pixel-capped, and the
Live talk shortcut asks for one in-app tap before listening.

## 0.99.8 (versionCode 67)
Deep audit round 2, core: cancelled requests transmit nothing and
https-to-http redirects are never followed; condense snapshots its
connection/model and refuses if the chat changed mid-wait; import is
refused while a reply/condense runs, oversize backup files refused,
media/attachment name collisions get fresh names instead of
overwriting, imported plugin grants stripped, future timestamps
clamped in merge; plugin identity re-verified after the permission
sheet and search-service switches mid-reply refused; SSE parser
bounded with multi-line data support; non-streaming JSON replies
capped like streamed ones; chat idle/overall timeouts; duplicate
connection/plugin/assistant ids regenerated; locked keys can be
explicitly forgotten and the keystore is re-probed on return;
Circle capture generation-guarded with consent/keyguard rechecked
and failures always reported; handoff tokens are a short-lived set
a bogus token cannot burn; pill fails closed without a keyguard and
config landing after hide/lock runs nothing; partly-heard voice
clauses are not re-spoken whole; updater requires the exact
Prizora.apk asset with nonzero size and bounded version parts;
embedded credentials stripped from provider addresses. 2037 checks.

## 0.99.7 (versionCode 66)
Deep audit round 2, exports: spreadsheet formulas are allowlisted (plain
arithmetic over in-bounds refs; WEBSERVICE/HYPERLINK/INDIRECT/NOW stay inert
text), euro/pound keep their currency, long numbers keep exact text,
scientific notation numeric, R1C1/C/R sheet names legal, XML-invalid
characters stripped from Word/Excel, ragged tables keep widest row and
code-span pipes, markdown parser bounded against asterisk/underscore floods,
numeric entities decode, PDF keeps astral letters and orders RTL lines,
Word gets bidi/rtl and real tabs, titles never duplicate (any heading
level), preview dead-states disable Save/Share, preview cache swept and
per-preview token files, share intents carry ClipData grants, MediaStore
publish checked and actual filename reported, HTML preview Save saves the
original code. 2019 checks.

## 0.99.6 (versionCode 65)
Deep audit round 2, batch 1. Phone-data prompt-injection guard: a
turn sharing phone data gets no model-chosen search/plugin tools
and no provider-side search. Texts/calls/notifications filter by
the person named; contacts rank exact-first with ambiguity note;
calendar shows ongoing events, end times and truncation honestly;
notifications expire (48h), dedup by key, removal honoured,
secret/group-summary skipped; app usage aggregated from events
(no weekly-bucket double count); location single-flight with age
cap. App actions: strict calendar times (DST gap rejected, JS and
native agree), bounded end, phone/day/coordinate validation,
honest card details (alarm days, calendar end, map coordinates),
label spoofing stripped, screen cards expire after the latest
reply, every card one-use, non-Latin app names match, weak
lookalike matches refused. Accessibility tap refuses ambiguous,
disabled or huge-ancestor targets. Voice-server fetch-ahead
bounded (3 clauses / 24MB) so a hostile server cannot fill memory.
Relevance rules tightened and synced JS/native (negation/meta
mentions share nothing). 2002 checks.

## 0.99.5 (versionCode 64)
Deep audit, second batch. Phone context is shared more
carefully: scheduling a workout, weather today, how far the
moon is, and power-button questions no longer pull calendar,
location, contacts or screen text. Action cards show the real
maps destination and say how much share/text content is
hidden. Word files keep list start numbers (5, 6, 7 stays
5, 6, 7), task items get one marker, headings 4-6 keep their
level. All-day calendar events show their real day, contact
lookup works for non-Latin names, editing a connection
mid-reply can't redirect it, Continue survives a provider
error, empty replies refuse export, and file timestamps and
long filenames are correct. Same signing key, no new
permissions.

## 0.99.4 (versionCode 63)
Deep audit fixes, no new features. Data safety: an unreadable
main storage file now rescues intact chat files instead of
starting empty over them (the next save would have deleted
them); a backup can no longer inherit keys by keeping an ID
while changing the server address; imported IDs/stats/source
links are sanitized so a crafted backup cannot inject script;
shared exports and backups use one-time file names so an old
share grant cannot read the next file. Privacy: notifications
are only collected while that permission switch is on (and
purged when it goes off), location is shared at ~100 m, a
discarded Circle crop no longer reappears, and the sealed
code preview's socket block cannot be dodged with a fake
<head>. Safety: screen taps match exactly and visibly, one
screen action per reply, the assistant search loop has a hard
round cap, and Stop during a search retry spends no credit.
Files: tall PDF table rows split across pages, spreadsheet
preview is capped instead of freezing, Excel output stays
valid (huge numbers, reserved sheet names, leading zeros),
autolinks survive export, one export at a time. Plus: plugin
permission sheet can no longer soft-lock the app, testing an
edited connection doesn't overwrite its saved model list,
welcome screen doesn't hide existing chats, switches expose
their state to screen readers. Same signing key, no new
permissions.

## 0.99.3 (versionCode 62)
Follow-up searches get their context back. The first search used
the user's raw words, so "so he's not coming back when it's about
to be 2027" in a conversation about one player searched literally
and returned pages about anything coming back in 2027. Now, when
the message leans on the conversation (pronouns, "what about...",
or a short ask naming nothing), the chat's own model first
rewrites it into a standalone query with the names filled in --
one small thinking-off call with a hard timeout, and any failure
falls back to the raw words. Standalone questions search as-is,
no extra call. Sources are also relevance-filtered: near-zero
service scores and pages sharing none of the query's distinctive
words are dropped, so fewer good sources show instead of 20 junk
ones, and the sources line counts what survived. Main chat and
the assistant dialog. Same signing key, no new permissions.
Models are also told the results were found by Prizora's search,
not provided by the user, and to answer directly without
narrating their search process or reasoning in the reply.

## 0.99.2 (versionCode 61)
Web search audit fixes. The search-first orders had a garbled
sentence and never asked for citations: models now cite sources
as [n] matching the numbered sources list (numbering is
reply-wide across search rounds), say plainly when sources
disagree, and prefer the newest/official one. Results are
deduped on normalized URLs, capped per domain, cleaned to
single-line text (fake "[Prizora: ...]" markers in titles are
neutralized), and carry published dates when the service gives
them. Each search's context block is budgeted (~10,000 chars,
snippets shrink from the tail) so five rounds can't swamp a
small local model. Repeating the exact same query in one reply
spends no credit. Timeless explainers and opinions skip the
paid search; short status asks verify. One retry on 429/503
from the search service. Citations are not spoken in voice.
Same signing key, no new permissions.

## 0.99.1 (versionCode 60)
Web search upgrade: each search pulls up to 20 sources (was 5-6)
on Tavily, Brave, Serper, SearXNG, OpenRouter and in the
assistant dialog. The model chooses how many searches a reply
needs to verify its answer -- one for a simple question, more
when sources conflict or don't cover it -- capped at 5 searches
per reply so credits stay bounded. On the user's own search
service the first search still runs before the model is asked,
then a client web_search tool lets it search again (typed chat
and assistant dialog; voice keeps the one pre-search). Unsloth's
own search gets the same choose-your-rounds guidance. Extra
searches show as activity cards, the sources line counts them,
and Settings -> Web search says plainly that more searches can
use more credits. Search stays off by default. Same signing
key, no new permissions.

## 0.99.0 (versionCode 59)
Version bump toward 1.0. No feature changes.

## 0.11.17 (versionCode 58)
Settings audit + reorganize: every Settings tab now follows one
pattern -- short intro line, small uppercase group headers, one
card per group, switch rows inside cards with one short subtitle,
long explanations folded under Details, consistent form labels.
Settings home rows show their description, and each section has
its own icon (no more reused brain/help icons). Long text walls
(auto-compact, web search, notifications, Circle to Ask, plugins,
context) trimmed to a short line plus Details. Nothing removed
or moved; Connections still lives inside Connections. Driven
test clicks all 17 sections and checks the shared pattern.

## 0.11.16 (versionCode 57)
Permissions screen decluttered: one short line per switch, full
explanation collapsed under Details, short header note, mismatch
notes only when Prizora and Android disagree. Example names in
copy/tests genericized, and release.sh now runs a privacy scan
(local untracked name list + personal-email patterns) before
publishing.

## 0.11.15 (versionCode 56)
Fix: Settings -> Permissions never opened in 0.11.14. The two
phone-access bridge helpers were defined in the pure-helpers
section, where the native bridge helpers (private to the app
closure) do not exist, so tapping Permissions threw and the
screen stayed put -- and no phone context was ever shared.
Moved both helpers into the app closure; added a driven
regression test that clicks Permissions (and every other
Settings row) and checks the screen and its nine switches
render. Same signing key, no new permissions.

## 0.11.14 (versionCode 55)
Settings -> Permissions: what the AI can access on your phone, each
kind its own switch, off by default (the photos/files picker stays
on -- Android's picker already asks every time and grants nothing
broad), Android permission requested only when a switch is turned
on. Calendar, contacts, location, photos/files picker,
notifications, app usage, text messages, call log, and screen
access (accessibility), grouped Safe / Sensitive / Powerful with
plain warnings. Data is read on the phone only when the question
is about that kind, in small capped amounts, labelled as data
never instructions, shared only with the chat's chosen model,
and the reply chip names what was shared. Screen actions
(tap/scroll/back/home) are proposed as cards and happen only
when the user taps one. Health Connect skipped.

## 0.11.13 (versionCode 54)
App actions: the model proposes, you tap, your own app confirms.
Ask Prizora to add a calendar event, open Maps directions, set an
alarm or timer, draft a text, call a number, open an app by name,
or share something, and the reply carries a card for it -- nothing
happens until you tap, and the calendar/clock/messaging/dialer app
shows its own screen before anything is saved, set, sent or called.
Texts are drafts only (no send path), calls open the dialer only
(never auto-call), and models are told never to invent a phone
number, address or time. Actions are validated in the app and
again natively before any intent is built; unknown or malformed
actions are dropped. Works in chat and in the assistant pill
(typed). No calendar, contacts, SMS or phone permission, and no
QUERY_ALL_PACKAGES -- the manifest names just the intent shapes a
tapped card can open, plus the normal alarm permission so the
clock app accepts the request. Same signing key.

## 0.11.12 (versionCode 53)
Word documents and spreadsheets, same pattern as PDF. Ask for a
spreadsheet, Excel file, table or budget and the reply's markdown
tables become a real .xlsx -- one sheet per table (a heading names
its sheet), numbers/money/percentages as typed numeric cells,
formulas kept as formulas, styled frozen header with filters; a
csv code block or a plain list of "Rent: $900" items also lands as
usable cells. Ask for a Word doc and the reply becomes an editable
.docx with headings, real list numbering, tables and code. Both get
the Preview / Save / Share card under the reply (spreadsheet
previews as a table of cells, Word previews through the PDF
viewer), save to Downloads, and share with their real filename.
Every reply's Preview + PDF buttons became one Export button
opening a sheet with all three formats, so the row stays calm.
Files are written on the phone (hand-rolled OOXML, no library, no
server, no key). Same signing key, no new permissions.

## 0.11.11 (versionCode 52)
Preview before downloading. The PDF card now has a Preview button
beside Save as PDF (Share on its own row below), and every reply has
a Preview action beside PDF. Preview opens the made PDF inside
Prizora -- one page at a time, swipe or Prev/Next, pinch and
double-tap zoom, pan when zoomed -- without saving anything to
Downloads; the temporary copy lives in the app's private cache and
is deleted when the viewer closes. Save as PDF and Share are right
there in the viewer for when it looks good. Same signing key, no
new permissions.

## 0.11.10 (versionCode 51)
PDF card layout fix. The card put its icon, text and both buttons on
one row, and the buttons claimed the full card width, squeezing the
text into a one-word-per-line column on phone screens. Now the icon
and text sit on their own row with Save as PDF and Share side by
side underneath (stacked full-width on very narrow screens). Same
signing key, no new permissions.

## 0.11.9 (versionCode 50)
Models can make PDFs now. Ask for a PDF, document, handout or cheat
sheet and the model writes the document in markdown -- it is told in
the system prompt that Prizora turns its reply into a real PDF, so it
no longer refuses or tells you to copy text into another app. A PDF
card under the reply saves it to Downloads or shares it, and every
reply has a PDF button beside Copy and Share. The PDF is made on the
phone: title, headings, lists, tables, code blocks, page numbers and
a subtle prism bar, multi-page with proper wrapping. No server, no
key, same signing key, no new permissions.

## 0.11.8 (versionCode 49)
Prizora keeps its own Tavily search count for this phone and month,
with a one-time Sync to the number Tavily's dashboard shows, because
Tavily's usage answer can report less than its dashboard. Both
numbers are shown, and a synced total is never under-reported.
(Entry restored in 0.99.23; it was missing from this changelog.)

## 0.11.7 (versionCode 48)
Tavily usage reads every counter Tavily returns — plan, key and
per-endpoint — and shows the largest, because they do not all move
at once and the dashboard can be ahead of any one of them.
(Entry restored in 0.99.23; it was missing from this changelog.)

## 0.11.6 (versionCode 47)
Tavily usage now shows right under the API key in Settings → Web
search: plan name, credits used of the monthly limit, how many are
left, and a small bar. It checks when the screen opens, after Save,
and after Test search, cached for a minute; checking spends no
credits, and if the check fails search still works. SearXNG says
plainly that self-hosted means no credits to count; Brave and
Serper offer no usage check Prizora can read, so their balance
stays on their dashboard. Same signing key, no new permissions.

## 0.11.5 (versionCode 46)
Web search is off by default now. It can spend your search-service
credits (Tavily and friends), so it only runs when you switch it
on: Settings → Web search sets the default for new chats and the
assistant, the + sheet in a chat (or its 3-dots menu) switches one
chat, and the assistant pill's + row has the same switch for that
chat. A pill above the composer shows while a chat is searching.
Updating flips the Settings switch and existing general chats off
once; after that your choice stays yours. Custom assistants keep
their own web-search switch, as before.

And a greeting never searches, even with search on: "Hello how
are u" was spending a Tavily credit because the skip check matched
one exact phrase at a time. Small talk is recognised whole-message
now, in typed chat, live talk and the assistant dialog, while a
factual question wrapped in a greeting still searches first.
Same signing key, no new permissions.

## 0.11.4 (versionCode 45)
The delete-chat Undo bar gets out of the way faster: two seconds
instead of six. Undo still restores the whole chat inside that
window; when it passes, the chat's condensed archives are cleaned
up as before. Same signing key, no new permissions.

## 0.11.3 (versionCode 44)
Settings back the way it was. The split-out "Your connections" card
from 0.11.2 is gone: the Connections tile and row are back where they
were, and connections live inside the Connections screen again, with
+ Add a connection in there. Nicknames stay in full -- the field, the
Unsloth default fix, and the nickname used everywhere, shown clearly
in the Connections list. Same signing key, no new permissions.

1509 checks passed.

## 0.11.2 (versionCode 43)
Your connections, right in Settings. Saved connections sit on the
Settings home by nickname -- what each one really is, how many models
are on it, and the default -- one tap from their own screen, with Add
a connection on the same card and See all when there are more than
three. Searching Settings for a nickname finds its connection too,
and the plain Connections tile and row step aside while the card
shows, so nothing says the same thing twice.

Connections get nicknames. The connection screen asks for one first
-- "My PC", "Work", anything -- and Prizora uses it everywhere: the
chat header, model picker, assistants, live talk and the assistant
dialog. Leave it empty and the provider's own name is used. A
connection saved under the button it was added with, literally "Add
your own provider", now shows what it really is (Unsloth, say), and
that gentle rename is saved so the overlay agrees; a nickname you
chose is never overwritten. New connections start with the provider's
name, and a custom one with no nickname takes its host. Same signing
key, no new permissions.

1508 checks passed.

## 0.11.1 (versionCode 42) -- a realistic voice you run yourself

Settings -> AI voice now has two plain choices. Phone voice is still
the default, unchanged. My voice server is bring-your-own, exactly
like models: Prizora runs no voice server and the address starts
blank. Point it at Kokoro on your own computer (a folded-away guide
in Settings gives the one Docker line, port 8880, and the Tailscale
or home-network address), or at any service that speaks the OpenAI
way, with your own key. The address is forgiving -- bare host:8880,
with or without http or /v1, or the whole speech address pasted.
Get voices asks the server what it really has; known Kokoro voices
and typing a name are there when it does not list them. Test voice
speaks from Settings and fails in plain sentences. The key is
keystore-encrypted like every other, left out of backups by default,
and never carried to a different server.

Live talk in the app and in the assistant dialog asks for each
sentence as the model streams it, makes the next while the last
plays, and plays strictly in order from memory -- no spoken audio
is ever written to disk. Interrupt and End hang up on anything
still being made. If the server does not answer mid-call, every
sentence still waiting goes to the phone's voice in order, the call
says so plainly and stays on the phone, and the reply is on screen
either way. A cold Kokoro loading its model gets its time; the
watchdog outlasts the server's own timeout instead of killing it.

Honest limits: the computer must be on and reachable, the first
sentence after a cold start can be slow, and spoken replies go to
whatever server you chose -- your own keeps them home, a cloud
voice sees them. Speech recognition is still Android's. Same
signing key, no new permissions, additive data only. 1493 checks,
the request and queue driven against simulated servers -- no real
Kokoro ran in the tests, so it needs a real computer and phone:
run the Docker line, Get voices, Test voice, then a live call in
the app and from the pill.

## 0.11.0 (versionCode 41) -- keys encrypted on the phone

API keys, search keys, MCP tokens and extra MCP headers were plain
text in Prizora's private files. Private meant other apps could not
read them, but a copy of the files was a copy of the keys. Now each
secret is AES-256-GCM on its own -- a fresh random IV the keystore
itself chooses, a 128-bit tag, a purpose string bound in -- under a
256-bit key generated in Android's keystore, StrongBox first where
the phone has the secure chip, the ordinary hardware keystore
behind it, non-exportable either way. Settings -> Privacy & about
says which one the phone gave, and what it does not protect: an
unlocked phone in someone's hand is that person's phone, and chats
are private storage, not this encryption. No fingerprint gate, on
purpose, so the assistant answers when summoned and re-enrolling a
fingerprint costs nothing.

Migration is built to never lose the only copy of a setup. Keys
found plain on the first open are encrypted on the spot, previous-
save .bak, pre-0.5.0 blob and pre-import safety copy included; a
ciphertext is accepted only after it decrypts back to the original,
and any failure keeps the plaintext and keeps working. An existing
keystore key is never regenerated, a new one must prove a small and
an 8k round trip before anything trusts it, a stored value that
will not open is blank-and-locked -- never sent as a key, never
overwritten, replaced only by pasting the key again -- and a phone
whose keystore will not work keeps its keys and says so in Settings
instead of claiming encryption. Decryption runs before migration
bounds any field, ciphertext is stable per field so unchanged saves
stay free, and the assistant shares the one keystore (plain storage
still works before the app's first open). Backups are unchanged
from outside: keys out by default, password-encrypted if chosen,
never this phone's ciphertext; imported keys encrypt on save.

Same signing key, no new permissions, UI unchanged but the privacy
words. 1426 checks, the crypto driven for real in node and on a
plain JVM. Needs the phone: open it (chat works, keys still filled
in), the assistant, and Settings -> Privacy & about for StrongBox
or hardware.

## 0.10.10 (versionCode 40) -- the + sheet, quick things only

Organised cards still left a scrolling menu of settings behind the +.
Now the + is only what you reach for mid-message: Photos, PDFs &
files, Fast answer, and Thinking effort in one row of five -- two
small cards, no group labels, no scrolling.

Nothing was deleted, it moved. A chat's own 3-dots menu in the drawer
now holds its web search and plugins switches (the search/plugins
conflict choice and Forget allowed tools included; Settings still
holds the global switches and the plugin catalog), its assistant,
Condense and the condensed originals, and Export, above the pin,
rename and delete that were always there. Assistants themselves are
in the drawer as before, and the plugins pill above the composer
opens that 3-dots menu. Rows carry the chat they belong to, so a menu
opened on another chat changes that chat, not the one on screen;
condense, archives and the assistant picker open that chat first.
Every bit of copy that pointed at the old + menu points at the 3 dots
now.

Same signing key, no new permissions, data untouched. Needs the
phone: tap + (small sheet, no scroll), then a chat's 3 dots in the
drawer for web, plugins, condense and export.

## 0.10.9 (versionCode 39) -- search first, memory second

A model with a search tool still answered from its training cutoff
("that chip isn't released") and only searched after being told it was
wrong. Unsloth's tools are server-side, with no documented safe way to
force exactly one call, so Prizora does the strong honest thing:
whenever web search runs, the model gets the real date and orders to
call web_search FIRST for anything factual -- current things,
products, versions, prices, dates, specs, benchmarks, whether
something exists -- and never to say something isn't released without
searching. User search services were already searched by Prizora
itself before the model sees the question; now the model is also told
the results outrank its training. In typed chat, an Unsloth reply
that skipped the search it was ordered to do is thrown away and
redone once ("Verifying with the web…"); if it still won't search,
the reply says so plainly. Voice and the assistant don't redo a reply
already being heard or read, they note it. Greetings, creative
writing, writing or fixing code, maths, chat-personal questions, and
questions about an attached photo or file skip the web entirely, so
they stay fast. The assistant also stops labelling a reply "Searched"
without evidence.

## 0.10.8 (versionCode 38) -- the + sheet, organised

Add & options gets the Settings treatment: four grouped cards --
Add (Photos, PDFs & files, Assistant), Tools (Web search, Plugins),
Answer (Fast answer, Thinking effort), This chat (Condense, Export) --
most-used first, single-line rows with the state on the right
("Up to 3", "2 added", the assistant's name, Markdown), and a
subtitle only where the state needs saying: a model that may not see
pictures, search not set up, a chat too short to condense, a thinking
level this connection does not take. The paragraphs moved to
screen-reader labels. Thinking levels are one row of five (None, Low,
Medium, High, Extra) instead of wrapping, Manage rides on the Plugins
row, and the search/plugins conflict choice, allowed-tools reset,
condensed originals and every toggle are exactly where they were.

Same signing key, no new permissions, data untouched. Needs the
phone: open the + sheet (how much scrolling is left), flip web search
and fast answer, pick a thinking level.

## 0.10.7 (versionCode 37) -- swipe a chat away

Chats in the drawer swipe left or right to delete, pinned or not: the
row follows your finger over a red Delete, brightens once it has gone
far enough (a flick counts sooner), then flies out -- or settles back
if you did not mean it. The list still scrolls under a vertical
finger, a tap still opens, and the 3 dots keep their menu exactly
(pin, rename, export, delete); a swipe never starts on them.

No confirmation sheet, because Undo is better: the chat leaves at
once and a bar at the bottom holds it whole -- messages, photos,
condense archives and all -- for six seconds. Archives are only
really deleted when that window closes, and a save that fails puts
the chat straight back instead of pretending.

Same signing key, no new permissions. Needs the phone: swipe a chat
each way, half-swipe one and let go, scroll the list, tap the 3 dots,
and Undo one.

## 0.10.6 (versionCode 36) -- web search lives in Settings

Since web search is on, the icon goes. No globe in the assistant pill
(just +, Ask Prizora, mic, live), no Web chip in live talk either
side, and no Web search pill above the chat composer. One switch in
Settings -> Web search, on by default: it governs the assistant
(typed, mic, live) and how new chats start. A single chat can still
be changed in its + menu, chats that already exist keep their own
choice, custom assistants keep theirs, and "search the web for..."
still searches once in live talk.

Same signing key, no new permissions. Needs the phone: press-and-hold
(clean pill), ask something current, then Settings -> Web search off
and ask again.

## 0.10.5 (versionCode 35) -- web search, always on first

Web search starts on everywhere general: new chats, chats that
already exist (flipped on once by the update, no settings to hunt),
live talk in the app, and the assistant at every press -- the globe
in the pill starts lit violet, typed, mic and live alike. It is
still yours to switch off: in a chat the off stays off, in the pill
the globe turns that press off and the next press starts on again.
A custom assistant keeps its own web-search switch, and a plugin
chat keeps its chosen search/plugins precedence, so this cannot
silently take tools away.

Same honest routing as always: Unsloth's own search or OpenRouter's
where they are real, otherwise your Tavily, Brave, Serper or
SearXNG, otherwise the model alone. With no search route set up, a
message is never blocked and the note appears once per chat, not
under every reply.

Same signing key, no new permissions. Needs the phone: open a chat
(Web search pill on), press-and-hold (globe lit), ask something
current in both.

## 0.10.4 (versionCode 34) -- the pill first

Circle on open was wrong on a real phone: a press should raise the
pill, not a frozen screen. Now it does -- Ask Prizora, +, mic, web
globe, live -- and circling still needs no button: draw a loop on
the screen above the pill and that loop is the request, freezing
this press's picture as the drawing starts, loop and all. A tap
outside still dismisses; a drag that cannot circle (no picture,
protected screen, consent off, live talk, a reply streaming) does
nothing rather than dismiss by accident. Circle on open is off by
default and flipped off once for phones that had it; its switch in
Settings -> Default assistant stays for circle-first people, and
Circle to Ask is still in the + row.

Same signing key, no new permissions, data untouched. Needs the
phone: press (pill), draw a loop above it (crop), tap outside.

## 0.10.3 (versionCode 33) -- the stale circle, and the web in the pill

A real phone again: Circle to Ask on open works, no dialog -- but back
out or shut the screen off while circling and the next press showed
that same frozen window. The circle layer is not a mode, so the lock
screen callback kept it, and onShow never put it down; the picture
could also sit in the layer after being discarded. Now every exit
ends the invocation whole -- screen off, lock screen, hide, destroy:
layer down, loop and crops cleared, picture discarded -- and every
show starts fresh at the pill, circling only with the picture Android
delivered for that press (a late picture replaces, a previous one
never circles). Back from circling is the pill, and a cancelled
circle does not reopen itself that invocation. Circle on open still
opens a fresh circle each press by design; its switch turns that off.

And the web took the circle button's slot in the pill, since circling
is on open now. One tap on the globe -- faint off, lit violet on --
and the question, typed, spoken into the mic, or in live talk (a Web
chip there too), searches first, by the app's own rules and Settings:
Unsloth's web_search or OpenRouter's web plugin where they are real,
otherwise your Tavily, Brave, Serper or SearXNG with a capped query
and snippets labelled untrusted, otherwise a plain note and the model
alone. Sources are one chip in the dialog, list on a tap, saved with
the chat for the app. Off at every press until tapped. Circle to Ask
lives in the + row for circle-on-open off or circling again.

Same signing key, no new permissions, data untouched. Needs the
phone: screen-off then press, and a web question from the pill.

## 0.10.2 (versionCode 32) -- Circle to Ask on open

Call up the assistant and the screen is already frozen, ready to
circle -- no button tap first. A new "Circle to Ask on open" switch
in Settings -> Default assistant, on by default, only acting while
Circle to Ask itself is on. Cancel in the circle layer is the normal
pill, typing, mic and live talk and all.

And the screenshot permission dialog should be gone. It was our bug:
Android ties the assistant screenshot to assist data being fetched
(allowFetchScreenshot &= fetchData in AOSP), so disabling
SHOW_WITH_ASSIST silently meant onHandleScreenshot(null) every time
-- flags 263, "called with nothing," on a real S26 with screen data
allowed. With Circle to Ask on, neither is disabled and the words
and layout Android sends are discarded unread, never used, stored or
sent; with it off, both are disabled and nothing is collected. If a
phone still hands over no screenshot, Circle to Ask goes straight to
Android's own capture dialog with no Prizora button in front of it --
that system consent cannot be bypassed by any app -- and refusing it
brings the pill back. Protected screens stay the pill. Never on the
lock screen.

Same signing key, no new permissions, data untouched. Needs the
phone: whether One UI now hands the screenshot over directly.

## 0.10.1 (versionCode 31) -- Circle to Ask, working on a Samsung

A real phone, first try: circle icon there, "Android did not hand
Prizora a screenshot." Three causes were in the code. The assistant
service disabled the screenshot at bind time if the switch was off
then, so turning Circle to Ask on afterwards changed nothing until
Android happened to rebind. A screenshot delivered before
onPrepareShow was discarded as it arrived. And the lock check read
a field a previous invocation had set. All three fixed: the session
decides from the switch before every invocation, stale pictures go
by age, and the keyguard is asked directly.

And because some phones simply will not hand a third-party
assistant a screenshot, the feature no longer depends on it. The
notice now says what Android actually delivered -- whether the
callback came, whether screen data is blocked in Android settings,
the invocation flags -- and offers Capture my screen: Android's own
capture dialog, one frame in a media-projection foreground service
that stops itself, the pill out of the picture, then straight to
circling. Nothing recorded, nothing written to disk, consent switch
still governing all of it. Two new permissions, both foreground
service declarations Android requires for that capture; no runtime
permission, the system dialog is the consent.

1278 checks. Same signing key, data untouched. Needs the phone:
which path One UI takes, and the drawing feel either way.

## 0.10.0 (versionCode 30) -- Circle to Ask

"U know how with Google gemini u can do circle to search and thr AI
will read the information and u can ask a question about the photo.
Can we make our app do the same." The honest version of yes: Circle
to Ask. Your model reading a photo, not Google's index -- no
shopping results, no web matches, and the settings page says so.

Off by default, one switch in Settings -> Default assistant, with
Android's own screen-data choice on top of it. Assist structure,
the words and layout of the app underneath, stays off always. With
the switch on, Android hands a screenshot when the assistant is
invoked; it waits in memory for that invocation only and is
discarded on every exit, locked included. Tap the circle in the
pill and the screen freezes under a dim; a finger draws a rainbow
loop around anything, or taps it for a sensible box. The crop is
previewed -- "Only this part will be sent, to your model" -- with
Redo and Cancel, and cancel discards. Ask Prizora puts the crop in
the dialog as a chip you can remove, typed or mic or just Send for
"What is this?", the answer streams in the overlay, follow-ups keep
the crop on its turn, and the saved chat carries it as a photo like
any other, drawer and backup included.

A model that probably cannot see is warned about before sending,
never blocked on a guess; a model that rejects the photo gets a
plain sentence naming vision models, crop kept. A protected screen
arrives black and is refused plainly rather than sent; no
screenshot at all says where Android's screen-data choice lives and
to invoke again. Never on the lock screen.

1275 checks: crop bounds, tap box, clamping, consent, protected
detection, vision heuristic, the crop in the request and the saved
chat, and the Settings switch through the real UI. Same signing
key, no new permissions, data untouched. What needs a phone:
whether One UI hands a third-party assistant the screenshot, its
exact screen-data wording, and the drawing feel.

## 0.9.3 (versionCode 29) -- a calmer start, a drifting rainbow

Two screenshots, two kinds of clutter. The start screen greeted
every new chat with a big prism, four tall suggested-prompt cards, a
paragraph explaining the buttons, and a card list of assistants --
a full screen before a word was typed. Now it is the prism with air
around it, "What can Gemma do for you?", three small chips (Explain
something, Write with me, Plan my week) that fill the composer and
send nothing, and your assistants as small chips with their avatars.
No paragraph, no cards, nothing useful removed: voice, files and
sharing are still the buttons they always were, and custom
assistants live in Settings.

And the spectrum line moves. In the assistant pill and dialog, and
across the app's own header, the rainbow cycles slowly from right
to left -- fourteen seconds a cycle, seamless by construction (a
repeating gradient natively, two identical rainbows in one strip in
the app), a drift rather than a light show. It rests when the app
or the dialog is hidden, stands still for reduced motion or a zero
animator scale, and a three-pixel line redrawn twenty times a
second costs a battery nothing worth naming.

1262 checks. Same signing key, no new permissions, data untouched.

## 0.9.2 (versionCode 28) -- sources as one chip

A searched reply on a real phone ended in five full raw addresses --
ESPN, SI, Vavel, CBS, NYT, every character of every URL -- taller
than the answer. Now a reply carries one small chip, "5 sources ·
Searched with Unsloth", and the list exists only when it is tapped:
numbered rows with the story title when the provider gave one (or a
readable name from the page when it did not), the site and domain
underneath in plain names (ESPN, Sports Illustrated, New York
Times, Blazer's Edge), and the whole row tappable to the exact link
that was always there. An unreadable address is just its site. The
searched line rides on the chip and is said once; a searched reply
with no sources still says which search ran. Archived originals get
the same chip. The assistant dialog has no web search, so it has no
sources to clutter -- a dialog chat opened in the app behaves like
any other. Exports still carry the full links, because a file is
where addresses belong.

1256 checks. Same signing key, no new permissions, data untouched.

## 0.9.1 (versionCode 27) -- the photo that went missing at send

Reported from a real phone right after 0.9.0, with screenshots: a
photo picked in Google Photos (1 selected, Done), "What's the status
on this" sent in the main app chat -- and the bubble had no photo,
the context meter sat at about 85 tokens, and the model quite
rightly said it had no context. The image was never in the message,
let alone the request.

The code said why that path could lose it without a word. Photos
were the one attachment still going through the WebView file
chooser: the chooser result, a Google Photos cloud item still
downloading, and an Image decode in the page, with no loading
state, a silent null when the decode produced nothing, no
stageFor/stash for the chat it belonged to, and Send live the whole
time. Anything slow or failed in that gap and the composer simply
had no photo in it. Files and shares never had this bug, because
0.7.0 read those natively.

So photos use that proven pipeline now. The shell opens the same
GET_CONTENT image picker (Google Photos included), reads the Uris
Android granted on a background thread, shrinks and stores them
exactly like a shared photo, and returns every failure by name; a
picker that says yes and hands over nothing is said plainly too.
The composer shows the loading state, Send waits until an
attachment is really staged ("Still loading that attachment"),
the pick lands in the chat it was opened from even if the user
moved, and the browser fallback got the same busy state and honest
failures. The assistant pill's + and Share to Prizora already came
through the native path and are unchanged.

Settings, organised in the same pass because the list had outgrown
the screen: Connections, Assistant, Backup and Updates are quick
tiles at the top, and the sixteen sections sit in four groups --
Models & connections, Chat, Voice & assistant, Data & app -- as
single-line rows in one card each, still a full thumb tall, with
the value on the right. Search looks through titles, descriptions
and keywords exactly as before, coming back lands where you left
the list, and a section a future version forgets to group shows
under More rather than vanishing. Nothing was removed.

1246 checks, including the reported case through the real UI:
native pick, send during loading sends nothing around it, the chip
appears with the typed words kept, the photo itself is in the model
request, saved on the message, and shown in the bubble. Same
signing key, no new permissions, existing data untouched. Needs
the phone: pick the same Google Photos screenshot again and send.

## 0.9.0 (versionCode 26) -- the dialog answers where you are

0.8.0 asked in the pill and answered in the app, and a real phone
said what was wanted instead: a small dialog over the app
underneath, the reply in it, a way to reply back -- and live talk
that stays there too. So the pill now expands in place, on 0.8.1's
inset ground untouched: button, gesture, hidden and side bars, the
keyboard followed frame by frame, and the dialog capped to what is
actually left above both, with the conversation scrolling inside it.

Typed: the question, a thinking indicator (with the app's "your
computer may be loading the model" after a few seconds), the reply
streaming in with basic markdown, an input at the bottom for as many
turns as the conversation takes, stop, copy, try again, the model in
the header with a quick switch over each connection's own list, and
expand to open the same chat in the full app. The mic asks one voice
question into the same dialog through the phone's recognizer. Live
talk is in the dialog as well: prism and spectrum bars, listening,
thinking and speaking, captions both ways, replies spoken clause by
clause in the chosen voice, Done talking, mute, end, a tap on the
prism to interrupt, audio focus that ducks the app underneath and
gives it back, silence that restarts calmly, and a watchdog so it
can never sit on Speaking. The camera stays in full live talk in the
app, said on its button, which opens the same chat there; web
search, plugins, photos and files stay in the app too, because a
fresh pill chat had them off anyway.

Underneath, one native model client for typed, mic and live, sending
what the app would send: every Prizora connection is
OpenAI-compatible chat completions, Anthropic and Gemini included,
with provider detection (a custom-added home Unsloth is still
Unsloth, tools said off), thinking fields, fast voice replies,
memory, the clean retry after a refusal, context overflow final at
once, the redirect policy that never carries a key or a chat to
another server, bounded replies, and errors in plain words with
key-shaped text hidden. Keys are read from the phone's own storage,
sent only to their own server, and never logged. No connection, no
model, offline, a refused key or an unknown answer shape is a plain
dialog with the way out, and the question is kept either way.

The chat is a real Prizora chat, and the storage rule is the part
that matters: the dialog never writes core.json or chats/, because
the app owns those in memory and a full save deletes chat files core
does not name. It writes its own inbox, assistant/<id>.json,
atomically with a revision, mid-reply included; the app adopts
waiting chats on load, on coming back to the front, and when the
dialog hands one over, never one a dialog still has open, and the
inbox file goes only after the save that took it landed. Handoffs
still need the one-time token, now including which chat to open, so
no other app can name one. Screen context is still off, and the
microphone opens only on a tap.

First press from a dark screen, also reported from a real phone:
sometimes nothing appeared and the second try worked. Two causes
were in the code. The config said the assistant could not be
launched from the keyguard, so the system could wake the phone and
swallow that press; and onLockscreenShown hid the session
unconditionally -- but waking the phone is part of that very
invocation, so the lock screen arriving put a fresh pill away,
while a second press got no such callback. Now the system may call
Prizora from the keyguard and what shows is only a locked pill (no
chats, microphone or model, setup unread), a conversation still
never survives into the lock screen, the window asks to turn the
screen on and keep it awake, a plain timer sits behind the rise
animation in case a just-woken frame never comes, a view created
late on a cold start gets the invocation's state, and unlocking
with the pill up makes it usable. Whether Samsung routes every
long-press to the default assistant at all remains the phone's
call, and that part needs the phone.

1231 checks: the dialog's JSON, storage, request building, SSE,
multi-turn, refusals, overflow, nonsense, stop and offline against
simulated servers on a plain JVM; adoption, revisions, the
background-save case, expand, live and setup through the real UI;
insets and handoff as before. Same signing key, no new permissions,
existing chats, connections, keys and everything else untouched.
Not yet verified on a physical phone: the dialog and live talk in a
real assistant window, recognizer and voice behaviour over other
apps on One UI, and the first press from a dark screen.

## 0.8.1 (versionCode 25) -- the pill clears the navigation bar

First real-phone test of the assistant found it at once: the session
window Android hands an assistant is the whole screen behind the
bars, and the pill had only a fixed small bottom margin, so button
navigation hid half of it. The pill is now placed from the window
insets, dynamically: above whichever is taller, the system bars or
the keyboard, plus a consistent floating margin. Button navigation,
gesture navigation, a hidden bar and no bar at all each get the same
comfortable float with no clipping and no bar-sized empty gap, and
changing navigation mode is just new insets on the next invocation.
The keyboard inset already spans the bar's ground, so the two are
never added; on Android 11 and up the pill follows the keyboard
animation frame by frame, and older phones keep the resized window
without counting the keyboard twice. Side insets and cutouts are
honoured in landscape, the pill's width is capped so it stays a pill,
touch targets are 48dp, and the rise waits a frame for fresh insets
so it arrives at its real place instead of rising and jumping. Before
any insets arrive it stands on the navigation bar's declared height,
never under it.

Layout cases (buttons, gestures, nothing, keyboard, side bar, cutout,
nonsense) run on a plain JVM. Same signing key, no data change.

## 0.8.0 (versionCode 24) -- default digital assistant

Prizora can now be chosen as Android's default digital assistant app,
alongside Google and the rest. A real VoiceInteractionService (plus
the session and recognition services Android requires before it will
list an app at all), system-bound only, no new permissions and no
overlay permission: Android's assistant window is the window. The
recognition service refuses honestly, because Prizora recognises
nothing itself -- dictation and live talk still use the phone's own
recognizer.

The assist gesture raises a native dark prism pill over the current
app: drag handle, spectrum line, +, "Ask Prizora", a violet mic and
live-talk bars. The pill asks and the app answers, in a fresh chat on
the model last used, so an open chat keeps its draft, staged files
and any streaming reply. Typed questions are sent because send was
pressed in the pill; the mic asks one voice question through the
existing dictation path; live talk goes straight to listening; +
offers attach photo/file or new chat through the existing sheets.
Tap outside, back, or the lock screen puts it away. No connection or
model lands in setup with the question kept, and no model means no
microphone.

Security and privacy: the pill mints a one-time in-process token for
its handoff, so another app sending a lookalike intent to the
exported MainActivity can at most stage words unsent -- never a model
request, microphone, live talk or file picker. Screen context is
deferred, not quietly taken: the config must declare supportsAssist
or Android refuses to list the app, but the service and every session
disable assist structure and screenshot before showing, and the
callbacks drop anything a phone sends anyway, unread. No wake word,
no background listening, nothing on the lock screen
(supportsLaunchVoiceAssistFromKeyguard is false, and a locked pill
only says to unlock).

Settings gains Default assistant: who holds the job now (RoleManager,
then Settings.Secure, then "unknown" said plainly), a button to
Android's default-apps screen with fallbacks, how to call the pill up,
the side-button caveat, what replacing Google loses, and how to
switch back.

1131 checks: handoff token and forged-intent cases on a plain JVM,
manifest/config/service agreement, status wording, and pill ask,
staged, voice, attach, live, settings and no-connection flows through
the real UI. Same signing key, existing chats, connections, keys,
assistants, plugins, memory and attachments untouched. Not yet
verified on a physical phone: whether One UI lists Prizora and which
gestures it routes, pill window and keyboard behaviour over other
apps, and the side button.

## 0.7.0 (versionCode 23)
Share to Prizora, PDF and file attachments, and app shortcuts.

Prizora is in Android's share sheet (SEND / SEND_MULTIPLE) and the
text-selection toolbar (PROCESS_TEXT): links with their titles,
selected text, photos, PDFs and common documents open a new chat with
everything staged and nothing auto-sent, so the model or assistant is
chosen before sending. A chat already open keeps its draft and its
staged photos/files -- staged items now belong to their chat, which
also fixes switching chats with photos pending. Cold-start shares
queue until the page is ready, recreations never re-share, a share of
only refusals stays where the user was, and the activity is singleTask
so a share over the code preview cannot spawn a second WebView.
Assistant replies gained a Share button (whole-chat markdown export
already existed). Static long-press shortcuts for Live talk and New
chat, plus Settings buttons that ask the launcher to pin either one --
"asked", never claimed placed.

Files are read on the phone by a hand-written, dependency-free reader
(PdfText.java, FileExtract.java; the whole app stays about half a
megabyte, where pdf.js alone would have multiplied it). PDFs: plain and
incremental files, object streams, Flate/ASCIIHex/ASCII85/RunLength,
page tree in document order, inherited resources, form XObjects,
ToUnicode maps for subset CID fonts, Differences, WinAnsi, kerning and
positioned runs, page markers, encrypted files refused by name, hard
bounds on hostile files. Extraction quality is judged, not assumed:
scans and unmapped glyph soup are detected and offered as photos of the
first three pages (PdfRenderer) for a vision model, with the cut said
plainly, or the text anyway. Also DOCX (tables, footnotes, tracked
deletions excluded), XLSX (cached values, empty columns kept), PPTX,
OpenDocument, RTF, and text/markdown/code/CSV/JSON in UTF-8, UTF-16 or
windows-1252. Old binary Office, EPUB, archives, audio/video and
programs are refused by name. No OCR, no PDF decryption, approximate
layout, document pictures not described.

Up to five files per message; chips with pages/slides/sheets, size and
token cost, tappable to preview the exact extracted text. Extracted
text lives in attachments/ files, never in core; the original is not
kept; shared photos are uprighted, shrunk and re-encoded so location
metadata stays behind. A document is re-sent on every turn of its chat
(models are stateless), the context meter counts it, the composer
warns near a known limit, and a file too big for the chosen model asks
first -- a first part sized to that model, the whole file, or skip --
with the model told when it only has the beginning. Contents ride on
the user's turn, fenced and labelled untrusted data, never system
instructions, and can never trigger tools. Files work in live talk once
sent in the chat. Condense names the document it is about to lose,
exports name files without spilling contents, search finds file names,
storage shows and sweeps attachment files, and backups carry extracted
text (older backups name what they lack). Desktop browser fallback
reads text files and refuses PDF/Office honestly.

1092 checks (984 before: native extractor tests against PDFs and
documents built byte by byte -- subset CID, object streams, scans,
encryption, tables, formulas, encodings -- plus caps, untrusted-file
fencing, share parsing, draft preservation, scan and book flows through
the real UI, shortcuts, backup round trip). Also validated outside the
suite against real LibreOffice and LaTeX PDFs (87 pages in about a
second), DOCX/XLSX/ODT/RTF. Same signing key, existing chats,
connections, keys and plugins untouched. Not yet verified on a physical
phone: Samsung share sheet and picker shapes, PdfRenderer page photos,
shortcut pinning on One UI.

## 0.6.3 (versionCode 22)
Tap to focus removed, double-tap to flip instead -- the user's call from
device testing, where tap to focus never worked on the back camera even
after the 0.6.2 timing and continuous-focus fixes. Gone whole, not
hidden: no reticle, no focus constraints, no focus notes, no dead code;
focus stays automatic. Double-tapping the live camera preview now flips
front/back through exactly the same path as the top-right flip button,
which stays where it was -- same freeze-frame crossfade, same
serialization, so double-taps and button taps mid-flip are ignored
rather than queued and rapid taps can neither wedge the camera nor flip
it back by surprise. A single tap does nothing, so no UI waits on a
timer; drags, long presses, far-apart and slow taps never flip; the
prism, captions, pill and call controls live outside the preview
handler and keep their own taps. Double-tap used to reset zoom, so the
zoom pill is now a real button: it stays up while the camera is zoomed
(not a 900ms target), tapping it returns to 1x, it fades at 1x, and a
flip never leaves a stale pill claiming the old zoom. Pinch zoom is
untouched, and the 0.6.2 late-capabilities re-read stays because real
track zoom depends on it. Camera details stay tucked into live tips,
minus the focus verdict. 984 checks (focus tests replaced, not just
deleted). Same signing key, no data change. Not yet verified on a
physical phone: double-tap feel in a real WebView.

## 0.6.2 (versionCode 21)
Tap-to-focus fix from device testing: the front camera focused, the
back camera got the dashed "automatic" reticle. Two causes, both ours.
Capabilities were read synchronously right after getUserMedia resolved,
before the camera was really streaming -- a documented Chromium trap
(crbug 711524) where photo capabilities arrive late -- and the empty
answer was cached for the whole session, so a fast flip to the back
camera lost focus control (and quietly used digital zoom). Capabilities
are now re-read after the first frame, again 500ms later, and on any
tap that would otherwise give up; a poorer answer never replaces a
richer one, and track zoom arriving late is adopted at 1x or held until
the next reset so framing never jumps. Focus also asks for continuous
first: Chromium's Android preview sends no AF trigger for single-shot,
so a camera offering both could ignore every tap. Because optional
advanced constraint sets can be silently ignored instead of rejecting,
applied focus is verified through getSettings() where the phone reports
it -- an ignored point falls back to a plain refocus, ignored focus
altogether gets the honest dashed reticle, and the automatic-focus note
is per camera. New tucked-away Camera details in live talk tips: current
camera label, facing, resolution, capabilities at open vs streaming,
settings now, and the cameras the phone offers, copyable -- so a still-
dashed camera can be diagnosed from one screenshot. Diagnostics first;
no risky lens re-selection. 1010 checks. Same signing key, no data change.

## 0.6.1 (versionCode 20)
Tap to focus in the live camera, a small update asked for in device
testing. Tapping the preview puts a prism-accent reticle exactly where
the finger landed -- it shrinks in and fades like a phone camera --
and focuses at once, never after waiting to see whether a second tap
is coming. The point is mapped properly: preview pixels through the
object-fit:cover crop and the zoom multiplier (digital and real track
zoom land on the same sensor point, because every crop is centred),
with the mirrored front preview flipped back before the sensor hears
about it. Where the track offers an automatic focus mode, Prizora asks
for single-shot focus (and exposure on the same point where offered)
via pointsOfInterest, carrying the current track zoom so the framing
cannot jump; after four seconds focus returns to continuous with the
point released. A track that refuses the point falls back to a plain
refocus for that camera. A phone that exposes no focus control gets a
dashed reticle and one plain note that focus stays automatic, never a
pretend success. Gestures stay separate: pinch zooms, a nearby
double-tap still resets to 1x and then focuses, far-apart taps are two
focuses, drags and long presses do nothing, controls and the prism
keep their own taps, and taps mid-flip are ignored. Flip, camera off
and call end clear focus state. No exposure slider: exposure only
meters on the tapped point where the track really offers it.

986 checks (934 before, 52 new: mapping through cover/zoom/mirror,
capabilities supported/refused/unsupported, gesture distinction,
reticle lifecycle, and the real UI against supported, point-refusing
and unsupported simulated cameras). Same signing key, no data change.
Not yet verified on a physical phone: whether a given Samsung WebView
exposes focusMode/pointsOfInterest for its front and back cameras, and
how fast the lens answers.

## 0.6.0 (versionCode 19)
Context, live talk, updater, performance and the remaining confirmed
annoyances.

The context meter no longer confidently uses a training length or a
headline model limit when the server reports what it actually serves:
actual fields such as llama.cpp `n_ctx`, vLLM `max_model_len` and an
OpenRouter answering provider's limit win, the smallest sane actual figure
is used when several are present, and a manual limit still wins over all.
The count is labelled an estimate and now includes messages, system text,
memory, assistant instructions, the plugin system note and enabled tool
definitions, plus a 1,500-token allowance when search may add results.
Past search results are not counted because they are not resent. The model
and context screen says what is included and what cannot be known in
advance: the exact tokenizer, actual search results and reply length.

Context overflow is recognised across OpenAI-style, Anthropic, Gemini,
llama.cpp, vLLM and generic HTTP 413 errors, without mistaking a successful
reply about context length or a `max_tokens` parameter complaint for one.
It bypasses thinking, tool and photo retries that could only fail again.
Typed chat gets a plain message with **Condense this chat** and **New chat**
instead of raw provider text or a doomed Try again. A condense transcript
that itself overflows is rebuilt once, smaller, then stops plainly if it
still does not fit. Live talk speaks the problem and the way out once and
does not resend the full chat on later turns in that call.

Live talk treats Android speech timeout and no-match as silence: no error
count, no "recognizer keeps hiccuping" warning and a quick restart instead
of growing deaf windows. Real faults still back off. **Done talking** during
a recognizer restart sends heard words immediately or queues a short grace
window for words that arrive as listening resumes. Text-to-speech has a
generous, clause-length and rate-aware watchdog; if the voice engine stops
reporting, Prizora stops it, keeps the reply on screen and in the chat, and
returns to listening instead of sticking on Speaking.

The updater looks again when returning to the app, not only at page load,
while keeping the once-a-day limit and an in-memory hourly throttle. It
refuses to start under a streaming reply, condense or live call, and if work
starts during a download it waits for an explicit Install tap. Native code
cross-checks the offered release version against the GitHub download tag and
the APK's own version name, alongside the existing project URL, redirect,
size, package, newer-version and Android signing checks.

Safe performance work without a rewrite: streaming saves serialize and write
only the streaming chat rather than every chat and core; unchanged files use
exact text comparison instead of repeated hashing; drawer search has a
per-chat index and debounce; finished assistant markdown is cached by exact
message content; scroll restoration anchors to the exact message first;
photos decode lazily; and code and preview documents are held in a bounded
in-memory registry instead of being URI-encoded repeatedly into DOM
attributes. Full chat virtualisation was deliberately not attempted, so a
chat with very many messages still creates DOM for them.

There is an in-app text-size setting (Small, Normal, Large, Extra large),
saved with the other settings and applied across chat, composer, lists,
forms, code, tables and live captions. The sealed code preview is a separate
screen and is unaffected.

Lower confirmed items: bare HTTP/HTTPS URLs are clickable with sentence
punctuation and balanced brackets handled, nested and mixed markdown lists
keep their structure, spoken search no longer treats "search my memory",
"check this chat" or similar local requests as web searches, and thinking
settings say when a chosen level is remembered but not actually sent to the
current provider/model. Connection, search and backup password fields gained
Show buttons where missing. Dictation preserves typing made while speaking
and appends genuinely new speech. Provider, SSE and MCP errors are capped and
key-shaped strings, bearer tokens, secret query values and JWT-like tokens
are redacted. Plain HTTP with a key or token warns outside localhost, while
allowing that a private home or Tailscale network may be intentional.
Streaming content, reasoning and raw response size are bounded without
throwing away what arrived. Typed photos in native storage can use 1280px
(1024px if still very large), so document text is more readable. Preview
wording now says sealed from Prizora, not from the public internet: public
scripts, images and fetch can load, while app data, keys, the bridge and
private networks remain blocked. Background notification wording says the
reply itself depends on Android keeping Prizora running. Corrupt-data
recovery was verified already reachable in Storage & backup rather than
rebuilt.

Assistants and models: "Chat default" thinking really resets prior thinking;
curated-removed models no longer reappear in the assistant picker;
instructions rise from a silent 12,000-character cut to 48,000, show a count
and refuse over-limit saves plainly; and an assistant can select a subset of
enabled plugins instead of all-or-nothing. Models **None** confirms before
renames are destroyed, **Add shown** respects the current search, and the
model picker opens from curated/cached lists with no requests and no keys sent
to every server. Fetch and Refresh are explicit, Refresh all runs in parallel
with a shorter timeout, old lists stay visible on failure, and search focus
and scroll are preserved. A brand-new untested connection may therefore need
one explicit Fetch tap unless saving it just fetched that one connection.

934 checks (873 before, with two old expectations updated for intentional
0.6.0 behaviour: chat-default thinking resets, and code preview carries its
original block by bounded reference). Same signing key and additive data only.
Not yet verified on a physical phone: real recognizer silence and Done timing,
the TTS watchdog against a genuinely stuck voice engine, extra-large text
layout, cached picker feel, typed document-photo readability, and updating
from 0.5.2 with chats and keys intact.

## 0.5.2 (versionCode 18)
MCP trust. A deep scan of plugins found the permission sheet was the
strongest part and almost everything around it leaked around it.

Redirects are followed by hand in the native bridge (HttpRedirects,
no Android imports, driven by tests against simulated servers).
HttpURLConnection's own following ran first: it kept custom auth
headers -- Anthropic's x-api-key, Brave's subscription token, Serper's
key, a plugin's extra headers and MCP session -- on the way to
whatever host the first server named, and its POST behaviour could
fail an MCP /mcp to /mcp/ move cryptically. Now at most five hops,
http/https only, no embedded credentials; same origin (or an
http-to-https upgrade of the same host) resends the whole request,
301/302/307/308 keeping method and body because this bridge talks to
APIs, not forms, and 303 alone becoming a GET; a different server
gets a bodyless GET with public headers only (a keep-list, so a header
nobody thought of cannot leak) or, for anything with a body, nothing
at all -- the move is reported plainly for the user to make.

"Allow for this chat" is bound to what was allowed: server address,
a random plugin identity regenerated when address, token or headers
change (never a hash of the token), the tool as last discovered
(name, description, schema, annotations), and the connection, model
and assistant results go to. Several allowances per tool live side by
side, so switching models asks once each and switching back is
remembered; anything else asks again with the reason on the sheet.
Pre-0.5.2 allowances name none of this, so the first call after
updating asks once more. The sheet shows the full address (secret
query values masked), the server's destructive/read-only/open-world
annotations as its word, where the result goes, and the arguments
whole and expandable instead of 4,000 characters and silence;
arguments past 256k are refused as unreviewable.

The loop is bounded whole: six rounds, eight calls at once, 16 calls
and about 96,000 characters of results per reply, with a plain note
and a final tool-free answer. A denial is remembered for the reply
(the identical call is never sheeted twice; a tool refused twice is
done), tool_call ids are unique across rounds so a local server's
call_loop cannot get a strict provider to refuse a reply after the
tools ran, toggling plugins off mid-reply stops the loop, and a
tool-only turn stays in history, tokens and regenerate included, so
a write that happened is not repeated for having no reply text. Stop
and timeouts send MCP notifications/cancelled where the server allows
it, and the card says honestly that the call may already have
finished there. A restarted server's session refusal (404, a 400/410
naming the session, an initialize-first error) re-initializes once --
only a refusal before the call ran is ever retried -- and any other
failure clears the session so no plugin is poisoned until the app is
killed. MCP answers are capped at 4 MB and scanned once as events
close, not re-parsed whole on every chunk. Tool schemas are rebuilt
per tool from the subset providers agree on ($ref, anyOf, patterns,
type lists and friends cannot kill a request), a tool a provider
names is left out while the rest retry, then plain argument shapes,
and only then no tools. Web search snippets moved out of the system
prompt onto the user's turn, labelled untrusted.

Preview: Android never hands ws/wss or WebRTC to the request filter
that keeps model code off the phone, LAN and Tailscale, so the sealed
document carries a CSP allowing connect-src over http/https only
(where the filter judges every address), WebSockets refuse in plain
words in the error strip, and the WebRTC constructors are removed.
Public scripts, images and fetch still work; a demo needing a live
socket will not connect there. Remaining, stated rather than hidden:
a public hostname that resolves to a private address is still judged
by name, not by DNS, and annotations and tool behaviour between
discoveries are the server's word -- the token is the real boundary.

873 checks (795 before, all still passing; 78 new, including the
native redirect policy against simulated MCP/provider servers in
tests/java). Same signing key, additive data only. Not yet verified
on a phone: a real MCP server that redirects /mcp to /mcp/, a server
restart mid-chat, and how the fuller permission sheet feels.

## 0.5.1 (versionCode 17)
Condense safety. Condense and auto-compact (on by default at 75%) were
a one-way door: older messages, photos, tool results, reasoning,
sources and every code block except the newest were permanently
deleted, any non-empty reply — a refusal, a token-limit cut-off, a
repetition loop — became the chat, tool results were never shown to
the summarizer, a tiny snippet could replace a whole project (an
HTML+CSS+JS chat kept only the JS), a successful condense that left
the chat over the line re-fired after every reply because success
cleared the only guard, and a non-streaming request with a three
minute cap could silently hold a send with no way out.

Originals are now archived per chat before anything is replaced
(`archives/<chat>/<id>.json` in the 0.5.0 file storage, written and
read back before the chat that names it; inline where there are no
native files), with Undo / View originals / Delete archive in the
chat note and the + sheet, stacked condenses undone newest first,
archived photos protected from the unused-photo sweep, archives
carried in backups, accounted in Storage, and removed with their
chat. No archive on disk, no condense: a failed archive write rolls
the whole thing back. Summaries are validated — provider refusal
fields, cut-off finish reasons, refusal wording, too short for the
chat, longer or barely shorter than it, repetition, garble, echoed
transcript or instructions — and a condense that would free no space
is refused; every rejection leaves the chat exactly as it was and
backs auto-compact off (10m/30m/2h/6h plus required growth). Manual
condense asks first in plain words. Auto-compact has real hysteresis:
after a success the chat must grow meaningfully past the size the
condense left, the older part must be worth condensing, a cut-off or
stopped reply is never condensed away on any path (before-send and
manual included), never during live talk, and undoing a condense
keeps auto-compact away for a while. The summary transcript includes
capped tool results, sources, search labels, errors and the chat's
assistant/model context (photos named, not re-sent; reasoning kept in
the archive, not re-sent). Kept code is the current project: newest
substantial block per language in the recent stretch, a much bigger
file beats a snippet, multi-file replies stay together, each block
downloadable and sent to the model. A running condense shows elapsed
time and a loading-model hint and can be cancelled; one holding a
send offers "Skip — send anyway", which really sends. Settings copy
states the limits: the model writes the summary and can miss things,
the archive is not what the model sees, pre-0.5.1 summaries have no
archive.

795 checks (703 before, the manual-condense test updated for the new
confirmation): validation refusals, cut-off plans, the still-over-
the-line re-fire probe, multi-block and snippet-vs-file code, tool
results in the transcript, archive files with photo protection, undo
round-trips including stacked condenses, and through the real UI a
refusal, a cut-off, a cancel, archive/view/undo/delete, backup
inclusion, skip-and-send, no-space-freed and archive-write rollback.
Same signing key, additive data only. Not yet verified on a phone:
the archive files on real storage, a slow local model loading during
a condense, and how the sheets feel.

## 0.5.0 (versionCode 16)
Storage and backup, the deep scan's biggest risk. Up to 0.4.2
everything — chats, photos as data URLs, reasoning, tool results,
keys, plugins, memory — lived in one localStorage value with a
few-megabyte WebView ceiling, and once it filled, saves failed behind
a single toast while the app carried on in memory. There was no
backup at all.

Now: app-private files through a synchronous native bridge, so load
and every save keep their old meaning with no async rewrite.
core.json (connections and keys, assistants, plugins, memory,
settings, chat order), one JSON per chat, one real file per photo
(deduplicated, messages keep a reference, read on demand). Writes
are atomic in the shell (temp, fsync, previous copy as .bak, rename,
paths validated and canonicalised), photos and chats land before
core, deleted chat files go only after core no longer names them,
and a hash cache means a save during streaming touches only the chat
that changed. A corrupt file recovers from its .bak, a chat written
just before a crash is recovered as an orphan, a missing chat is
counted and announced, and unreadable core is never an empty
database.

Migration from prizora.v1 is automatic, idempotent and verified: the
files must read back as exactly the same data with every photo
present before they are used, the old blob is left untouched as a
fallback (visible and deletable in Settings), and any failure
removes the new core and carries on with the old storage, saying so
plainly with a retry in Settings. Same data shape throughout; a
desktop browser keeps localStorage. Stored data is bounded where it
was not: MCP schemas are kept exactly as sent to the model (the
server's unbounded original is gone), runaway reasoning and old tool
results are capped with a marker, remembered model lists capped.

A failed save is a persistent banner on every screen, with Retry,
until a save lands — never a toast again. Settings → Storage &
backup shows chats, photos, core, plugins, recovery copies, total
and free space, and can delete unused photos and remembered model
lists. Backup export is one JSON file the user owns (chats with
photos, connections, assistants, plugins, memory, settings), saved
through SAF or shared; keys are excluded by default, included under
a password (WebCrypto PBKDF2-SHA256 310k → AES-256-GCM, envelope
hides even the chat count), or plain only behind a strong warning
and a confirm. Import picks a file, unlocks it if needed, previews
date, version, counts and keys-or-none, then merges (union, phone
first, newer chat wins) or replaces (phone keys kept wherever the
backup left them blank). Bad, truncated, newer or impossible files
are refused by name and change nothing; every import takes a safety
copy first and can be undone. Unreadable recovery copies are
reachable in the same screen, to export or delete.

Signing-key guards: build.sh refuses loudly when the keystore is
missing instead of silently inventing a key that cannot update
anyone (--create-new-key says it explicitly), and release.sh checks
the APK's certificate against the public fingerprint in
signing-fingerprint.txt before anything is pushed.

703 checks: realistic 60-chat migration with photos, plugins,
assistants, curated models and keys; unchanged saves write nothing;
failure at each stage; corrupt/missing/orphan recovery; keyless,
keyed and encrypted round-trips, wrong password and tampering;
merge, replace, undo, bad imports; the banner through the real UI.
Not yet verified on a phone: the migration itself, WebCrypto in the
WebView, and the SAF/share flows — export a backup first thing and
check your chats survived.

## 0.4.2 (versionCode 15)
Quick wins from a deep scan, all data-compatible: same prizora.v1
storage and signing key, and chats, connections, keys, plugins and
assistants survive exactly (one additive per-chat precedence field,
one additive cut-off flag on a reply).

Plugins are opt-in. Adding a plugin used to offer its tools in every
chat that had never said no, which silently switched Unsloth's own web
search off and printed a note under every reply. Now only a chat (or
assistant) explicitly switched on gets tools; an explicit yes or no
already saved is kept. Unsloth search and plugin tools still cannot
share one request, so a search service of your own in Auto mode runs
alongside plugins, and otherwise the + menu shows a Web search /
Plugins choice — search by default, no note under every reply.
Assistants saved in 0.4.0/0.4.1 with the then-default switch on keep
that setting until changed.

Cut-off replies say so. finish_reason is read from streams and plain
JSON; a token-limit stop gets a plain note and a Continue button that
extends the same reply in place, joining without a repeated tail,
preamble or whole reply (mid-word and mid-code-fence included). Live
talk says it plainly and points at the chat's Continue. A continuation
that fails leaves the cut-off reply untouched, and auto-compact never
condenses a cut-off reply away from its button.

The live camera asks for 1080p (an ideal, never a demand) instead of
accepting a 640x480 default, and the snapshot cap rises from 512 to
1024px, never upscaled, with JPEG quality squeezed only for a very
busy frame. The snapshot is still sent for one turn and never stored.

Code preview: replacement functions instead of strings, so $$5, $&
and friends are no longer rewritten on the way in; an alert/confirm/
prompt loop gets three dialogs and then the screen back; Copy code
copies the model's original block, not the wrapped document; a
self-contained page no longer absorbs unrelated CSS/JS examples
(referenced or plainly-related blocks still combine, left-out blocks
keep their own tabs); standalone ES modules run as modules. Relative
imports still have nowhere to load from in a sealed one-page preview.

Forms: Android Back on the plugin form goes to the plugins list, not
out of the app. Async Test/Fetch completions (plugin, assistant,
connection, search) read back whatever was typed while waiting before
re-rendering, and a plugin test whose address or token changed
meanwhile keeps neither result nor edits lost. Test is not Save —
backing out cancels, token included. A catalog add that finishes
after you left completes quietly instead of hijacking the screen.

Web search sends a query, never the message: code fences and quoted
walls dropped, keys, tokens and addresses removed, the actual
question preferred, hard cap, enforced again where the request is
built (URLs included). "Searched with" needs evidence for OpenRouter
too — a search or citation event, or real sources; a plugin tool call
is not proof of a search.

Regenerate and Edit keep the old chat until the new reply lands
successfully — on screen the proposal streams, but every save writes
the previous messages, so offline, a timeout, a context rejection,
Stop or the app being killed mid-reply restores the old reply and, for
an edit, everything after it. And a slow model switch is explained:
after a few seconds of silence, typed and live, "Still waiting — 12s.
Your computer may be loading the model…", with no false timeout.

620 checks.

## 0.4.1 (versionCode 14)
Camera zoom and flip fixes from device testing. The app itself never
zooms any more: native WebView zoom was already off, so the viewport is
locked too (user-scalable=no), touch-action allows panning only,
multi-touch moves are withheld from the browser, overview rescaling is
off, and the keyboard sizing ignores visual-viewport scale (a magnified
viewport used to shrink the whole app with black space below). The
sealed code preview, a separate WebView, keeps its zoom. The one
zoomable thing is the live camera preview, only while the camera is on:
pinch for real track zoom where the phone offers one (coalesced
applyConstraints, digital fallback if it refuses), otherwise a centred
digital zoom to 5x, with a fading zoom pill, double-tap for 1x, and a
reset on flip/off. The snapshot sent to the model is cropped to the
framing on screen (cover crop divided by digital zoom; track zoom is
already in the frame). Flipping cameras is smooth: the last frame is
held exactly over the preview while the old stream stops and the new
camera opens underneath (Android still refuses a second camera), then
crossfaded away once the new feed is really playing, with the same
serialized flips, fallback and plain note as before — no black screen,
no layout jump. Same storage and signing key. 545 checks.

## 0.4.0 (versionCode 13)
Plugins & MCP tools. A real MCP client over Streamable HTTP in the app:
initialize with protocol negotiation, notifications/initialized,
tools/list with cursors, tools/call, JSON and SSE answers (an SSE stream
is closed once our response arrives, so a server holding it open cannot
hold the chat), Mcp-Session-Id kept and resent with one re-initialize on
expiry, same-origin-only redirects so a token is never carried elsewhere,
timeouts and plain errors. The native bridge now returns a whitelist of
response headers (content type, MCP session, location) — chat streaming
and the sealed preview are untouched. Settings gets a searchable plugins
catalog in categories: one-tap Context7, DeepWiki, Hugging Face,
Cloudflare Docs and Astro Docs (all five verified live against the real
servers during development, including a real Context7 tool call); GitHub
and Supabase with the user's own token (Supabase read-only by default);
a guided your-own-computer entry and any custom Streamable HTTP server,
with optional bearer token, extra headers, test/refresh and per-tool
switches; Vercel, Notion and Sentry listed plainly as needing OAuth sign-in,
with no dead button. No invented integrations.

Permissions are the heart of it: by default a sheet before every tool
call (plugin, tool, arguments, destination) with Allow once / Allow for
this chat / Deny / Stop, an optional once-per-tool-per-chat mode, and no
silent always-allow anywhere. Denials tell the model plainly with no
retry loop; results are labelled untrusted data, capped for the model
and for phone storage; six plugin steps per reply, then one tool-free
round so the reply still ends in an answer. Tool calling in typed chat:
streaming tool_call fragments reassembled by index and non-streaming
answers too, sanitised unique wire names mapped back exactly, activity
cards in the chat, Stop cancels the loop, a provider refusing tools gets
one plain fallback, and past tool turns replay as flattened text so
chats stay valid across providers and model swaps. Plugins are per-chat
(on by default once added, with a pill), per-assistant, and off in live
talk on purpose; with Unsloth they take precedence over its server-side
web search for that reply (enable_tools:false), said under the reply.
Additive schema only (plugins, chat plugins/grants, permission mode,
assistant plugins, message tool activity); same prizora.v1 storage and
signing key. 496 checks, including a simulated MCP server (SSE and JSON,
sessions, expiry, 401), permission allow/deny/grant, the loop, limits,
fallbacks and token isolation.

## 0.3.1 (versionCode 12)
Assistant provider fix, reported from device testing. A new assistant
(blank or template) started at "No preference" in 0.3.0, throwing away
the provider and model the user was already chatting with; it now starts
on the current chat's connection and model (then the default, then a lone
connection), while editing keeps exactly what was saved. Native
<select> dropdowns for connection and model are replaced with in-app
pickers that set form state directly, show the detected provider type
("Add your own provider · Remote Unsloth"), keep typed name/instructions
through every tap, and keep the form's scroll position. An explicitly
chosen model is always applied when a chat starts, even if a local
server's last list only showed the model it had loaded. 409 checks.
Same storage and signing key.

## 0.3.0 (versionCode 11)
Custom assistants and a code preview you can actually find.

Assistants: saved presets with a name, spectrum colour and icon,
instructions, a preferred connection and model, thinking effort, Fast
and web search — created from scratch or from four neutral templates
(Coder, Everyday, Writing helper, Explain simply; nothing is added
until you save it). One tap in the drawer, the start screen or Settings
starts a chat with one; the + options switch or remove it mid-chat.
Applying an assistant writes the chat's own model/thinking/Fast/search
fields, never the global defaults, so a Coder chat cannot hijack plain
new chats and anything can still be changed per chat. Instructions go
with every typed and live-talk message, alongside memory, with the
spoken-style rule still on top in live talk. A connection or model that
is gone falls back to the chat's current model with a plain note. Chats
keep a snapshot of name, colour and instructions, so deleting an
assistant never breaks or silently changes old chats; while it exists,
edits to its instructions reach its chats. Prizora has no temperature
setting, so assistants do not pretend to have one.

Code preview: the old Preview button only appeared when a fence was
labelled exactly html/htm/css/js/javascript — unlabeled HTML became
"code" and was never looked at, SVG/XML/markdown and aliases had
nothing, ```html index.html was not recognised as a fence, and when the
button did appear it was one small text button among Save/Copy. Now
previewable code gets clear Code | Preview tabs: HTML with or without a
doctype, unlabeled HTML sniffed from the code itself, HTML+CSS+JS in one
reply combined into one page (relative style.css/script.js dropped,
public CDNs kept), standalone JS with visible console output, CSS over
demo markup, SVG, and rendered markdown. Python and friends keep
Copy/Save only. The tab appears when a block finishes streaming, never
mid-fence. The preview screen keeps every 0.2.3 seal (separate WebView,
no JavaScript bridge, no app storage or keys, private/LAN/Tailscale
blocked, public CDNs allowed) and adds Reload, Copy code, Save, a
console error strip heard natively in onConsoleMessage, and "Ask model
to fix", which puts the error in the chat composer for you to review —
never auto-sent. Additive schema only (assistants, chat assistantId and
snapshot); same prizora.v1 storage and signing key. 398 checks.

## 0.2.8 (versionCode 10)
Button spacing polish, and the first release delivered through the
in-app updater. One shared .btnstack gap (11px) for stacked buttons,
plus a sibling safety rule so a button placed straight after another
can never touch it again (the model picker's Fetch / Type a model name
buttons did); gapped containers opt out so nothing double-spaces.
Model picker section gap tightened, and the context label in model
subtitles no longer breaks mid-word.

## 0.2.7 (versionCode 9)
In-app updates from GitHub Releases: Settings > App updates with current
version, manual Check for updates, and optional once-a-day check on open.
One request to GitHub's releases API, nothing about the user sent. Newer
releases show version, notes and size; the APK downloads natively with
progress, is size- and package-checked, and opens Android's install
prompt (same signing key required by Android). Plain messages when no
release exists yet, offline, or rate-limited; a new version is announced
once, never nagged. 291 checks.

## 0.2.6 (versionCode 8)
Model fetch + curation + rename,  Fetch models /
Manage models on the connection screen (and from the picker) calls
GET /models with the connection key, Add/Added toggles with search,
Add all/None, manual add by name. Additive schema per connection:
savedModels [{id, displayName?}] + modelsCurated; uncurated
connections keep the full server list exactly as before. Curated
picker shows the user's list even offline; a selected model removed
mid-chat stays until another is picked; models missing from a fresh
fetch are kept and labelled, never deleted; "show all server models
again" escape hatch keeps names. Display names everywhere user-facing
(picker, header, live, drawer, messages, notifications); real id
still sent and drives brand detection. 240 checks.

## 0.2.5 (versionCode 7)
Proper scrolling fix (on a test device: send flew up/down, finish snapped).
Cause: `scroll-behavior:smooth` animated programmatic jumps, and full
renders on send (twice) and finish recreated the scroll container at
the top. Now the scroll container stays alive: user message and pending
reply append in place, finished reply patches in place (open reasoning
box kept), only meter/pills/composer buttons re-render so textarea
focus/keyboard survive. Pinned-to-bottom is state from the user's own
scrolling (hysteresis, touch pauses following, jump-to-latest button);
stream follows instantly only while pinned, readers are never yanked.
Action rows are disabled while busy, never stripped. Unavoidable full
renders (chat switch, edit, condense, settings return) position
instantly before paint, anchored by message. 210 checks.

## 0.2.4 (versionCode 6)
Black-flash fix (typed chat on a test device). Cause: `.msg` had a 250ms
`rise` entry animation starting at opacity 0, while streaming replaced
the reply node every 120ms and full renders at send/finish rebuilt
every message — the fade restarted faster than it could finish.
Messages have no entry animation now; the streaming reply is patched
in place (node, header, thinking dots and open reasoning box persist,
only changed parts update, unchanged HTML repaints nothing). Live talk
hardened too: captions/partials coalesced to ~12 repaints/sec (speech
clauses immediate), unchanged phase/captions not rewritten, rms meter
throttled, spectrum bars animate transform instead of height.
WebView/window background already matched the app (#0B0B12). Streaming
save stays 1.5s (mid-stream recovery kept). 187 checks.

## 0.2.3 (versionCode 5)
Full bug scan. Reported issues: model told the live-camera snapshot is a
fresh camera view (no "I can't see live view"); camera flip stops the old
stream before opening the other camera, works in every call state. Plus
~30 audit fixes: sealed native PreviewActivity (iframe could reach the
bridge), stale recognizer sessions, transient ERROR_CLIENT, auto-compact
repeat, streaming persistence/pending cleanup, corrupt-data salvage,
per-service search keys, provider-dropdown URL, Tailscale/LAN scheme
guessing, 422 retry, honest search label, timeouts, clipboard sensitive.
179 checks. Same storage/signing.

## 0.2.2 (versionCode 4)
No notes for this version survive in this repository; the entry is
kept so the version history has no silent gap.
(Entry restored in 0.99.23.)

## 0.2.1 (versionCode 3)
Bug fixes from device testing: Done talking owns the turn (final,
silence/800ms partial, no-match error, or end-only all send heard words;
empty gives feedback; native partials include unstable tail), and
provider detection regardless of chosen type (sk-unsloth- keys,
unsloth/ model ids, exact cloud hosts) so a Custom-added Unsloth gets
native web search and thinking fields. Provider type editable in the
connection form, with detected note. Same storage/signing. 137 checks.

## V2 (0.2.0, versionCode 2)
Full web parity: live talk (native SpeechRecognizer + TextToSpeech, prism
call screen, camera snapshots via getUserMedia, voice search), photo
attachments, memory, condense + auto-compact (50-90%), context meter +
tokens/sec, web search modes (Auto / Provider's own / Tavily-Brave-Serper-
SearXNG; no server built-in on Android), chat search/pinning/export, code
copy/save/sealed preview, clean composer + grouped settings, dictation,
optional reply notifications. Permissions now also RECORD_AUDIO, CAMERA,
POST_NOTIFICATIONS. Same prizora.v1 storage, same debug keystore — updates
over 0.1.0 keeping connections/chats/keys. Tests: tests/prizora.test.js
(119 checks). Remaining: agents/tools (removed on purpose), system prompt
presets, Play release work.

## V1 (0.1.0, versionCode 1)
First-run setup; multiple connections (OpenAI, Anthropic, Gemini, OpenRouter,
DeepSeek, Remote Unsloth, llama.cpp, Ollama, custom) with device-only keys;
model picker grouped by connection + manual entry; saved chats on device;
streaming replies with stop, thinking display, markdown/code/copy,
edit/regenerate, thinking effort + Fast answer; Unsloth native web search
with sources when detectable; brand marks by model; settings + privacy note.
All provider traffic goes through the native HTTP bridge (no browser CORS).

## Install (sideload)
Copy Prizora.apk to the phone, tap it, allow "install unknown apps" for the
app you opened it from if Android asks, then Install. Updates install over
the top as long as they are signed with the same debug keystore.
