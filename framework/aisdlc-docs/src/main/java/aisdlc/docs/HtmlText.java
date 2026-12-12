package aisdlc.docs;

import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * HTML to plain text for {@code docs web} and for Javadoc pages (spec section 13.2). {@code script}, {@code style},
 * {@code nav}, {@code header} and {@code footer} are dropped with their content, comments are dropped, entities are
 * decoded, and whitespace is folded (text inside {@code pre} keeps its lines and spaces). Control and invisible
 * formatting characters are removed from the result ({@link #sanitize}), because the text goes to an agent.
 */
public final class HtmlText {

    private static final Set<String> DROPPED = Set.of("script", "style", "nav", "header", "footer");
    private static final Set<String> RAW_TEXT = Set.of("script", "style");
    private static final Set<String> BLOCK = Set.of("p", "div", "br", "ul", "ol", "li", "tr", "table", "h1", "h2", "h3",
            "h4", "h5", "h6", "section", "article", "main", "aside", "blockquote", "pre", "dl", "dt", "dd", "hr", "form",
            "figure", "figcaption", "details", "summary", "caption", "thead", "tbody", "tfoot", "title", "body", "html",
            "head", "address", "fieldset", "legend", "td", "th");

    // Placeholders for characters that must survive the line folding of the last pass.
    private static final char PRE_SPACE = '';
    private static final char PRE_NEWLINE = '';

    private static final Map<String, String> ENTITIES = Map.ofEntries(
            Map.entry("amp", "&"), Map.entry("lt", "<"), Map.entry("gt", ">"), Map.entry("quot", "\""),
            Map.entry("apos", "'"), Map.entry("nbsp", " "), Map.entry("copy", "©"), Map.entry("reg", "®"),
            Map.entry("trade", "™"), Map.entry("mdash", "—"), Map.entry("ndash", "–"),
            Map.entry("hellip", "…"), Map.entry("laquo", "«"), Map.entry("raquo", "»"),
            Map.entry("lsquo", "‘"), Map.entry("rsquo", "’"), Map.entry("ldquo", "“"),
            Map.entry("rdquo", "”"), Map.entry("bull", "•"), Map.entry("middot", "·"),
            Map.entry("times", "×"), Map.entry("rarr", "→"), Map.entry("larr", "←"),
            Map.entry("sect", "§"), Map.entry("para", "¶"), Map.entry("deg", "°"));

    private HtmlText() {
    }

    /** Turns a page into text. */
    public static String toText(String html) {
        StringBuilder out = new StringBuilder(Math.min(html.length(), 1 << 16));
        int n = html.length();
        int i = 0;
        String dropName = null; // inside a dropped element
        int dropDepth = 0;
        int preDepth = 0;
        while (i < n) {
            char c = html.charAt(i);
            if (c != '<') {
                int next = html.indexOf('<', i);
                if (next < 0) {
                    next = n;
                }
                if (dropName == null) {
                    appendText(out, decode(html.substring(i, next)), preDepth > 0);
                }
                i = next;
                continue;
            }
            if (html.startsWith("<!--", i)) {
                int end = html.indexOf("-->", i + 4);
                i = end < 0 ? n : end + 3;
                continue;
            }
            if (i + 1 < n && (html.charAt(i + 1) == '!' || html.charAt(i + 1) == '?')) {
                int end = html.indexOf('>', i);
                i = end < 0 ? n : end + 1;
                continue;
            }
            boolean closing = i + 1 < n && html.charAt(i + 1) == '/';
            int nameStart = i + (closing ? 2 : 1);
            if (nameStart >= n || !Character.isLetter(html.charAt(nameStart))) {
                if (dropName == null) {
                    out.append('<');
                }
                i++;
                continue;
            }
            int nameEnd = nameStart;
            while (nameEnd < n && (Character.isLetterOrDigit(html.charAt(nameEnd)) || html.charAt(nameEnd) == '-')) {
                nameEnd++;
            }
            String name = html.substring(nameStart, nameEnd).toLowerCase(Locale.ROOT);
            int end = tagEnd(html, nameEnd);
            boolean selfClosing = end > 1 && html.charAt(end - 2) == '/';
            i = end;
            if (dropName != null) {
                if (!closing && RAW_TEXT.contains(name) && !selfClosing) {
                    i = skipRaw(html, i, name);
                } else if (name.equals(dropName) && !selfClosing) {
                    dropDepth += closing ? -1 : 1;
                    if (dropDepth == 0) {
                        dropName = null;
                    }
                }
                continue;
            }
            if (!closing && DROPPED.contains(name) && !selfClosing) {
                if (RAW_TEXT.contains(name)) {
                    i = skipRaw(html, i, name);
                } else {
                    dropName = name;
                    dropDepth = 1;
                }
                continue;
            }
            if (name.equals("pre")) {
                preDepth = closing ? Math.max(0, preDepth - 1) : preDepth + 1;
            }
            if (BLOCK.contains(name)) {
                out.append('\n');
                if (!closing && name.equals("li")) {
                    out.append("- ");
                }
            } else if (!closing && (name.equals("td") || name.equals("th"))) {
                out.append(' ');
            }
        }
        return sanitize(fold(out.toString()));
    }

    /** Plain text: no markup handling, only {@link #sanitize}. */
    public static String plain(String text) {
        return sanitize(text);
    }

    /**
     * Removes control characters (except LF and TAB; CR becomes LF), the C1 range, and invisible or direction-changing
     * formatting characters (zero width, bidi overrides, byte order mark), so a page cannot hide text from a reader or
     * move a terminal cursor.
     */
    public static String sanitize(String text) {
        StringBuilder sb = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\r') {
                if (i + 1 < text.length() && text.charAt(i + 1) == '\n') {
                    continue;
                }
                sb.append('\n');
            } else if (c == '\n' || c == '\t') {
                sb.append(c);
            } else if (c < 0x20 || (c >= 0x7F && c <= 0x9F)) {
                continue;
            } else if ((c >= 0x200B && c <= 0x200F) || (c >= 0x202A && c <= 0x202E) || (c >= 0x2060 && c <= 0x2064)
                    || (c >= 0x2066 && c <= 0x2069) || c == 0xFEFF || c == 0x00AD) {
                continue;
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    /** Cuts to at most {@code maxChars} characters, never inside a surrogate pair. */
    public static String cut(String text, int maxChars) {
        if (text.length() <= maxChars) {
            return text;
        }
        int end = Math.max(0, maxChars);
        if (end > 0 && end < text.length() && Character.isHighSurrogate(text.charAt(end - 1))) {
            end--;
        }
        return text.substring(0, end);
    }

    // ---- internals ----

    /** Index after the {@code >} that ends the tag, skipping quoted attribute values. */
    private static int tagEnd(String html, int from) {
        int n = html.length();
        char quote = 0;
        for (int j = from; j < n; j++) {
            char c = html.charAt(j);
            if (quote != 0) {
                if (c == quote) {
                    quote = 0;
                }
            } else if (c == '"' || c == '\'') {
                quote = c;
            } else if (c == '>') {
                return j + 1;
            }
        }
        return n;
    }

    /** Index after the closing tag of a raw-text element, or the end of the input. */
    private static int skipRaw(String html, int from, String name) {
        String close = "</" + name;
        int at = from;
        while (true) {
            int lt = html.indexOf("</", at);
            if (lt < 0) {
                return html.length();
            }
            if (html.regionMatches(true, lt, close, 0, close.length())) {
                int end = html.indexOf('>', lt);
                return end < 0 ? html.length() : end + 1;
            }
            at = lt + 2;
        }
    }

    private static void appendText(StringBuilder out, String text, boolean pre) {
        if (pre) {
            for (int k = 0; k < text.length(); k++) {
                char c = text.charAt(k);
                if (c == '\n') {
                    out.append(PRE_NEWLINE);
                } else if (c == '\r') {
                    continue;
                } else if (c == '\t') {
                    out.append(String.valueOf(PRE_SPACE).repeat(4));
                } else if (c == ' ' || c == ' ') {
                    out.append(PRE_SPACE);
                } else {
                    out.append(c);
                }
            }
            return;
        }
        boolean space = false;
        for (int k = 0; k < text.length(); k++) {
            char c = text.charAt(k);
            if (Character.isWhitespace(c) || c == ' ') {
                space = true;
            } else {
                if (space) {
                    out.append(' ');
                    space = false;
                }
                out.append(c);
            }
        }
        if (space) {
            out.append(' ');
        }
    }

    /** One pass over the lines: trim, fold runs of spaces, drop empty lines (blank lines in {@code pre} are kept). */
    private static String fold(String raw) {
        StringBuilder sb = new StringBuilder(raw.length());
        for (String line : raw.split("\n", -1)) {
            String folded = foldSpaces(line.strip());
            if (folded.isEmpty()) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append('\n');
            }
            sb.append(folded);
        }
        return sb.toString().replace(PRE_SPACE, ' ').replace(PRE_NEWLINE, '\n');
    }

    private static String foldSpaces(String line) {
        StringBuilder sb = new StringBuilder(line.length());
        boolean space = false;
        for (int k = 0; k < line.length(); k++) {
            char c = line.charAt(k);
            if (c == ' ' || c == '\t') {
                space = true;
            } else {
                if (space) {
                    sb.append(' ');
                    space = false;
                }
                sb.append(c);
            }
        }
        return sb.toString();
    }

    /** Decodes the common named entities and every numeric one; an unknown entity is left as written. */
    static String decode(String s) {
        if (s.indexOf('&') < 0) {
            return s;
        }
        StringBuilder sb = new StringBuilder(s.length());
        int n = s.length();
        for (int i = 0; i < n; i++) {
            char c = s.charAt(i);
            if (c != '&') {
                sb.append(c);
                continue;
            }
            int semi = s.indexOf(';', i + 1);
            if (semi < 0 || semi - i > 12) {
                sb.append(c);
                continue;
            }
            String body = s.substring(i + 1, semi);
            String decoded = null;
            if (body.startsWith("#")) {
                try {
                    int cp = body.length() > 1 && (body.charAt(1) == 'x' || body.charAt(1) == 'X')
                            ? Integer.parseInt(body.substring(2), 16)
                            : Integer.parseInt(body.substring(1));
                    if (cp > 0 && cp <= 0x10FFFF && !(cp >= 0xD800 && cp <= 0xDFFF)) {
                        decoded = new String(Character.toChars(cp));
                    }
                } catch (NumberFormatException e) {
                    decoded = null;
                }
            } else {
                decoded = ENTITIES.get(body);
            }
            if (decoded == null) {
                sb.append(c);
            } else {
                sb.append(decoded);
                i = semi;
            }
        }
        return sb.toString();
    }
}
