package com.retrozcube.prizora;

import java.util.Locale;

/**
 * Is this host this phone, the LAN, or the user's own private
 * networks? The sealed preview (PreviewActivity) asks before any
 * subresource loads, so model-written code cannot probe the user's
 * own servers. Hostnames are judged by name and IP literals by
 * range; names are deliberately not resolved (a DNS lookup per
 * request, and the answer could change before the real request).
 *
 * IPv6 literals are parsed to bytes and judged by range, not by
 * string prefix (M9): the expanded loopback 0:0:0:0:0:0:0:1, an
 * IPv4-mapped ::ffff:7f00:1, NAT64 64:ff9b::a00:1 and 6to4
 * 2002:7f00:1:: all name private addresses without looking like
 * the familiar ::1 / fe80:: / fd00:: spellings. Anything that
 * claims to be an IP literal and does not parse is private --
 * fail closed.
 *
 * Pure Java, no Android imports, so tests/java drives it directly.
 */
final class HostGuard {

    private HostGuard() { }

    static boolean isPrivateHost(String host) {
        if (host == null || host.length() == 0) {
            return true;
        }
        String h = host.toLowerCase(Locale.US);
        while (h.endsWith(".")) {
            h = h.substring(0, h.length() - 1);
        }
        if (h.length() == 0) {
            return true;
        }
        if (h.indexOf(':') >= 0) {
            return isPrivateIpv6(h);
        }
        int[] v4 = parseIpv4(h);
        if (v4 != null && !hasLeadingZeroPart(h)) {
            return isPrivateIpv4(v4[0], v4[1], v4[2]);
        }
        if (looksNumericHost(h)) {
            // Batch 6: the other IPv4 spellings browsers and stacks
            // accept -- 127.1, 0177.0.0.1 (octal), 0x7f.0.0.1,
            // 2130706433, percent-encoded digits. Chromium usually
            // canonicalises before the request filter sees a host,
            // but the guard must not depend on that, and the voice
            // cleartext check reads user-typed hosts directly. A
            // public CDN name is never all-numeric labels.
            return true;
        }
        if (h.indexOf('.') < 0) {
            return true; // a bare name is a LAN / MagicDNS short name, or a
                         // numeric IP in disguise; no public host looks like this
        }
        return h.equals("localhost") || h.endsWith(".localhost")
                || h.endsWith(".local") || h.endsWith(".internal")
                || h.endsWith(".home.arpa") || h.endsWith(".ts.net");
    }

    /** 0177 is octal 127 to a browser, decimal 177 to parseIpv4. */
    private static boolean hasLeadingZeroPart(String host) {
        for (String part : host.split("\\.", -1)) {
            if (part.length() > 1 && part.charAt(0) == '0'
                    && Character.isDigit(part.charAt(1))) {
                return true;
            }
        }
        return false;
    }

    /** All-numeric (or hex/percent) labels: an IP in some spelling. */
    static boolean looksNumericHost(String host) {
        if (host.indexOf('%') >= 0) {
            return true;    // encoded host bytes are never a CDN name
        }
        String[] parts = host.split("\\.", -1);
        for (String part : parts) {
            if (part.length() == 0) {
                return false;
            }
            String p = part.toLowerCase(Locale.US);
            if (p.startsWith("0x")) {
                if (p.length() == 2) return false;
                for (int i = 2; i < p.length(); i++) {
                    if (Character.digit(p.charAt(i), 16) < 0) return false;
                }
            } else {
                for (int i = 0; i < p.length(); i++) {
                    if (!Character.isDigit(p.charAt(i))) return false;
                }
            }
        }
        return true;
    }

    static int[] parseIpv4(String host) {
        String[] parts = host.split("\\.", -1);
        if (parts.length != 4) {
            return null;
        }
        int[] out = new int[4];
        for (int i = 0; i < 4; i++) {
            String part = parts[i];
            if (part.length() == 0 || part.length() > 3) {
                return null;
            }
            for (int j = 0; j < part.length(); j++) {
                if (!Character.isDigit(part.charAt(j))) {
                    return null;
                }
            }
            out[i] = Integer.parseInt(part);
            if (out[i] > 255) {
                return null;
            }
        }
        return out;
    }

    static boolean isPrivateIpv4(int a, int b, int c) {
        return a == 0 || a == 10 || a == 127          // this network, private, loopback
                || (a == 169 && b == 254)             // link-local
                || (a == 172 && b >= 16 && b <= 31)   // private
                || (a == 192 && b == 168)             // private
                || (a == 192 && b == 0 && (c == 0 || c == 2))
                || (a == 100 && b >= 64 && b <= 127)  // CGNAT, which is Tailscale
                || (a == 198 && (b == 18 || b == 19)) // benchmarking
                || (a == 198 && b == 51 && c == 100)  // TEST-NET-2
                || (a == 203 && b == 0 && c == 113)   // TEST-NET-3
                || a >= 224;                          // multicast and reserved
    }

    static boolean isPrivateIpv6(String host) {
        String h = host.startsWith("[") && host.endsWith("]")
                ? host.substring(1, host.length() - 1) : host;
        if (h.indexOf('%') >= 0) {
            return true;    // a zone id names a local interface
        }
        int[] b = parseIpv6(h);
        if (b == null) {
            return true;    // claims to be IPv6, does not parse: closed
        }
        boolean headZero = true;
        for (int i = 0; i < 10; i++) headZero &= b[i] == 0;
        if (headZero && b[10] == 0xFF && b[11] == 0xFF) {
            return isPrivateIpv4(b[12], b[13], b[14]);   // ::ffff:a.b.c.d
        }
        boolean allZero = true;
        for (int i = 0; i < 15; i++) allZero &= b[i] == 0;
        if (allZero && b[15] <= 1) {
            return true;    // :: unspecified, ::1 loopback, any spelling
        }
        if (headZero && b[10] == 0 && b[11] == 0
                && (b[12] != 0 || b[13] != 0 || b[14] != 0 || b[15] != 0)) {
            // ::a.b.c.d IPv4-compatible (deprecated, still routed
            // by some stacks): judge the address inside it.
            return isPrivateIpv4(b[12], b[13], b[14]);
        }
        if (b[0] == 0x00 && b[1] == 0x64 && b[2] == 0xFF && b[3] == 0x9B) {
            // NAT64: 64:ff9b::/96 embeds an IPv4 in the tail;
            // 64:ff9b:1::/48 is the local-use form and is never a
            // public CDN address, so it is blocked whole.
            if (b[4] == 0 && b[5] == 1) return true;
            return isPrivateIpv4(b[12], b[13], b[14]);
        }
        if (b[0] == 0x20 && b[1] == 0x02) {
            return isPrivateIpv4(b[2], b[3], b[4]);      // 6to4 embeds one too
        }
        if ((b[0] & 0xFE) == 0xFC) return true;          // fc00::/7 unique local
        if (b[0] == 0xFE && (b[1] & 0xC0) == 0x80) return true;  // fe80::/10
        if (b[0] == 0xFE && (b[1] & 0xC0) == 0xC0) return true;  // fec0::/10 site
        if (b[0] == 0xFF) return true;                   // ff00::/8 multicast
        if (b[0] == 0x20 && b[1] == 0x01 && b[2] == 0x0D && b[3] == 0xB8) {
            return true;                                 // 2001:db8::/32 docs
        }
        if (b[0] == 0x01 && b[1] == 0 && b[2] == 0 && b[3] == 0
                && b[4] == 0 && b[5] == 0 && b[6] == 0 && b[7] == 0) {
            return true;                                 // 100::/64 discard
        }
        return false;
    }

    /** IPv6 literal -> 16 bytes, or null when it does not parse. */
    static int[] parseIpv6(String host) {
        String h = host;
        // An embedded dotted IPv4 tail counts as two groups.
        int lastColon = h.lastIndexOf(':');
        if (lastColon >= 0 && h.indexOf('.') > lastColon) {
            int[] v4 = parseIpv4(h.substring(lastColon + 1));
            if (v4 == null) return null;
            h = h.substring(0, lastColon + 1)
                    + Integer.toHexString((v4[0] << 8) | v4[1])
                    + ":" + Integer.toHexString((v4[2] << 8) | v4[3]);
        }
        int doubleColon = h.indexOf("::");
        String head = doubleColon >= 0 ? h.substring(0, doubleColon) : h;
        String tail = doubleColon >= 0 ? h.substring(doubleColon + 2) : null;
        if (tail != null && tail.contains("::")) return null;
        int[] headGroups = parseGroups(head);
        int[] tailGroups = tail == null ? new int[0] : parseGroups(tail);
        if (headGroups == null || tailGroups == null) return null;
        int total = headGroups.length + tailGroups.length;
        if (tail == null ? total != 8 : total > 7) return null;
        int[] out = new int[16];
        int at = 0;
        for (int group : headGroups) {
            out[at++] = (group >> 8) & 0xFF;
            out[at++] = group & 0xFF;
        }
        at = 16 - tailGroups.length * 2;
        for (int group : tailGroups) {
            out[at++] = (group >> 8) & 0xFF;
            out[at++] = group & 0xFF;
        }
        return out;
    }

    private static int[] parseGroups(String part) {
        if (part.length() == 0) return new int[0];
        String[] pieces = part.split(":", -1);
        int[] out = new int[pieces.length];
        for (int i = 0; i < pieces.length; i++) {
            String piece = pieces[i];
            if (piece.length() == 0 || piece.length() > 4) return null;
            int value = 0;
            for (int j = 0; j < piece.length(); j++) {
                int digit = Character.digit(piece.charAt(j), 16);
                if (digit < 0) return null;
                value = (value << 4) | digit;
            }
            out[i] = value;
        }
        return out;
    }
}
