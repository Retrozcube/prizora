package com.retrozcube.prizora;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.net.ConnectException;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.UnknownHostException;
import java.nio.charset.Charset;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.net.ssl.SSLException;

/**
 * One reply, over the wire, the way the app's own bridge does it.
 *
 * HttpRedirects carries the request, so a key and a chat go to the
 * server the user set up and nowhere a redirect names. Tokens
 * stream to the dialog as they arrive; a server that answers one
 * JSON object instead still counts; a 400 or 422 with thinking
 * fields present gets exactly one clean retry without them, as in
 * the app, and a context overflow is final at once rather than
 * retried doomed. The reply is bounded, Stop really disconnects,
 * and every failure comes back as a plain sentence with any
 * key-shaped text hidden -- providers do echo keys, and neither
 * the dialog nor the saved chat may carry one.
 *
 * No Android imports: the tests run this against a small local
 * server speaking Unsloth, cloud, refusal and nonsense.
 */
final class AssistantModelClient {

    static final int CONTENT_MAX = 400000;
    static final int REASONING_MAX = 200000;
    private static final int BODY_MAX_CHARS = 12000000;

    interface Listener {
        /** More reply or thinking has landed on the message. */
        void onDelta();
    }

    static final class Result {
        boolean cancelled;
        boolean timedOut;
        boolean capped;
        boolean droppedOptional;
        /** The final bare retry dropped the tools pair / search
         *  plugins too, so provider search did not run. */
        boolean droppedPair;
        String error;
        String note;
        String finishReason;
        boolean sawSearch;
    }

    private final AtomicBoolean cancelled = new AtomicBoolean(false);
    /* Whole-reply deadline (batch 4): per-socket timeouts alone
       stack across rewrite + searches + rounds without limit.
       Timeout is distinct from the user stopping the pill. */
    private volatile long deadlineMs = 0;
    private final AtomicBoolean timedOut = new AtomicBoolean(false);
    long totalTimeoutMsForTest = 0;

    /* Whole-reply deadline on a monotonic clock (batch 24): a
       wall jump forwards used to time a healthy reply out, and
       backwards stretched the cap without limit. */
    private static long monotonicMs() {
        return System.nanoTime() / 1000000L;
    }

    private boolean pastDeadline() {
        if (deadlineMs != 0 && monotonicMs() > deadlineMs
                && !cancelled.get()) {
            if (timedOut.compareAndSet(false, true)) {
                HttpURLConnection conn = live;
                if (conn != null) {
                    try { conn.disconnect(); } catch (Exception ignored) { }
                }
            }
            return true;
        }
        return timedOut.get();
    }
    private volatile HttpURLConnection live;
    /** Tests substitute simulated servers; the phone never does. */
    HttpRedirects.Opener opener;
    /** Counts a pill Tavily search toward the app's usage total,
     *  with the key the search actually used. */
    interface TavilyCounter { void count(String key); }
    TavilyCounter tavilyCounter;
    /** Round 10: fresh search config, re-read before an extra
     *  search so a service/key changed mid-reply is refused, as
     *  in the app, instead of spending on the frozen snapshot. */
    interface SearchConfigSupplier {
        AssistantCore.Config currentSearchConfig();
    }
    SearchConfigSupplier searchConfigSupplier;
    /** Test seam: total budget for one search response body. */
    long searchBodyTimeoutMsForTest = 0;

    void cancel() {
        cancelled.set(true);
        HttpURLConnection conn = live;
        if (conn != null) {
            try {
                conn.disconnect();
            } catch (Exception ignored) { }
        }
    }

    boolean isCancelled() {
        return cancelled.get();
    }

    /**
     * Fill the generating message. Runs on the caller's thread --
     * never the UI thread -- and calls the listener from there.
     */
    Result send(AssistantCore.Config config, AssistantCore.Connection conn,
                AssistantCore.Chat chat, AssistantCore.Message msg,
                boolean voice, Listener listener) {
        return send(config, conn, chat, msg, voice, false, listener);
    }

    Result send(AssistantCore.Config config, AssistantCore.Connection conn,
                AssistantCore.Chat chat, AssistantCore.Message msg,
                boolean voice, boolean searchOn, Listener listener) {
        return send(config, conn, chat, msg, voice, searchOn, "", listener);
    }

    Result send(AssistantCore.Config config, AssistantCore.Connection conn,
                AssistantCore.Chat chat, AssistantCore.Message msg,
                boolean voice, boolean searchOn, String phoneContext,
                Listener listener) {
        Result result = new Result();
        long totalMs = totalTimeoutMsForTest > 0 ? totalTimeoutMsForTest
                : voice ? 5L * 60 * 1000 : 15L * 60 * 1000;
        deadlineMs = monotonicMs() + totalMs;
        // Search config frozen at entry (0.99.14): kind, key and
        // address as they were when the reply started. Parsing and
        // counting answer to the snapshot, never to a config that
        // changed mid-flight.
        final AssistantCore.Config searchConfig =
                new AssistantCore.Config();
        searchConfig.searchKind = config.searchKind;
        searchConfig.searchKey = config.searchKey;
        searchConfig.searchKeyLocked = config.searchKeyLocked;
        searchConfig.searchUrl = config.searchUrl;
        searchConfig.searchMode = config.searchMode;
        searchConfig.webSearch = config.webSearch;
        // Web (0.10.3), the app's routing: the provider's own search,
        // the user's service first and its snippets on the turn, or a
        // plain note and the model alone. Never a pretend search.
        AssistantSearch.Route route = new AssistantSearch.Route();
        String searchContext = "";
        String searchNote = null;
        String serviceLabel = null;
        int searchRounds = 0;
        int searchContextUsed = 0;
        java.util.List<String> gatheredContexts =
                new java.util.ArrayList<String>();
        java.util.List<String> searchedQueries =
                new java.util.ArrayList<String>();
        // Circuit breaker (round 4): a final key/credit/rate
        // failure fails every retry the same way.
        final boolean[] searchDead = new boolean[1];
        if (searchOn) {
            String provider = AssistantCore.detectProvider(conn, chat.model);
            route = AssistantSearch.route(searchConfig, provider);
            AssistantCore.Message last = chat.lastUser();
            String query = AssistantSearch.queryFrom(
                    last == null ? "" : last.content);
            // A hello, a poem, or a question about the circled crop
            // answers at once, tools off (0.10.9).
            String lastText = last == null ? "" : last.content;
            boolean explicitSearch = lastText.toLowerCase(java.util.Locale.US)
                    .matches(".*\\b(search|look up|google|check online|browse)\\b.*")
                    && lastText.toLowerCase(java.util.Locale.US)
                    .matches(".*\\b(web|online|internet|for|up)\\b.*")
                    && !lastText.toLowerCase(java.util.Locale.US)
                    .matches(".*\\b(don'?t|do not|without|no)\\s+"
                            + "(search|searching|look(ing)?\\s+(it\\s+)?up|brows).*");
            if (!AssistantSearch.needsVerification(lastText)
                    || (!explicitSearch && last != null && last.image != null
                            && last.image.length() > 0)) {
                route = new AssistantSearch.Route();
            }
            if ("unavailable".equals(route.kind)) {
                // On by default (0.10.5), so no route is noted once
                // per chat and route, never under every reply.
                String noteKey = conn.id + "|" + config.searchMode
                        + "|" + provider + "|" + searchConfig.searchKind
                        + "|" + (AssistantSearch.serviceConfigured(searchConfig)
                                ? "set" : "unset");
                if (!noteKey.equals(chat.searchUnavailableNoted)) {
                    chat.searchUnavailableNoted = noteKey;
                    searchNote = "Web search is on, but it didn't run. "
                            + route.reason;
                }
                route = new AssistantSearch.Route();
            } else if ("service".equals(route.kind)) {
                chat.searchUnavailableNoted = null;
                serviceLabel = route.label;
                // Follow-ups get their names back before searching
                // (0.99.3), as in the app; failure keeps raw words.
                java.util.List<AssistantCore.Message> prior =
                        new java.util.ArrayList<AssistantCore.Message>();
                for (AssistantCore.Message m : chat.messages) {
                    if (m != msg && m != last && m.content != null
                            && m.content.length() > 0
                            && ("user".equals(m.role)
                                    || "assistant".equals(m.role))) {
                        prior.add(m);
                    }
                }
                if (AssistantSearch.rewriteNeeded(query, prior.size())) {
                    query = rewriteQuery(conn, chat, prior,
                            last == null ? query : last.content, query, voice);
                    if (cancelled.get()) {
                        result.cancelled = true;
                        return result;
                    }
                }
                msg.searching = true;
                if (listener != null) listener.onDelta();
                try {
                    java.util.List<AssistantSearch.Source> found =
                            runSearchService(searchConfig, query);
                    if (cancelled.get()) {
                        result.cancelled = true;
                        return result;
                    }
                    searchRounds = 1;
                    msg.searches = 1;
                    searchedQueries.add(query);
                    if (!found.isEmpty()) {
                        for (int i = 0; i < found.size(); i++) {
                            found.get(i).num = i + 1;
                        }
                        AssistantSearch.ContextInfo info =
                                new AssistantSearch.ContextInfo();
                        searchContext = AssistantSearch.contextText(
                                query, found, route.label,
                                AssistantSearch.CONTEXT_MAX, info);
                        searchContextUsed += searchContext.length();
                        gatheredContexts.add(searchContext);
                        for (AssistantSearch.Source src : found) {
                            if (info.kept.contains(Integer.valueOf(src.num))) {
                                msg.sources.add(src);
                            }
                        }
                        msg.searchLabel = route.label;
                    } else {
                        searchNote = route.label.replace("Searched", "Search")
                                + " found nothing, so this answer is from the model alone.";
                    }
                } catch (Exception e) {
                    if (cancelled.get()) {
                        result.cancelled = true;
                        return result;
                    }
                    // A failed first search still counts toward
                    // the cap (0.99.14): it may have spent the
                    // credit, and five more would break the limit.
                    searchRounds = 1;
                    msg.searches = 1;
                    searchedQueries.add(query);
                    if (e instanceof SearchHttpException) {
                        int st = ((SearchHttpException) e).status;
                        if (st == 401 || st == 402 || st == 403
                                || st == 429) searchDead[0] = true;
                    } else {
                        // No status (round 10, as in the app):
                        // unreadable answer, timeout, unreachable
                        // -- retrying spends again the same way.
                        searchDead[0] = true;
                    }
                    searchNote = "Web search failed ("
                            + AssistantCore.redactSecrets(
                                    String.valueOf(e.getMessage()), 200)
                            + "), so this answer is from the model alone.";
                }
                route = new AssistantSearch.Route();
                msg.searching = false;
                if (listener != null) listener.onDelta();
            } else {
                chat.searchUnavailableNoted = null;
                msg.searchLabel = route.label;
                // Provider search runs inside the model request.
                msg.searching = true;
                if (listener != null) listener.onDelta();
            }
        }
        /* Injection guard (round-2 audit), as in the app: phone
           data is untrusted text, so on a turn that shares it the
           model gets no model-chosen search and no provider-side
           search that could carry private data into a query. The
           guaranteed first pre-search above used only the user's
           own words. */
        boolean phoneShared = phoneContext != null
                && phoneContext.trim().length() > 0;
        if (phoneShared && ("unsloth".equals(route.kind)
                || "openrouter".equals(route.kind))) {
            route = new AssistantSearch.Route();
            msg.searchLabel = null;
            msg.searching = false;
        }
        final String searchKind = route.kind;
        currentProviderSearch = "unsloth".equals(searchKind)
                || "openrouter".equals(searchKind);
        final String context = searchContext;
        // AI-chosen extra searches (0.99.1), typed dialog only: the
        // first search above is guaranteed, then the model may call
        // web_search again to verify, capped in the loop below. A
        // spoken reply keeps the one pre-search.
        boolean searchTool = serviceLabel != null && !voice && !phoneShared;
        boolean toolsDropped = false;
        boolean emptyRetried = false;
        // Round 10, as in the app: typed Unsloth reply with no
        // search event gets one redo, told plainly. Voice never
        // redoes (the first answer may already be spoken).
        boolean verifyRedone = false;
        String unverifiedContent = null;
        String unverifiedReasoning = null;
        // Round 14: a restored verify answer must not claim the
        // clean retry its redo rode; the flags go back with it.
        boolean droppedOptionalBeforeVerify = false;
        boolean droppedPairBeforeVerify = false;
        int optionalModeBeforeVerify = AssistantCore.OPTIONAL_FULL;
        // Round 9: the empty-after-search retry must not run
        // provider search a second time (a second paid search
        // for the same reply).
        boolean providerSearchOff = false;
        java.util.List<Object> extra = new java.util.ArrayList<Object>();
        java.util.Set<String> usedCallIds = new java.util.HashSet<String>();
        int callSeq = 0;
        int optionalMode = AssistantCore.OPTIONAL_FULL;
        /* Hard round cap (audit 0.99.4): searches were capped, but
           duplicate/empty/unknown tool calls looped forever,
           billing a model request each round. */
        int rounds = 0;
        while (true) {
            if (pastDeadline()) {
                result.timedOut = true;
                result.note = "The server took too long, so Prizora "
                        + "stopped waiting.";
                break;
            }
            if (++rounds > 12) {
                result.note = "The model kept asking to search, so "
                        + "Prizora stopped it there.";
                break;
            }
            int contentBefore = msg.content.length();
            int reasoningBefore = msg.reasoning.length();
            AssistantCore.Request request = AssistantCore.buildRequest(
                    config, conn, chat, msg, voice, optionalMode,
                    providerSearchOff ? "none" : searchKind, context,
                    phoneContext == null ? "" : phoneContext,
                    extra, searchTool && !toolsDropped,
                    // Round 14, as in the app: the empty-reply
                    // retry forces thinking off, not just tools.
                    emptyRetried ? "none" : null);
            Attempt attempt;
            try {
                attempt = attempt(request, msg, listener);
            } catch (Exception e) {
                if (unverifiedContent != null) {
                    // The verify redo failed outright: the
                    // original reply stands, as in the app.
                    msg.content = unverifiedContent;
                    msg.reasoning = unverifiedReasoning;
                    msg.sources.clear();
                    unverifiedContent = null;
                    result.droppedOptional = droppedOptionalBeforeVerify;
                    result.droppedPair = droppedPairBeforeVerify;
                    optionalMode = optionalModeBeforeVerify;
                    if (cancelled.get()) {
                        result.cancelled = true;
                    } else {
                        result.note = join(result.note,
                                "The model didn't search, and Prizora's "
                                + "one verify retry didn't land, so this "
                                + "answer is from the model alone.");
                    }
                    return result;
                }
                if (cancelled.get()) {
                    result.cancelled = true;
                    return result;
                }
                String provider = AssistantCore.detectProvider(conn, chat.model);
                result.error = friendlyNetworkError(e, request.url)
                        + ("unsloth".equals(provider)
                                ? " For Remote Unsloth, check your computer is on, "
                                        + "Unsloth is running, and Tailscale is connected on both."
                                : "")
                        + (msg.content.length() > 0
                                ? " The connection dropped mid-reply, so the reply above may be unfinished."
                                : "");
                return result;
            }
            if (attempt.cancelled || cancelled.get() || timedOut.get()) {
                if (unverifiedContent != null && !attempt.capped) {
                    msg.content = unverifiedContent;
                    msg.reasoning = unverifiedReasoning;
                    msg.sources.clear();
                    unverifiedContent = null;
                    result.droppedOptional = droppedOptionalBeforeVerify;
                    result.droppedPair = droppedPairBeforeVerify;
                    optionalMode = optionalModeBeforeVerify;
                }
                result.timedOut = timedOut.get() && !cancelled.get();
                result.cancelled = !attempt.capped && !result.timedOut;
                result.capped = attempt.capped;
                result.finishReason = attempt.finishReason;
                if (result.timedOut) {
                    result.note = "The server took too long, so Prizora "
                            + "stopped waiting.";
                }
                break;
            }
            if (AssistantCore.isContextOverflow(attempt.status, attempt.text)
                    || (attempt.sseError != null
                            && AssistantCore.isContextOverflow(400, attempt.sseError))) {
                if (unverifiedContent != null) {
                    msg.content = unverifiedContent;
                    msg.reasoning = unverifiedReasoning;
                    msg.sources.clear();
                    unverifiedContent = null;
                    result.droppedOptional = droppedOptionalBeforeVerify;
                    result.droppedPair = droppedPairBeforeVerify;
                    optionalMode = optionalModeBeforeVerify;
                    result.note = join(result.note,
                            "The model didn't search, and Prizora's "
                            + "one verify retry didn't land, so this "
                            + "answer is from the model alone.");
                    return result;
                }
                if (msg.content.length() == 0) {
                    result.error = AssistantCore.CONTEXT_OVERFLOW_MESSAGE;
                } else {
                    result.note = AssistantCore.CONTEXT_OVERFLOW_MESSAGE;
                }
                return result;
            }
            if ((attempt.status == 400 || attempt.status == 422)
                    && msg.content.length() == contentBefore
                    && optionalMode != AssistantCore.OPTIONAL_BARE
                    && (request.hadOptional || request.hadKeep)) {
                // Round 14, as in the app: the first clean retry
                // drops only droppable fields and keeps the
                // enable_tools pair / search plugins -- so a verify
                // redo can still verify. Only a second refusal
                // goes truly bare, and a verify redo never spends
                // that one: without the search switch it cannot
                // verify, so the original answer stands instead,
                // claiming no clean retry it never rode. The guard
                // is this round's text, not the whole reply's, and
                // earlier rounds' reasoning is kept.
                boolean bareNext = !request.hadOptional;
                if (bareNext && unverifiedContent != null) {
                    msg.content = unverifiedContent;
                    msg.reasoning = unverifiedReasoning;
                    msg.sources.clear();
                    unverifiedContent = null;
                    result.droppedOptional = droppedOptionalBeforeVerify;
                    result.droppedPair = droppedPairBeforeVerify;
                    optionalMode = optionalModeBeforeVerify;
                    result.note = join(result.note,
                            "The model didn't search, and Prizora's "
                            + "one verify retry didn't land, so this "
                            + "answer is from the model alone.");
                    result.sawSearch = false;
                    break;
                }
                optionalMode = bareNext ? AssistantCore.OPTIONAL_BARE
                        : AssistantCore.OPTIONAL_CLEAN;
                result.droppedOptional = true;
                if (bareNext) result.droppedPair = true;
                if (msg.reasoning.length() > reasoningBefore) {
                    msg.reasoning =
                            msg.reasoning.substring(0, reasoningBefore);
                }
                continue;
            }
            if ((attempt.status == 400 || attempt.status == 422)
                    && searchTool && !toolsDropped
                    && msg.content.length() == contentBefore) {
                // This model/provider won't take client tools (batch
                // 4 flatten fallback): drop the tool and answer from
                // the gathered search snippets, flattened into one
                // plain user message when tool rounds already ran --
                // never lose the results, never resend tool messages
                // the provider just refused.
                toolsDropped = true;
                msg.reasoning = "";
                if (!extra.isEmpty()) {
                    extra = new java.util.ArrayList<Object>();
                    if (!gatheredContexts.isEmpty()) {
                        java.util.Map<String, Object> flat =
                                new java.util.LinkedHashMap<String, Object>();
                        flat.put("role", "user");
                        StringBuilder b = new StringBuilder(
                                "[Prizora: web search results gathered before "
                                + "the provider refused search tools. Answer "
                                + "from these and what you know.]");
                        for (String ctxText : gatheredContexts) {
                            b.append("\n\n").append(ctxText);
                        }
                        flat.put("content", b.toString());
                        extra.add(flat);
                    }
                }
                continue;
            }
            if (attempt.status >= 200 && attempt.status < 300
                    && attempt.sseError == null && searchTool && !toolsDropped
                    && !attempt.toolCalls.isEmpty()) {
                // The model chose more searches (or asked for a tool
                // it wasn't given -- answered plainly either way, so
                // every call gets its tool message).
                java.util.List<AssistantCore.ToolCall> calls =
                        attempt.toolCalls.size() > 4
                        ? attempt.toolCalls.subList(0, 4)
                        : attempt.toolCalls;
                int droppedCalls = attempt.toolCalls.size() - calls.size();
                for (AssistantCore.ToolCall call : calls) {
                    if (call.id == null
                            || !call.id.matches("[A-Za-z0-9_-]{1,128}")
                            || usedCallIds.contains(call.id)) {
                        call.id = "call_prizora_" + (++callSeq);
                    }
                    usedCallIds.add(call.id);
                }
                java.util.Map<String, Object> assistantMsg =
                        new java.util.LinkedHashMap<String, Object>();
                assistantMsg.put("role", "assistant");
                String roundText = msg.content.substring(contentBefore);
                assistantMsg.put("content",
                        roundText.length() > 0 ? roundText : null);
                java.util.List<Object> echo = new java.util.ArrayList<Object>();
                for (AssistantCore.ToolCall call : calls) {
                    java.util.Map<String, Object> fn =
                            new java.util.LinkedHashMap<String, Object>();
                    fn.put("name", call.name);
                    fn.put("arguments", call.arguments.length() > 0
                            ? call.arguments : "{}");
                    java.util.Map<String, Object> one =
                            new java.util.LinkedHashMap<String, Object>();
                    one.put("id", call.id);
                    one.put("type", "function");
                    one.put("function", fn);
                    echo.add(one);
                }
                assistantMsg.put("tool_calls", echo);
                extra.add(assistantMsg);
                for (AssistantCore.ToolCall call : calls) {
                    String modelText;
                    if (!"web_search".equals(call.name)) {
                        modelText = "There is no tool called " + call.name
                                + " here. Use only web_search, or answer "
                                + "with what you have.";
                    } else {
                        String q = "";
                        String rawQ = null;
                        try {
                            java.util.Map<String, Object> args =
                                    AssistantJson.object(AssistantJson.parse(
                                            call.arguments));
                            Object rawQuery = args == null ? null
                                    : args.get("query");
                            if (rawQuery instanceof String) {
                                rawQ = (String) rawQuery;
                                q = AssistantSearch.queryFrom(rawQ);
                            }
                        } catch (Exception ignored) { }
                        // Round 10, as in the app: only the first
                        // search's own query is "allowed" wording.
                        // The whole user message was allowed here,
                        // so a snippet phrase that happened to
                        // appear anywhere in a long paste passed.
                        java.util.List<String> allowedQ =
                                new java.util.ArrayList<String>();
                        if (!searchedQueries.isEmpty()) {
                            allowedQ.add(searchedQueries.get(0));
                        }
                        String problem = AssistantSearch
                                .extraQueryProblem(rawQ, searchedQueries,
                                        gatheredContexts, allowedQ);
                        // A query carrying this reply's actual keys
                        // verbatim never leaves, whatever shape
                        // they are (queryFrom only knows shapes).
                        if (problem.length() == 0 && rawQ != null
                                && (containsSecret(rawQ, conn.apiKey)
                                        || containsSecret(rawQ,
                                                searchConfig.searchKey))) {
                            problem = "private";
                        }
                        if ("empty".equals(problem)
                                || "vague".equals(problem)) {
                            modelText = "That web_search call did not run: "
                                    + "it needs a short query naming the "
                                    + "specific thing to verify. Answer "
                                    + "with the results you already have, or "
                                    + "call again with a query.";
                        } else if ("long".equals(problem)) {
                            modelText = "That web_search call did not run: "
                                    + "the query was too long. Call again "
                                    + "with a short query of public search "
                                    + "terms only, or answer with the "
                                    + "results you already have.";
                        } else if ("private".equals(problem)) {
                            modelText = "That web_search call did not run: "
                                    + "its query copies words from search "
                                    + "results, and queries go to a search "
                                    + "service. Call again with short public "
                                    + "search terms of your own, or answer "
                                    + "with the results you already have.";
                        } else if ("duplicate".equals(problem)) {
                            // The same search again buys the same
                            // sources (0.99.2, near-duplicates
                            // round 3): spend nothing.
                            modelText = "That search already ran "
                                    + "for this reply, so it did not run "
                                    + "again and no credit was spent. "
                                    + "Search with a different, sharper "
                                    + "query, or answer with the results "
                                    + "you have.";
                        } else if (searchConfigChanged(searchConfig)) {
                            // Round 10, as in the app: the service
                            // changed mid-reply (or search was
                            // switched off), so no more searches
                            // spend on the frozen snapshot.
                            modelText = "The search service changed "
                                    + "mid-reply, so that search did not "
                                    + "run. Answer with the results you "
                                    + "already have.";
                        } else if (searchDead[0]) {
                            modelText = "Web search already failed "
                                    + "for this reply with a key, "
                                    + "credit or rate-limit error, so "
                                    + "that search did not run. Answer "
                                    + "with the results you already "
                                    + "have, and say plainly what could "
                                    + "not be verified.";
                        } else if (AssistantSearch.CONTEXT_TOTAL_MAX
                                - searchContextUsed < 1200) {
                            // Budget before credit (round 9, as
                            // in the app): refuse before paying
                            // for snippets that cannot fit.
                            modelText = "This reply's search-context "
                                    + "budget is full, so that search "
                                    + "did not run and no credit was "
                                    + "spent. Answer with the results "
                                    + "you already have.";
                        } else if (searchRounds >= AssistantSearch.MAX_ROUNDS) {
                            modelText = "This reply has reached Prizora's "
                                    + "search limit (" + AssistantSearch.MAX_ROUNDS
                                    + " searches), so that search did not run "
                                    + "and no credit was spent. Answer now "
                                    + "with what you have, and say plainly if "
                                    + "it was not enough to verify.";
                        } else {
                            searchRounds++;
                            msg.searches = searchRounds;
                            searchedQueries.add(q);
                            msg.searching = true;
                            if (listener != null) {
                                listener.onDelta();
                            }
                            try {
                                java.util.List<AssistantSearch.Source> found =
                                        runSearchService(searchConfig, q);
                                if (cancelled.get()) {
                                    result.cancelled = true;
                                    return result;
                                }
                                // Number by row in the reply's
                                // sources list (0.99.2), so [n]
                                // citations match the list. A result
                                // near-identical to one already shown
                                // this reply (0.99.63) maps to the
                                // earlier number and is not sent again.
                                java.util.Set<Integer> newNums =
                                        new java.util.HashSet<Integer>();
                                java.util.List<AssistantSearch.Source> fresh =
                                        new java.util.ArrayList<AssistantSearch.Source>();
                                int priorCount = msg.sources.size();
                                int dupCount = 0;
                                for (AssistantSearch.Source src : found) {
                                    int at = -1;
                                    boolean duplicate = false;
                                    for (int i = 0; i < priorCount; i++) {
                                        if (AssistantSearch.normalizeUrl(
                                                msg.sources.get(i).url)
                                                .equals(AssistantSearch
                                                        .normalizeUrl(src.url))
                                                || AssistantSearch.nearIdentical(
                                                        msg.sources.get(i),
                                                        src)) {
                                            at = i;
                                            duplicate = true;
                                            break;
                                        }
                                    }
                                    if (duplicate) {
                                        dupCount++;
                                        src.num = at + 1;
                                        continue;
                                    }
                                    if (msg.sources.size()
                                            < AssistantSearch.MAX_SOURCES
                                            * AssistantSearch.MAX_ROUNDS) {
                                        msg.sources.add(src);
                                        at = msg.sources.size() - 1;
                                        newNums.add(Integer.valueOf(at + 1));
                                    }
                                    // List full: num -1, left out of the
                                    // context, never renumbered (batch 4).
                                    src.num = at < 0 ? -1 : at + 1;
                                    fresh.add(src);
                                }
                                msg.searchLabel = serviceLabel;
                                if (!found.isEmpty() && searchNote != null
                                        && searchNote.contains("model alone")) {
                                    searchNote = null;
                                }
                                if (fresh.isEmpty() && !found.isEmpty()) {
                                    modelText = "[Web search for \"" + q
                                            + "\" found only sources "
                                            + "near-identical to ones already "
                                            + "shown above, so nothing new was "
                                            + "added. Answer with the results "
                                            + "you already have, citing the "
                                            + "earlier numbers.]";
                                } else if (found.isEmpty()) {
                                    modelText = "[Web search for \"" + q
                                            + "\" found nothing. Answer with "
                                            + "what you have and say plainly "
                                            + "what could not be verified.]";
                                } else if (AssistantSearch.CONTEXT_TOTAL_MAX
                                        - searchContextUsed <= 0) {
                                    modelText = "[Web search for \"" + q
                                            + "\" found " + fresh.size()
                                            + " source(s), but this reply's "
                                            + "search-context budget is full, "
                                            + "so they were left out and are "
                                            + "not in the sources list. Do not "
                                            + "cite them. Answer with the "
                                            + "results you already have.]";
                                    trimNewSources(msg, newNums);
                                } else {
                                    AssistantSearch.ContextInfo info =
                                            new AssistantSearch.ContextInfo();
                                    modelText = AssistantSearch.contextText(
                                            q, fresh, serviceLabel,
                                            Math.min(AssistantSearch.CONTEXT_MAX,
                                                    AssistantSearch.CONTEXT_TOTAL_MAX
                                                            - searchContextUsed),
                                            info);
                                    if (dupCount > 0) {
                                        modelText += "\n\n[Prizora: "
                                                + dupCount
                                                + " near-duplicate source"
                                                + (dupCount == 1 ? "" : "s")
                                                + " from this search matched "
                                                + "sources already shown above "
                                                + "and were left out; cite the "
                                                + "earlier number if you use "
                                                + "that information.]";
                                    }
                                    searchContextUsed += modelText.length();
                                    gatheredContexts.add(modelText);
                                    java.util.Set<Integer> dropNew =
                                            new java.util.HashSet<Integer>();
                                    for (Integer n : newNums) {
                                        if (!info.kept.contains(n)) {
                                            dropNew.add(n);
                                        }
                                    }
                                    trimNewSources(msg, dropNew);
                                }
                            } catch (Exception e) {
                                if (cancelled.get()) {
                                    result.cancelled = true;
                                    return result;
                                }
                                if (e instanceof SearchHttpException) {
                                    int st = ((SearchHttpException) e).status;
                                    if (st == 401 || st == 402
                                            || st == 403 || st == 429) {
                                        searchDead[0] = true;
                                    }
                                } else {
                                    searchDead[0] = true;
                                }
                                modelText = "That web search failed ("
                                        + AssistantCore.redactSecrets(
                                                String.valueOf(e.getMessage()), 200)
                                        + "). Answer with the results you "
                                        + "already have, and say plainly what "
                                        + "could not be verified.";
                            } finally {
                                msg.searching = false;
                                if (listener != null) {
                                    listener.onDelta();
                                }
                            }
                        }
                    }
                    java.util.Map<String, Object> toolMsg =
                            new java.util.LinkedHashMap<String, Object>();
                    toolMsg.put("role", "tool");
                    toolMsg.put("tool_call_id", call.id);
                    toolMsg.put("content", modelText);
                    extra.add(toolMsg);
                }
                if (droppedCalls > 0 && !extra.isEmpty()) {
                    Object lastObj = extra.get(extra.size() - 1);
                    java.util.Map<String, Object> lastTool =
                            AssistantJson.object(lastObj);
                    if (lastTool != null && "tool".equals(lastTool.get("role"))) {
                        lastTool.put("content",
                                AssistantCore.orEmpty(AssistantJson.string(
                                        lastTool, "content"))
                                + "\n\n[Prizora: the model asked for "
                                + droppedCalls + " more tool call"
                                + (droppedCalls == 1 ? "" : "s")
                                + " than Prizora runs at once (4), so "
                                + (droppedCalls == 1 ? "it" : "they")
                                + " did not run. Ask again in the next step "
                                + "if still needed.]");
                    }
                }
                if (msg.content.length() > 0
                        && !msg.content.endsWith("\n\n")) {
                    msg.content += "\n\n";
                }
                if (listener != null) {
                    listener.onDelta();
                }
                continue;
            }
            // Unsloth verify redo (round 10, as in the app):
            // ordered to search first, the model answered from
            // its cutoff anyway -- no search event, no sources.
            // Throw that answer away once and tell it plainly.
            if (!verifyRedone && "unsloth".equals(searchKind)
                    && !voice && !result.droppedOptional
                    && attempt.status >= 200 && attempt.status < 300
                    && attempt.sseError == null && !attempt.sawSearch
                    && msg.content.length() > 0 && msg.sources.isEmpty()) {
                verifyRedone = true;
                unverifiedContent = msg.content;
                unverifiedReasoning = msg.reasoning;
                droppedOptionalBeforeVerify = result.droppedOptional;
                droppedPairBeforeVerify = result.droppedPair;
                optionalModeBeforeVerify = optionalMode;
                msg.content = "";
                msg.reasoning = "";
                AssistantCore.Message lastUser = chat.lastUser();
                String redoQuery = AssistantSearch.queryFrom(
                        lastUser == null ? "" : lastUser.content);
                extra = new java.util.ArrayList<Object>();
                java.util.Map<String, Object> redoNote =
                        new java.util.LinkedHashMap<String, Object>();
                redoNote.put("role", "user");
                redoNote.put("content",
                        "[Prizora: you just answered that without "
                        + "calling web_search, so the answer was "
                        + "thrown away. Today is "
                        + AssistantSearch.todayText()
                        + " and your training data is older. Call "
                        + "web_search NOW for \"" + redoQuery
                        + "\" before writing anything else, then "
                        + "answer from the results. Do not mention "
                        + "this note or the thrown-away answer.]");
                extra.add(redoNote);
                msg.searching = true;
                if (listener != null) listener.onDelta();
                continue;
            }
            // Empty after search (0.99.45, phone evidence), as in
            // the app: sources exist but the model sent no reply
            // text. One retry, tools off, gathered results
            // flattened in, plain order to answer now -- never a
            // dead-end error under a sources list.
            if (!emptyRetried && attempt.status >= 200
                    && attempt.status < 300 && attempt.sseError == null
                    && msg.content.length() == 0
                    && (!msg.sources.isEmpty() || searchRounds > 0
                            || !gatheredContexts.isEmpty())) {
                emptyRetried = true;
                toolsDropped = true;
                providerSearchOff = true;
                extra = new java.util.ArrayList<Object>();
                java.util.Map<String, Object> flat =
                        new java.util.LinkedHashMap<String, Object>();
                flat.put("role", "user");
                StringBuilder b = new StringBuilder(
                        "[Prizora: you sent no reply text after the "
                        + "search results. Tools are off now. Answer "
                        + "the user's question NOW from the results "
                        + "gathered for this reply, in reply text "
                        + "only -- no thinking walkthrough, no "
                        + "listing snippets. If they don't cover it, "
                        + "say so plainly in one or two sentences.]");
                for (String ctxText : gatheredContexts) {
                    b.append("\n\n").append(ctxText);
                }
                flat.put("content", b.toString());
                extra.add(flat);
                result.note = join(result.note,
                        "The model sent no reply after searching, so "
                        + "Prizora asked once more with tools off.");
                continue;
            }
            if (unverifiedContent != null) {
                boolean redoLanded = attempt.status >= 200
                        && attempt.status < 300
                        && attempt.sseError == null
                        && msg.content.length() > 0;
                if (!redoLanded) {
                    msg.content = unverifiedContent;
                    msg.reasoning = unverifiedReasoning;
                    msg.sources.clear();
                    unverifiedContent = null;
                    result.droppedOptional = droppedOptionalBeforeVerify;
                    result.droppedPair = droppedPairBeforeVerify;
                    optionalMode = optionalModeBeforeVerify;
                    result.note = join(result.note,
                            "The model didn't search, and Prizora's "
                            + "one verify retry didn't land, so this "
                            + "answer is from the model alone.");
                    result.sawSearch = false;
                    break;
                }
                unverifiedContent = null;
                if (!attempt.sawSearch && msg.sources.isEmpty()) {
                    result.note = join(result.note,
                            "Prizora asked twice and the model still "
                            + "wouldn't search, so this answer is from "
                            + "the model alone \u2014 treat anything "
                            + "current in it with care.");
                }
            }
            result.capped = attempt.capped;
            result.sawSearch = attempt.sawSearch;
            result.finishReason = attempt.finishReason;
            if (attempt.status < 200 || attempt.status >= 300) {
                result.error = (attempt.status == 400 || attempt.status == 422)
                        && AssistantCore.chatHasImage(chat)
                        ? "This model rejected the circled photo \u2014 it probably "
                                + "cannot see pictures. Switch to a vision model "
                                + "(Gemma, Gemini, Qwen VL, Claude, GPT-4o) from "
                                + "the top of this dialog and try again. The crop "
                                + "is kept in this chat either way."
                        : AssistantCore.friendlyHttpError(
                                attempt.status, attempt.text);
                return result;
            }
            if (attempt.sseError != null) {
                if (msg.content.length() > 0) {
                    result.note = "The provider stopped the reply partway: "
                            + attempt.sseError;
                } else {
                    result.error = "The provider stopped the reply: "
                            + attempt.sseError;
                    return result;
                }
            }
            break;
        }

        if (result.droppedOptional && result.error == null
                && !result.cancelled) {
            boolean providerSearchWasOn = "unsloth".equals(searchKind)
                    || "openrouter".equals(searchKind);
            boolean searchRan = result.sawSearch
                    || !msg.sources.isEmpty();
            result.note = join(result.note,
                    "This provider did not accept the thinking"
                    + (result.droppedPair && providerSearchWasOn
                            ? "/search" : "")
                    + " options, so Prizora retried without them."
                    + (result.droppedPair && providerSearchWasOn
                            && !searchRan
                            ? " No web search ran for this reply." : ""));
        }
        if (searchNote != null && result.error == null && !result.cancelled) {
            result.note = join(result.note, searchNote);
        }
        if (("unsloth".equals(searchKind)
                || "openrouter".equals(searchKind))
                && msg.sources.isEmpty() && !result.sawSearch && !result.cancelled
                && result.error == null) {
            // "Searched with" only with evidence (0.10.9, as in the
            // app). A typed Unsloth reply already had its redo
            // (round 10) and its own note; voice/OpenRouter say so.
            msg.searchLabel = null;
            if (!verifyRedone && !result.droppedOptional
                    && msg.content.length() > 0) {
                result.note = join(result.note,
                        "Web search was on, but the model didn't search "
                                + "this time, so this answer is from the model alone.");
            }
        }
        if (!result.cancelled && result.error == null
                && AssistantCore.isTruncatedFinish(result.finishReason)
                && msg.content.length() > 0) {
            msg.truncated = true;
            result.note = join(result.note,
                    "This reply was cut off at the model's token limit. "
                    + "Open it in Prizora and tap Continue for the rest.");
        }
        if (result.capped && msg.content.length() > 0 && !result.cancelled) {
            result.note = join(result.note,
                    "Prizora stopped this reply at its size limit, so a "
                    + "looping server cannot fill the phone. What arrived is kept.");
        }
        if (result.timedOut && result.error == null
                && msg.content.length() == 0) {
            result.error = "The server took too long to answer. If this "
                    + "is your own computer, it may be busy loading the "
                    + "model \u2014 try again.";
        }
        // Reveal only what the answer cited (0.99.43); provider
        // search numbers are the provider's, so only the user's
        // own search service trims.
        if (!result.cancelled && result.error == null
                && msg.content.length() > 0) {
            msg.content = AssistantSearch.fixWeekdays(msg.content);
        }
        // Route was reset after the pre-search, so searchKind is
        // never "service" here (round 5): the pill never trimmed.
        // serviceLabel is the surviving evidence.
        if (serviceLabel != null && !result.cancelled
                && result.error == null && msg.content.length() > 0) {
            AssistantSearch.trimSourcesToCited(msg);
        }
        if (!result.cancelled && !result.timedOut && result.error == null
                && msg.content.length() == 0) {
            result.error = msg.reasoning.length() > 0
                    ? "The model thought for a while but sent no reply text. Try again, or turn thinking down."
                    : AssistantCore.isTruncatedFinish(result.finishReason)
                    ? "The model hit its token limit before any reply text came out. Try again, or turn thinking down."
                    : "The server answered, but not with reply text Prizora "
                            + "understands. The model may still be loading \u2014 try "
                            + "again, or open this chat in Prizora, where the full "
                            + "connection tools are.";
        }
        return result;
    }

    private static void trimNewSources(AssistantCore.Message msg,
                                       java.util.Set<Integer> dropNums) {
        if (dropNums.isEmpty()) return;
        java.util.List<AssistantSearch.Source> kept =
                new java.util.ArrayList<AssistantSearch.Source>();
        for (int i = 0; i < msg.sources.size(); i++) {
            if (!dropNums.contains(Integer.valueOf(i + 1))) {
                kept.add(msg.sources.get(i));
            }
        }
        msg.sources.clear();
        msg.sources.addAll(kept);
    }

    private static String join(String a, String b) {
        return a == null || a.length() == 0 ? b : a + " " + b;
    }

    private static final class Attempt {
        int status;
        String text = "";
        String sseError;
        String finishReason;
        boolean sawDelta;
        boolean sawSearch;
        boolean providerSearch;
        boolean cancelled;
        boolean capped;
        String baseUrl;
        java.util.List<AssistantCore.ToolCall> toolCalls =
                new java.util.ArrayList<AssistantCore.ToolCall>();
    }

    private boolean currentProviderSearch;

    private Attempt attempt(AssistantCore.Request request,
                            final AssistantCore.Message msg,
                            final Listener listener) throws Exception {
        final Attempt attempt = new Attempt();
        attempt.baseUrl = request.url.replaceAll("/chat/completions$", "");
        attempt.providerSearch = currentProviderSearch;
        HttpRedirects.Listener wire = new HttpRedirects.Listener() {
            @Override public boolean cancelled() {
                return cancelled.get();
            }
            @Override public void opened(HttpURLConnection c) {
                live = c;
            }
        };
        byte[] payload = request.body.getBytes(Charset.forName("UTF-8"));
        HttpURLConnection conn = opener == null
                ? HttpRedirects.execute("POST", request.url, request.headers,
                        payload, 20000, 300000, wire)
                : HttpRedirects.execute("POST", request.url, request.headers,
                        payload, 20000, 300000, wire, opener);
        live = conn;
        try {
            if (cancelled.get()) {
                attempt.cancelled = true;
                return attempt;
            }
            attempt.status = conn.getResponseCode();
            boolean ok = attempt.status >= 200 && attempt.status < 300;
            InputStream in = attempt.status >= 400
                    ? conn.getErrorStream() : conn.getInputStream();
            StringBuilder whole = new StringBuilder();
            boolean retainWhole = true;
            AssistantCore.SseParser parser = new AssistantCore.SseParser();
            if (in != null) {
                Reader reader = new InputStreamReader(
                        in, Charset.forName("UTF-8"));
                try {
                    char[] buffer = new char[8192];
                    int n;
                    while ((n = reader.read(buffer)) != -1) {
                        if (pastDeadline()) {
                            attempt.cancelled = true;
                            break;
                        }
                        if (cancelled.get()) {
                            attempt.cancelled = true;
                            break;
                        }
                        if (n == 0) {
                            continue;
                        }
                        String chunk = new String(buffer, 0, n);
                        // Memory (0.99.64): the raw body is only a
                        // fallback for non-streaming replies and
                        // error text. Once deltas are streaming it
                        // is dead weight -- up to 12M chars retained
                        // per attempt, duplicated by toString().
                        int wholeCap = ok ? BODY_MAX_CHARS : 262144;
                        if (retainWhole && whole.length() < wholeCap) {
                            whole.append(chunk.length()
                                    <= wholeCap - whole.length()
                                    ? chunk
                                    : chunk.substring(0,
                                            wholeCap - whole.length()));
                        }
                        if (ok) {
                            apply(parser.push(chunk), attempt, msg, listener);
                            if (attempt.sawDelta && retainWhole) {
                                retainWhole = false;
                                whole.setLength(0);
                                whole.trimToSize();
                            }
                            if (attempt.capped) {
                                break; // keep what arrived, stop the flood
                            }
                        }
                        if (whole.length() >= BODY_MAX_CHARS) {
                            attempt.capped = true;
                            break;
                        }
                    }
                } finally {
                    try {
                        reader.close();
                    } catch (Exception ignored) { }
                }
            }
            attempt.text = whole.toString();
            if (ok && !attempt.cancelled) {
                apply(parser.flush(), attempt, msg, listener);
                attempt.toolCalls = parser.toolCalls();
                // A streamed tool-only reply has no text delta, so
                // sawDelta is false -- but its tool calls are real.
                // Only fall back to the whole-JSON shape when the
                // stream gave none (0.99.14), or web_search is lost.
                if (attempt.toolCalls.isEmpty()) {
                    attempt.toolCalls =
                            AssistantCore.nonStreamToolCalls(attempt.text);
                }
                if (!attempt.sawDelta) {
                    String[] reply = AssistantCore.nonStreamReply(attempt.text);
                    if (reply[0].length() > 0 || reply[1].length() > 0) {
                        msg.content += cap(reply[0],
                                CONTENT_MAX - msg.content.length());
                        msg.reasoning += cap(reply[1],
                                REASONING_MAX - msg.reasoning.length());
                        if (reply[2].length() > 0) {
                            attempt.finishReason = reply[2];
                        }
                        if (listener != null) {
                            listener.onDelta();
                        }
                    }
                }
            }
            return attempt;
        } finally {
            live = null;
            try {
                conn.disconnect();
            } catch (Exception ignored) { }
        }
    }

    private void apply(List<AssistantCore.Event> events, Attempt attempt,
                       AssistantCore.Message msg, Listener listener) {
        boolean changed = false;
        for (AssistantCore.Event e : events) {
            if ("delta".equals(e.type)) {
                attempt.sawDelta = true;
                if (e.reasoning.length() > 0) {
                    msg.reasoning += cap(e.reasoning,
                            REASONING_MAX - msg.reasoning.length());
                }
                if (e.content.length() > 0) {
                    msg.content += cap(e.content,
                            CONTENT_MAX - msg.content.length());
                }
                if (msg.content.length() >= CONTENT_MAX
                        || msg.reasoning.length() >= REASONING_MAX) {
                    attempt.capped = true;
                }
                changed = true;
            } else if ("tool".equals(e.type)) {
                // Provider frames only count on a provider-search
                // route (round 5): otherwise any server could
                // inject citable sources into a search-off reply.
                if (!attempt.providerSearch) continue;
                attempt.sawSearch = true;
                for (AssistantSearch.Source src : e.sources) {
                    src.url = AssistantSearch.cleanUrl(src.url);
                    src.title = AssistantSearch.cleanText(
                            src.title, 200);
                    if (src.title.length() == 0) src.title = src.url;
                    if (!src.url.matches("(?i)^https?://.*")) continue;
                    boolean seen = attempt.baseUrl != null
                            && src.url.startsWith(attempt.baseUrl);
                    for (AssistantSearch.Source have : msg.sources) {
                        seen |= AssistantSearch.normalizeUrl(have.url)
                                .equals(AssistantSearch
                                        .normalizeUrl(src.url));
                    }
                    // Provider route capped (round 9, as in
                    // the app): one provider search, at most
                    // MAX_SOURCES rows, however many frames
                    // the server sends.
                    if (!seen && msg.sources.size() < AssistantSearch.MAX_SOURCES) {
                        msg.sources.add(src);
                        changed = true;
                    }
                }
            } else if ("finish".equals(e.type)) {
                attempt.finishReason = e.reason;
            } else if ("error".equals(e.type)) {
                attempt.sseError = e.message;
            }
        }
        if (changed && listener != null) {
            listener.onDelta();
        }
    }

    private static String cap(String s, int room) {
        if (room <= 0) {
            return "";
        }
        return s.length() <= room ? s : s.substring(0, room);
    }

    // The rewrite call (0.99.3): one small, thinking-off request
    // to the chat's own model. Every failure -- timeout, refusal,
    // garbage -- falls back to the raw query, because a search
    // with imperfect words beats no search.
    private String rewriteQuery(AssistantCore.Connection conn,
                                AssistantCore.Chat chat,
                                java.util.List<AssistantCore.Message> prior,
                                String latest, String fallback, boolean voice) {
        try {
            java.util.Map<String, Object> body =
                    new java.util.LinkedHashMap<String, Object>();
            body.put("model", chat.model);
            body.put("stream", Boolean.FALSE);
            boolean reasoningModel = "openai".equals(
                    AssistantCore.detectProvider(conn, chat.model))
                    && chat.model != null && chat.model.matches(
                            "(?i).*(^|[\\/_:-])(o[134]|gpt-5).*");
            if (reasoningModel) {
                body.put("max_completion_tokens", Long.valueOf(60));
            } else {
                body.put("temperature", Long.valueOf(0));
                body.put("max_tokens", Long.valueOf(60));
            }
            java.util.List<Object> messages =
                    new java.util.ArrayList<Object>();
            java.util.Map<String, Object> sys =
                    new java.util.LinkedHashMap<String, Object>();
            sys.put("role", "system");
            sys.put("content", AssistantSearch.rewriteSystem());
            messages.add(sys);
            java.util.Map<String, Object> user =
                    new java.util.LinkedHashMap<String, Object>();
            user.put("role", "user");
            user.put("content",
                    AssistantSearch.rewriteUser(prior, latest));
            messages.add(user);
            body.put("messages", messages);
            body.putAll(AssistantCore.thinkingFields(
                    AssistantCore.detectProvider(conn, chat.model),
                    chat.model, "none", false));
            java.util.Map<String, String> headers =
                    new java.util.LinkedHashMap<String, String>();
            headers.put("Content-Type", "application/json");
            headers.put("Accept", "application/json");
            if (conn.apiKey != null && conn.apiKey.length() > 0) {
                headers.put("Authorization", "Bearer "
                        + AssistantCore.cleanHeaderValue(conn.apiKey));
            }
            if ("anthropic".equals(
                    AssistantCore.detectProvider(conn, chat.model))) {
                headers.put("anthropic-version", "2023-06-01");
                if (conn.apiKey != null && conn.apiKey.length() > 0) {
                    headers.put("x-api-key",
                        AssistantCore.cleanHeaderValue(conn.apiKey));
                }
            }
            HttpRedirects.Listener wire = new HttpRedirects.Listener() {
                @Override public boolean cancelled() {
                    return cancelled.get();
                }
                @Override public void opened(HttpURLConnection c) {
                    live = c;
                }
            };
            // Round 14, as in the app: one clean retry on a
            // refusal -- temperature, the cap and the thinking
            // dialect go, Unsloth's tools-off pair stays.
            for (int attemptNo = 0; ; attemptNo++) {
            byte[] payload = AssistantJson.write(body)
                    .getBytes(Charset.forName("UTF-8"));
            HttpURLConnection http = opener == null
                    ? HttpRedirects.execute("POST",
                            conn.baseUrl + "/chat/completions", headers,
                            payload, voice ? 6000 : 12000, voice ? 6000 : 12000, wire)
                    : HttpRedirects.execute("POST",
                            conn.baseUrl + "/chat/completions", headers,
                            payload, voice ? 6000 : 12000, voice ? 6000 : 12000, wire, opener);
            live = http;
            try {
                int status = http.getResponseCode();
                if ((status == 400 || status == 422) && attemptNo == 0
                        && !cancelled.get()) {
                    java.util.Map<String, Object> clean =
                            new java.util.LinkedHashMap<String, Object>();
                    clean.put("model", chat.model);
                    clean.put("stream", Boolean.FALSE);
                    clean.put("messages", messages);
                    if ("unsloth".equals(AssistantCore.detectProvider(
                            conn, chat.model))) {
                        clean.put("enable_tools", Boolean.FALSE);
                        clean.put("enabled_tools",
                                new java.util.ArrayList<Object>());
                    }
                    body = clean;
                    continue;
                }
                if (status < 200 || status >= 300) return fallback;
                InputStream in = http.getInputStream();
                StringBuilder whole = new StringBuilder();
                if (in != null) {
                    Reader reader = new InputStreamReader(
                            in, Charset.forName("UTF-8"));
                    long rewriteDeadline = monotonicMs()
                            + (voice ? 6000 : 12000);
                    try {
                        char[] buffer = new char[4096];
                        int n;
                        while ((n = reader.read(buffer)) != -1
                                && whole.length() < 200000) {
                            whole.append(buffer, 0, n);
                            if (monotonicMs() > rewriteDeadline) {
                                return fallback;
                            }
                        }
                    } finally {
                        try { reader.close(); } catch (Exception ignored) { }
                    }
                }
                String[] reply =
                        AssistantCore.nonStreamReply(whole.toString());
                StringBuilder ctx = new StringBuilder();
                if (prior != null) {
                    for (AssistantCore.Message m : prior) {
                        ctx.append(AssistantCore.orEmpty(m.content))
                                .append(' ');
                    }
                }
                ctx.append(AssistantCore.orEmpty(latest));
                return AssistantSearch.cleanRewrite(reply[0], fallback,
                        ctx.toString(), latest);
            } finally {
                live = null;
                try { http.disconnect(); } catch (Exception ignored) { }
            }
            }
        } catch (Exception e) {
            return fallback;
        }
    }

    private java.util.List<AssistantSearch.Source> runSearchService(
            AssistantCore.Config config, String query) throws Exception {
        // The Tavily counter runs in runSearchServiceOnce, only
        // after a 2xx answer (0.99.14): a refused or rate-limited
        // search spent no credit and must not count.
        // One retry on a rate-limit or busy answer (0.99.2):
        // transient and uncharged, unlike a timeout.
        for (int attempt = 0; ; attempt++) {
            try {
                return runSearchServiceOnce(config, query);
            } catch (SearchHttpException e) {
                if (attempt > 0 || (e.status != 429 && e.status != 503)
                        || cancelled.get()) {
                    throw e;
                }
                Thread.sleep(1200);
                if (cancelled.get()) {
                    throw e;
                }
            }
        }
    }

    private static final class SearchHttpException extends Exception {
        private static final long serialVersionUID = 1L;
        final int status;
        SearchHttpException(int status, String message) {
            super(message);
            this.status = status;
        }
    }

    private static boolean containsSecret(String text, String secret) {
        return secret != null && secret.trim().length() >= 8
                && text != null && text.contains(secret.trim());
    }

    private boolean searchConfigChanged(AssistantCore.Config snap) {
        if (searchConfigSupplier == null) return false;
        AssistantCore.Config now;
        try {
            now = searchConfigSupplier.currentSearchConfig();
        } catch (Exception e) {
            return false;   // unreadable is not proof of change
        }
        if (now == null) return false;
        return !AssistantCore.orEmpty(now.searchKind)
                        .equals(AssistantCore.orEmpty(snap.searchKind))
                || !AssistantCore.orEmpty(now.searchKey)
                        .equals(AssistantCore.orEmpty(snap.searchKey))
                || !AssistantCore.orEmpty(now.searchUrl)
                        .equals(AssistantCore.orEmpty(snap.searchUrl))
                || now.searchKeyLocked != snap.searchKeyLocked
                || !AssistantCore.orEmpty(now.searchMode)
                        .equals(AssistantCore.orEmpty(snap.searchMode))
                || (snap.webSearch && !now.webSearch);
    }

    private java.util.List<AssistantSearch.Source> runSearchServiceOnce(
            AssistantCore.Config config, String query) throws Exception {
        AssistantCore.Request request =
                AssistantSearch.buildRequest(config, query);
        HttpRedirects.Listener wire = new HttpRedirects.Listener() {
            @Override public boolean cancelled() { return cancelled.get(); }
            @Override public void opened(HttpURLConnection c) { live = c; }
        };
        byte[] payload = request.body.getBytes(Charset.forName("UTF-8"));
        HttpURLConnection conn = opener == null
                ? HttpRedirects.execute(request.method, request.url,
                        request.headers, payload, 20000, 20000, wire)
                : HttpRedirects.execute(request.method, request.url,
                        request.headers, payload, 20000, 20000, wire, opener);
        live = conn;
        try {
            int status = conn.getResponseCode();
            // Count on 2xx headers (round 4): the credit is spent
            // once the service answers, even if the body then
            // stalls, is stopped, or is too large to read.
            if (status >= 200 && status < 300
                    && "tavily".equals(config.searchKind)
                    && tavilyCounter != null) {
                try {
                    tavilyCounter.count(config.searchKey);
                } catch (Exception ignored) { }
            }
            InputStream in = status >= 400 ? conn.getErrorStream()
                    : conn.getInputStream();
            StringBuilder whole = new StringBuilder();
            if (in != null) {
                Reader reader = new InputStreamReader(
                        in, Charset.forName("UTF-8"));
                // Slow-drip (round 10): the socket timeout resets
                // on every trickled byte, so a body could drip
                // for hours under the whole-reply deadline. One
                // total budget for the body, as in the app.
                long bodyDeadline = monotonicMs()
                        + (searchBodyTimeoutMsForTest > 0
                                ? searchBodyTimeoutMsForTest : 20000);
                try {
                    char[] buffer = new char[8192];
                    int n;
                    while ((n = reader.read(buffer)) != -1
                            && whole.length() < 1000000) {
                        whole.append(buffer, 0, n);
                        if (monotonicMs() > bodyDeadline
                                || pastDeadline()) {
                            try { conn.disconnect(); }
                            catch (Exception ignored) { }
                            throw new Exception(
                                    "the search took too long");
                        }
                        if (cancelled.get()) break;
                    }
                } finally {
                    try { reader.close(); } catch (Exception ignored) { }
                }
            }
            if (status < 200 || status >= 300) {
                throw new SearchHttpException(status,
                        AssistantCore.friendlyHttpError(
                                status, whole.toString(),
                                "searxng".equals(config.searchKind)
                                        ? "search-searxng" : "search"));
            }
            if (whole.length() >= 1000000) {
                throw new SearchHttpException(status,
                        "the search service answered with more than "
                                + "Prizora will read");
            }
            // Invalid JSON is a failed search, not "found
            // nothing" (round 10, as in the app): the model was
            // told the web had no answer when the service had
            // actually answered nonsense.
            try {
                AssistantJson.parse(whole.toString());
            } catch (Exception e) {
                throw new Exception(
                        "the search service answered with something "
                                + "Prizora couldn't read"
                                + ("searxng".equals(config.searchKind)
                                        ? " (SearXNG needs format=json "
                                                + "enabled in its settings)"
                                        : ""));
            }
            return AssistantSearch.parse(
                    config.searchKind, whole.toString(), query);
        } finally {
            live = null;
            try { conn.disconnect(); } catch (Exception ignored) { }
        }
    }

    static String friendlyNetworkError(Exception e, String url) {
        String host = "the server";
        try {
            URL u = new URL(url);
            host = u.getHost() + (u.getPort() > 0 ? ":" + u.getPort() : "");
        } catch (Exception ignored) { }
        if (e instanceof UnknownHostException) {
            return "Could not find " + host + ". Check the address, and that "
                    + "Tailscale / Wi-Fi is connected.";
        }
        if (e instanceof ConnectException) {
            return "Could not reach " + host + ". Check your internet "
                    + "connection, and that the server is running and "
                    + "reachable from this phone.";
        }
        if (e instanceof SocketTimeoutException) {
            return "The server took too long to answer. If this is your own "
                    + "computer, it may be busy loading the model \u2014 try again.";
        }
        if (e instanceof SSLException) {
            return "The secure connection failed. Check that the address "
                    + "starts with https:// and the certificate is valid.";
        }
        String message = e.getMessage();
        String lower = message == null ? "" : message.toLowerCase(Locale.US);
        if (lower.contains("timeout") || lower.contains("timed out")) {
            return "The server took too long to answer. If this is your own "
                    + "computer, it may be busy loading the model \u2014 try again.";
        }
        if (e instanceof java.net.MalformedURLException
                || e instanceof IllegalArgumentException) {
            return "That connection's address could not be used from here. "
                    + "Open Prizora and check the connection's base URL.";
        }
        return "Could not reach " + host + ". Check your internet "
                + "connection, the address, and that the server is running.";
    }
}
