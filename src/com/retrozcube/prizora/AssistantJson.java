package com.retrozcube.prizora;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Just enough JSON for the assistant dialog, with no Android types.
 *
 * Android has org.json, but its android.jar copy is a stub that
 * throws on a plain JVM -- so a dialog built on it could never have
 * its storage, request-building or streaming tests run off a phone,
 * and those are exactly the parts that must not be hoped for. This
 * is a small, strict parser and writer instead: objects keep their
 * order, whole numbers stay whole (timestamps must not come back as
 * 1.7E12), unicode escapes including surrogate pairs are honoured,
 * and anything malformed is refused rather than half-read. The
 * dialog only ever reads Prizora's own files and provider answers,
 * and writes its own chat; nothing here is a general-purpose
 * library and it does not try to be.
 */
final class AssistantJson {

    private AssistantJson() { }

    static Object parse(String text) {
        if (text == null) {
            return null;
        }
        Parser p = new Parser(text);
        Object value = p.value();
        p.space();
        if (!p.end()) {
            throw new IllegalArgumentException("trailing characters");
        }
        return value;
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> object(Object value) {
        return value instanceof Map ? (Map<String, Object>) value : null;
    }

    @SuppressWarnings("unchecked")
    static List<Object> array(Object value) {
        return value instanceof List ? (List<Object>) value : null;
    }

    static String string(Map<String, Object> map, String key) {
        Object v = map == null ? null : map.get(key);
        return v instanceof String ? (String) v : null;
    }

    static String stringOr(Map<String, Object> map, String key, String fallback) {
        String v = string(map, key);
        return v == null ? fallback : v;
    }

    static boolean bool(Map<String, Object> map, String key, boolean fallback) {
        Object v = map == null ? null : map.get(key);
        return v instanceof Boolean ? (Boolean) v : fallback;
    }

    static double number(Map<String, Object> map, String key, double fallback) {
        Object v = map == null ? null : map.get(key);
        return v instanceof Number ? ((Number) v).doubleValue() : fallback;
    }

    static String write(Object value) {
        StringBuilder out = new StringBuilder();
        write(value, out);
        return out.toString();
    }

    private static void write(Object value, StringBuilder out) {
        if (value == null) {
            out.append("null");
        } else if (value instanceof String) {
            writeString((String) value, out);
        } else if (value instanceof Boolean) {
            out.append(value.toString());
        } else if (value instanceof Number) {
            double d = ((Number) value).doubleValue();
            if (Double.isNaN(d) || Double.isInfinite(d)) {
                out.append("null");
            } else if (value instanceof Double || value instanceof Float) {
                // 1.0 is written 1.0, 0.75 stays 0.75; no locale commas.
                out.append(Double.toString(d));
            } else {
                out.append(value.toString());
            }
        } else if (value instanceof Map) {
            out.append('{');
            boolean first = true;
            for (Map.Entry<?, ?> e : ((Map<?, ?>) value).entrySet()) {
                if (e.getKey() == null) {
                    continue;
                }
                if (!first) {
                    out.append(',');
                }
                first = false;
                writeString(String.valueOf(e.getKey()), out);
                out.append(':');
                write(e.getValue(), out);
            }
            out.append('}');
        } else if (value instanceof List) {
            out.append('[');
            boolean first = true;
            for (Object item : (List<?>) value) {
                if (!first) {
                    out.append(',');
                }
                first = false;
                write(item, out);
            }
            out.append(']');
        } else {
            writeString(String.valueOf(value), out);
        }
    }

    private static void writeString(String s, StringBuilder out) {
        out.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"': out.append("\\\""); break;
                case '\\': out.append("\\\\"); break;
                case '\n': out.append("\\n"); break;
                case '\r': out.append("\\r"); break;
                case '\t': out.append("\\t"); break;
                case '\b': out.append("\\b"); break;
                case '\f': out.append("\\f"); break;
                default:
                    if (c < 0x20) {
                        out.append("\\u");
                        String hex = Integer.toHexString(c);
                        for (int k = hex.length(); k < 4; k++) {
                            out.append('0');
                        }
                        out.append(hex);
                    } else {
                        out.append(c);
                    }
            }
        }
        out.append('"');
    }

    private static final class Parser {
        private final String s;
        private int i;
        private int depth;

        Parser(String s) {
            this.s = s;
        }

        boolean end() {
            return i >= s.length();
        }

        void space() {
            while (i < s.length()) {
                char c = s.charAt(i);
                if (c == ' ' || c == '\n' || c == '\r' || c == '\t'
                        || c == '\uFEFF') {
                    i++;
                } else {
                    return;
                }
            }
        }

        private char peek() {
            space();
            if (end()) {
                throw new IllegalArgumentException("unexpected end");
            }
            return s.charAt(i);
        }

        private void expect(char c) {
            if (peek() != c) {
                throw new IllegalArgumentException("expected " + c);
            }
            i++;
        }

        private boolean take(String word) {
            space();
            if (s.regionMatches(i, word, 0, word.length())) {
                i += word.length();
                return true;
            }
            return false;
        }

        Object value() {
            char c = peek();
            if (c == '{' || c == '[') {
                /* A hostile endpoint's [[[[... must be a plain
                   parse error, not a stack overflow (audit). */
                if (++depth > 100) {
                    throw new IllegalArgumentException("too deep");
                }
                try {
                    return c == '{' ? object() : array();
                } finally {
                    depth--;
                }
            }
            if (c == '"') {
                return string();
            }
            if (take("true")) {
                return Boolean.TRUE;
            }
            if (take("false")) {
                return Boolean.FALSE;
            }
            if (take("null")) {
                return null;
            }
            return number();
        }

        private Map<String, Object> object() {
            expect('{');
            Map<String, Object> out = new LinkedHashMap<String, Object>();
            if (peek() == '}') {
                i++;
                return out;
            }
            while (true) {
                String key = string();
                expect(':');
                out.put(key, value());
                char c = peek();
                i++;
                if (c == '}') {
                    return out;
                }
                if (c != ',') {
                    throw new IllegalArgumentException("expected , or }");
                }
            }
        }

        private List<Object> array() {
            expect('[');
            List<Object> out = new ArrayList<Object>();
            if (peek() == ']') {
                i++;
                return out;
            }
            while (true) {
                out.add(value());
                char c = peek();
                i++;
                if (c == ']') {
                    return out;
                }
                if (c != ',') {
                    throw new IllegalArgumentException("expected , or ]");
                }
            }
        }

        private String string() {
            expect('"');
            StringBuilder out = new StringBuilder();
            while (i < s.length()) {
                char c = s.charAt(i++);
                if (c == '"') {
                    return out.toString();
                }
                if (c != '\\') {
                    out.append(c);
                    continue;
                }
                if (i >= s.length()) {
                    break;
                }
                char e = s.charAt(i++);
                switch (e) {
                    case '"': out.append('"'); break;
                    case '\\': out.append('\\'); break;
                    case '/': out.append('/'); break;
                    case 'b': out.append('\b'); break;
                    case 'f': out.append('\f'); break;
                    case 'n': out.append('\n'); break;
                    case 'r': out.append('\r'); break;
                    case 't': out.append('\t'); break;
                    case 'u':
                        // Appending both halves of a surrogate pair as
                        // chars is exactly the string Java wants.
                        out.append((char) hex4());
                        break;
                    default:
                        throw new IllegalArgumentException("bad escape");
                }
            }
            throw new IllegalArgumentException("unterminated string");
        }

        private int hex4() {
            if (i + 4 > s.length()) {
                throw new IllegalArgumentException("bad unicode escape");
            }
            int v = 0;
            for (int k = 0; k < 4; k++) {
                int d = Character.digit(s.charAt(i++), 16);
                if (d < 0) {
                    throw new IllegalArgumentException("bad unicode escape");
                }
                v = v * 16 + d;
            }
            return v;
        }

        private Object number() {
            space();
            int start = i;
            while (i < s.length()
                    && "-+0123456789.eE".indexOf(s.charAt(i)) >= 0) {
                i++;
            }
            if (start == i) {
                throw new IllegalArgumentException("bad value");
            }
            String text = s.substring(start, i);
            try {
                if (text.indexOf('.') < 0 && text.indexOf('e') < 0
                        && text.indexOf('E') < 0) {
                    return Long.valueOf(text);
                }
                return Double.valueOf(text);
            } catch (NumberFormatException e) {
                // A whole number too big for a long is still a number.
                try {
                    return Double.valueOf(text);
                } catch (NumberFormatException e2) {
                    throw new IllegalArgumentException("bad number");
                }
            }
        }
    }
}
