package com.retrozcube.prizora;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The dialog's files, and the one rule that keeps chats safe: the
 * dialog never writes the app's own storage.
 *
 * The web app owns core.json and chats/ in memory, and a full save
 * there deletes chat files core does not name -- exactly right for
 * deletions, and exactly wrong for a chat another window wrote
 * behind its back while a reply was streaming in the background.
 * So the dialog reads core.json (backup copy included) and the
 * open chat, and writes only its own inbox, assistant/<id>.json,
 * atomically and with a revision. The app adopts waiting chats
 * when it loads, when it comes back to the front, and when the
 * dialog hands one over; only then do they become ordinary chat
 * files, written by their owner. A chat still open in the dialog
 * is named in a process-wide set the app can ask about -- session
 * and activity are one process, so a live dialog is always known,
 * and a process that died leaves nothing marked live and its last
 * saved copy simply waiting.
 *
 * No Android imports: a temporary directory stands in for the
 * phone in the tests.
 */
final class AssistantStore {

    static final String FORMAT = "prizora-assistant-chat";
    private static final Charset UTF8 = Charset.forName("UTF-8");
    private static final Set<String> ACTIVE =
            ConcurrentHashMap.newKeySet();
    /* One lock for every store in the process (batch 10): save and
       the Tavily pending count were synchronized on the instance,
       but each pill session makes its own store, so two sessions
       could interleave the rename dance on one chat file -- one
       deleting the other's .bak, one save simply lost -- and two
       pending-count increments could read the same count. The
       shell's storage writes take this lock too, so app and pill
       never write the same file at once. */
    static final Object WRITE_LOCK = new Object();

    private final File root;
    private final SecretBox.Opener opener;

    AssistantStore(File filesDir) {
        this(filesDir, null);
    }

    /** The opener is the phone's keystore (0.11.0); tests bring their own. */
    AssistantStore(File filesDir, SecretBox.Opener opener) {
        this.root = new File(filesDir, "prizora-data");
        this.opener = opener;
    }

    static void markActive(String chatId) {
        if (chatId != null) {
            ACTIVE.add(chatId);
        }
    }

    static void markDone(String chatId) {
        if (chatId != null) {
            ACTIVE.remove(chatId);
        }
    }

    static boolean isActive(String chatId) {
        return chatId != null && ACTIVE.contains(chatId);
    }

    /** For the bridge: which waiting chats a dialog still owns. */
    static String activeIdsJson() {
        return AssistantJson.write(new ArrayList<Object>(ACTIVE));
    }

    /** A chat id no other chat, in either window, can collide with. */
    static String newChatId() {
        byte[] bytes = new byte[9];
        new SecureRandom().nextBytes(bytes);
        StringBuilder out = new StringBuilder("a");
        out.append(Long.toString(System.currentTimeMillis(), 36));
        for (byte b : bytes) {
            out.append(Character.forDigit((b >> 4) & 0xF, 16));
            out.append(Character.forDigit(b & 0xF, 16));
        }
        return out.toString();
    }

    /**
     * The setup, or a Config whose problem says plainly why not.
     * No files at all is not a problem -- it is a phone where
     * Prizora was never set up, and the dialog says that instead.
     */
    AssistantCore.Config load() {
        /* Round 11: read under the shared write lock. Unlocked,
           a load landing in the main app's rename window (core
           renamed to .bak, temp not yet in) silently read the
           PREVIOUS save -- stale search provider/key/toggles
           resurrected in the pill. */
        synchronized (WRITE_LOCK) {
            return loadLocked();
        }
    }

    private AssistantCore.Config loadLocked() {
        Map<String, Object> core = coreMap();
        if (core == null) {
            AssistantCore.Config config = new AssistantCore.Config();
            if (new File(root, "core.json").isFile()
                    || new File(root, "core.json.bak").isFile()) {
                config.problem = "Prizora's storage files could not be read "
                        + "from here, so the dialog does not know your "
                        + "connections. Nothing was changed \u2014 open "
                        + "Prizora, where the recovery tools are.";
            }
            return config;
        }
        Map<String, Object> active = null;
        String activeId = AssistantJson.string(core, "activeChatId");
        if (activeId != null && activeId.matches("[A-Za-z0-9_-]{1,80}")) {
            active = readJsonWithBak(
                    new File(new File(root, "chats"), activeId + ".json"));
        }
        return AssistantCore.configFrom(core, active, opener);
    }

    /** Pill Tavily searches spend the same credits the app counts.
     * The dialog never writes core.json, so it leaves a pending
     * count in its own inbox; the app merges it on load/resume. */
    void noteTavilyPending(String key) {
      synchronized (WRITE_LOCK) {
        try {
            long h = 0;
            String k = key == null ? "" : key;
            for (int i = 0; i < k.length(); i++) h = (h * 31 + k.charAt(i)) & 0xffffffffL;
            String tag = k.length() + ":" + h;
            java.util.Calendar cal = java.util.Calendar.getInstance();
            String month = cal.get(java.util.Calendar.YEAR) + "-"
                    + String.format(java.util.Locale.US, "%02d",
                            cal.get(java.util.Calendar.MONTH) + 1);
            File target = new File(new File(root, "assistant"),
                    "tavily-pending.json");
            // Entries, not one slot (round 4): a search under a
            // new key or in a new month used to wipe an unmerged
            // count for the old one. Keep every key/month entry;
            // the app merges the matching one and leaves the rest.
            java.util.List<Object> entries =
                    new java.util.ArrayList<Object>();
            Map<String, Object> old = readJsonWithBak(target);
            if (old != null) {
                Object rawEntries = old.get("entries");
                if (rawEntries instanceof java.util.List) {
                    for (Object e : (java.util.List<?>) rawEntries) {
                        if (e instanceof Map) entries.add(e);
                    }
                } else if (old.get("keyTag") != null) {
                    Map<String, Object> legacy =
                            new LinkedHashMap<String, Object>();
                    legacy.put("keyTag", old.get("keyTag"));
                    legacy.put("month", old.get("month"));
                    legacy.put("count", old.get("count"));
                    entries.add(legacy);
                }
            }
            // Round 12: one entry per key/month, by construction.
            // Duplicates (a torn or hand-edited file) are mirrors
            // of one count: keep the largest, drop the rest, and
            // increment once -- incrementing every duplicate made
            // the app merge the same searches again later.
            java.util.Map<String, Map<String, Object>> byIdentity =
                    new LinkedHashMap<String, Map<String, Object>>();
            for (Object e : entries) {
                @SuppressWarnings("unchecked")
                Map<String, Object> entry = (Map<String, Object>) e;
                String identity =
                        AssistantJson.string(entry, "keyTag") + "|"
                        + AssistantJson.string(entry, "month");
                Map<String, Object> kept = byIdentity.get(identity);
                if (kept == null) {
                    byIdentity.put(identity, entry);
                } else {
                    Object a = kept.get("count");
                    Object b = entry.get("count");
                    int av = a instanceof Number
                            ? ((Number) a).intValue() : 0;
                    int bv = b instanceof Number
                            ? ((Number) b).intValue() : 0;
                    if (bv > av) byIdentity.put(identity, entry);
                }
            }
            entries = new java.util.ArrayList<Object>(
                    byIdentity.values());
            boolean found = false;
            for (Object e : entries) {
                @SuppressWarnings("unchecked")
                Map<String, Object> entry = (Map<String, Object>) e;
                if (tag.equals(AssistantJson.string(entry, "keyTag"))
                        && month.equals(
                                AssistantJson.string(entry, "month"))) {
                    Object c = entry.get("count");
                    int count = c instanceof Number
                            ? ((Number) c).intValue() : 0;
                    entry.put("count", Long.valueOf(
                            Math.min(10000, count + 1)));
                    found = true;
                }
            }
            if (!found) {
                Map<String, Object> entry =
                        new LinkedHashMap<String, Object>();
                entry.put("keyTag", tag);
                entry.put("month", month);
                entry.put("count", Long.valueOf(1));
                entries.add(entry);
                while (entries.size() > 8) entries.remove(0);
            }
            Map<String, Object> out = new LinkedHashMap<String, Object>();
            out.put("entries", entries);
            writeAtomic(target, AssistantJson.write(out).getBytes(UTF8));
        } catch (Exception ignored) { }
      }
    }

    /** Atomic clear of the Tavily pending file (round 15).
     * The app merges the count, then asks for the file to be
     * replaced by the unmerged rest -- but only if the file is
     * still exactly what the app read. The compare, the
     * tombstone write, the .bak delete and the final delete
     * all run under WRITE_LOCK, so a pill search landing
     * mid-merge either happens before (compare fails, app
     * re-reads and merges the difference) or after (it reads
     * the tombstone/rest and counts on top). It can never be
     * deleted unmerged, and a crash after the tombstone
     * cannot resurrect the merged count from the .bak: the
     * tombstone main is authoritative and the app finishes
     * the cleanup on its next merge. Expected may name the
     * .bak copy when the main was missing or unreadable. */
    boolean clearTavilyPending(String expected, String restJson) {
      synchronized (WRITE_LOCK) {
        try {
            if (expected == null || restJson == null) return false;
            File target = new File(new File(root, "assistant"),
                    "tavily-pending.json");
            File bak = new File(target.getPath() + ".bak");
            String main = readText(target);
            boolean mainMatches = expected.equals(main);
            if (!mainMatches) {
                // The app read the .bak because the main was
                // missing or corrupt; only then may the .bak
                // be the expected copy.
                boolean mainUsable = main != null
                        && readJson(target) != null;
                if (mainUsable || !expected.equals(readText(bak))) {
                    return false;
                }
            }
            if (!writeAtomic(target, restJson.getBytes(UTF8))) {
                return false;
            }
            if (bak.exists() && !bak.delete()) return false;
            Map<String, Object> rest = AssistantJson.object(AssistantJson.parse(restJson));
            Object entries = rest == null ? null : rest.get("entries");
            boolean empty = entries instanceof java.util.List
                    && ((java.util.List<?>) entries).isEmpty();
            if (empty && target.exists() && !target.delete()) {
                return false;
            }
            return true;
        } catch (Exception e) {
            return false;
        }
      }
    }

    private String readText(File file) {
        try {
            if (!file.isFile() || file.length() > 1048576) return null;
            return new String(java.nio.file.Files.readAllBytes(
                    file.toPath()), UTF8);
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * core.json as a map, or null. Phone access reads its toggles.
     * Consent is never read from the .bak (audit 0.99.16): a
     * toggle the user turned off in the newest save must not
     * resurrect because that save was damaged and the previous
     * one still said on. A recovered core keeps its chats and
     * connections; every phone-access switch comes back off and
     * is the user's to turn on again.
     */
    Map<String, Object> coreMap() {
        File core = new File(root, "core.json");
        Map<String, Object> value = readJson(core);
        if (value != null) {
            return value;
        }
        Map<String, Object> bak = readJson(new File(core.getPath() + ".bak"));
        if (bak != null) {
            stripPhoneConsent(bak);
        }
        return bak;
    }

    static void stripPhoneConsent(Map<String, Object> core) {
        Map<String, Object> settings =
                AssistantJson.object(core.get("settings"));
        if (settings == null) {
            return;
        }
        Map<String, Object> access =
                AssistantJson.object(settings.get("phoneAccess"));
        if (access == null) {
            access = new LinkedHashMap<String, Object>();
            settings.put("phoneAccess", access);
        }
        for (String kind : PhoneAccessCore.KINDS) {
            access.put(kind, Boolean.FALSE);
        }
        access.put("photos", Boolean.FALSE);
    }

    /**
     * Save the dialog's chat to the inbox. Revision first, then an
     * atomic write with the previous copy kept, the same dance the
     * shell does for the app: a crash leaves the old copy or the
     * new one, never half a chat.
     */
    boolean save(AssistantCore.Chat chat) {
      synchronized (WRITE_LOCK) {
        if (chat == null || chat.id == null
                || !chat.id.matches("[A-Za-z0-9_-]{1,80}")) {
            return false;
        }
        chat.revision++;
        chat.updated = Math.max(chat.updated, System.currentTimeMillis());
        Map<String, Object> wrapper = new LinkedHashMap<String, Object>();
        wrapper.put("format", FORMAT);
        wrapper.put("version", Long.valueOf(1));
        wrapper.put("revision", Long.valueOf(chat.revision));
        wrapper.put("updated", Long.valueOf(chat.updated));
        wrapper.put("chat", AssistantCore.chatToMap(chat));
        File dir = new File(root, "assistant");
        return writeAtomic(new File(dir, chat.id + ".json"),
                AssistantJson.write(wrapper).getBytes(UTF8));
      }
    }

    static boolean writeAtomic(File target, byte[] bytes) {
      synchronized (WRITE_LOCK) {
        File dir = target.getParentFile();
        if (dir == null || (!dir.isDirectory() && !dir.mkdirs())) {
            return false;
        }
        File temp = new File(dir, target.getName() + ".tmp-"
                + System.nanoTime() + "-"
                + java.util.UUID.randomUUID().toString());
        File bak = new File(dir, target.getName() + ".bak");
        try {
            FileOutputStream out = new FileOutputStream(temp);
            try {
                out.write(bytes);
                out.flush();
                out.getFD().sync();
            } finally {
                out.close();
            }
            if (target.isFile()) {
                if (bak.exists() && !bak.delete()) {
                    temp.delete();
                    return false;
                }
                if (!target.renameTo(bak)) {
                    temp.delete();
                    return false;
                }
            }
            if (!temp.renameTo(target)) {
                if (!target.exists() && bak.isFile()) {
                    bak.renameTo(target);
                }
                temp.delete();
                return false;
            }
            // Directory fsync: the rename survives power loss.
            try {
                java.io.FileInputStream din =
                        new java.io.FileInputStream(dir);
                try { din.getFD().sync(); } finally { din.close(); }
            } catch (Exception ignored) { }
            return true;
        } catch (Exception e) {
            try {
                temp.delete();
            } catch (Exception ignored) { }
            return false;
        }
      }
    }

    private Map<String, Object> readJsonWithBak(File file) {
        Map<String, Object> value = readJson(file);
        return value != null ? value
                : readJson(new File(file.getPath() + ".bak"));
    }

    private Map<String, Object> readJson(File file) {
        if (file == null || !file.isFile()
                || file.length() > 64L * 1024 * 1024) {
            return null;
        }
        InputStream in = null;
        try {
            in = new FileInputStream(file);
            java.io.ByteArrayOutputStream out =
                    new java.io.ByteArrayOutputStream();
            byte[] buffer = new byte[16384];
            int n;
            while ((n = in.read(buffer)) > 0) {
                out.write(buffer, 0, n);
            }
            return AssistantJson.object(AssistantJson.parse(
                    new String(out.toByteArray(), UTF8)));
        } catch (Exception e) {
            return null;
        } finally {
            if (in != null) {
                try {
                    in.close();
                } catch (Exception ignored) { }
            }
        }
    }

    /** Waiting inbox names, for tests and plain dealing. */
    List<String> waiting() {
        List<String> out = new ArrayList<String>();
        String[] names = new File(root, "assistant").list();
        if (names != null) {
            for (String name : names) {
                if (name.endsWith(".json")) {
                    out.add(name);
                }
            }
        }
        return out;
    }
}
