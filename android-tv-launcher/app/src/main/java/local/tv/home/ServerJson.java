package local.tv.home;

import java.io.IOException;
import java.util.*;

/**
 * A small JSON reader and writer for the MovieHub server's replies (see docs/SERVER_API.md). Plain
 * Java, so ServerClient is tested on the JVM. Objects become maps, arrays lists, numbers doubles.
 */
final class ServerJson {

    private static final int MAX_DEPTH = 16;

    private final String text;
    private int at;

    private ServerJson(String text) {
        this.text = text;
    }

    static Object parse(String text) throws IOException {
        ServerJson reader = new ServerJson(text);
        Object value = reader.value(0);
        reader.space();
        if (reader.at != text.length()) throw new IOException("Unexpected text after server reply");
        return value;
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> object(String text) throws IOException {
        Object value = parse(text);
        if (!(value instanceof Map)) throw new IOException("Server reply is not an object");
        return (Map<String, Object>) value;
    }

    static String string(Map<String, Object> object, String key) {
        Object value = object.get(key);
        return value instanceof String ? (String) value : "";
    }

    static long number(Map<String, Object> object, String key, long fallback) {
        Object value = object.get(key);
        return value instanceof Double ? ((Double) value).longValue() : fallback;
    }

    /** Writes a flat object of strings, numbers, booleans and string lists. Nulls are left out. */
    static String write(Map<String, Object> object) {
        StringBuilder out = new StringBuilder("{");
        for (Map.Entry<String, Object> entry : object.entrySet()) {
            if (entry.getValue() == null) continue;
            if (out.length() > 1) out.append(',');
            quote(out, entry.getKey());
            out.append(':');
            Object value = entry.getValue();
            if (value instanceof Number || value instanceof Boolean) {
                out.append(value);
            } else if (value instanceof Collection) {
                out.append('[');
                boolean first = true;
                for (Object item : (Collection<?>) value) {
                    if (!first) out.append(',');
                    first = false;
                    quote(out, String.valueOf(item));
                }
                out.append(']');
            } else {
                quote(out, String.valueOf(value));
            }
        }
        return out.append('}').toString();
    }

    private static void quote(StringBuilder out, String value) {
        out.append('"');
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '"' || c == '\\') {
                out.append('\\').append(c);
            } else if (c < 0x20) {
                out.append(String.format(Locale.ROOT, "\\u%04x", (int) c));
            } else {
                out.append(c);
            }
        }
        out.append('"');
    }

    private void space() {
        while (at < text.length() && Character.isWhitespace(text.charAt(at))) at++;
    }

    private char peek() throws IOException {
        space();
        if (at >= text.length()) throw new IOException("Server reply ended early");
        return text.charAt(at);
    }

    private Object value(int depth) throws IOException {
        if (depth > MAX_DEPTH) throw new IOException("Server reply nested too deeply");
        char c = peek();
        if (c == '{') return objectValue(depth);
        if (c == '[') return arrayValue(depth);
        if (c == '"') return stringValue();
        if (text.startsWith("true", at)) {
            at += 4;
            return Boolean.TRUE;
        }
        if (text.startsWith("false", at)) {
            at += 5;
            return Boolean.FALSE;
        }
        if (text.startsWith("null", at)) {
            at += 4;
            return null;
        }
        return numberValue();
    }

    private Map<String, Object> objectValue(int depth) throws IOException {
        Map<String, Object> object = new LinkedHashMap<>();
        at++;
        if (peek() == '}') {
            at++;
            return object;
        }
        while (true) {
            if (peek() != '"') throw new IOException("Server reply has a bad key");
            String key = stringValue();
            if (peek() != ':') throw new IOException("Server reply is missing ':'");
            at++;
            object.put(key, value(depth + 1));
            char next = peek();
            at++;
            if (next == '}') return object;
            if (next != ',') throw new IOException("Server reply is missing ','");
        }
    }

    private List<Object> arrayValue(int depth) throws IOException {
        List<Object> array = new ArrayList<>();
        at++;
        if (peek() == ']') {
            at++;
            return array;
        }
        while (true) {
            array.add(value(depth + 1));
            char next = peek();
            at++;
            if (next == ']') return array;
            if (next != ',') throw new IOException("Server reply is missing ','");
        }
    }

    private String stringValue() throws IOException {
        StringBuilder out = new StringBuilder();
        at++;
        while (at < text.length()) {
            char c = text.charAt(at++);
            if (c == '"') return out.toString();
            if (c != '\\') {
                out.append(c);
                continue;
            }
            if (at >= text.length()) break;
            char escaped = text.charAt(at++);
            switch (escaped) {
                case 'n':
                    out.append('\n');
                    break;
                case 't':
                    out.append('\t');
                    break;
                case 'r':
                    out.append('\r');
                    break;
                case 'b':
                    out.append('\b');
                    break;
                case 'f':
                    out.append('\f');
                    break;
                case 'u':
                    if (at + 4 > text.length()) throw new IOException("Server reply has a bad escape");
                    try {
                        out.append((char) Integer.parseInt(text.substring(at, at + 4), 16));
                    } catch (NumberFormatException e) {
                        throw new IOException("Server reply has a bad escape");
                    }
                    at += 4;
                    break;
                default:
                    out.append(escaped);
            }
        }
        throw new IOException("Server reply has an unfinished string");
    }

    private Double numberValue() throws IOException {
        int start = at;
        while (at < text.length() && "+-0123456789.eE".indexOf(text.charAt(at)) >= 0) at++;
        if (start == at) throw new IOException("Server reply has an unexpected character");
        try {
            return Double.valueOf(text.substring(start, at));
        } catch (NumberFormatException e) {
            throw new IOException("Server reply has a bad number");
        }
    }
}
