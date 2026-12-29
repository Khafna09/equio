package com.equio.backend.emailintake.domain;

import java.io.IOException;
import java.io.StringReader;
import java.util.regex.Pattern;
import javax.swing.text.MutableAttributeSet;
import javax.swing.text.html.HTML;
import javax.swing.text.html.HTMLEditorKit;
import javax.swing.text.html.parser.ParserDelegator;

public final class EmailBody {
    private static final int MAX_HTML = 64 * 1024;
    private static final Pattern REPLY_QUOTE = Pattern.compile("(?im)^\\s*(?:on .+ wrote:|el .+ escribi[o\\u00f3]:|>)");
    private static final Pattern FORWARD_MARKER = Pattern.compile(
            "(?im)^[ \\t]*-{2,}[ \\t]*(?:forwarded message|mensaje reenviado|original message|mensaje original)[ \\t]*-{2,}[ \\t]*\\r?$");
    private static final Pattern FORWARD_HEADER = Pattern.compile(
            "(?i)^[ \\t]*(?:from|to|sent|date|subject|cc|de|para|enviado|fecha|asunto|cc)\\s*:.*$");
    private static final Pattern SUBJECT_HEADER = Pattern.compile("(?i)^[ \\t]*(?:subject|asunto)\\s*:.*$");

    private EmailBody() {}

    public static String text(String plain, String html) {
        if (plain != null && !plain.isBlank()) return bounded(plain);
        if (html == null || html.isBlank() || html.length() > MAX_HTML) return null;
        var output = new StringBuilder();
        try {
            // Tokenize without rendering, fetching resources or executing scripts.
            new ParserDelegator().parse(new StringReader(html), new HTMLEditorKit.ParserCallback() {
                @Override public void handleText(char[] value, int pos) { output.append(value); }
                @Override public void handleSimpleTag(HTML.Tag tag, MutableAttributeSet attrs, int pos) {
                    if (tag == HTML.Tag.BR || tag == HTML.Tag.HR) output.append('\n');
                }
                @Override public void handleEndTag(HTML.Tag tag, int pos) {
                    if (tag == HTML.Tag.TR || tag == HTML.Tag.P || tag == HTML.Tag.DIV || tag == HTML.Tag.LI
                            || tag == HTML.Tag.TD || tag == HTML.Tag.TH) output.append('\n');
                }
            }, true);
            return bounded(output.toString());
        } catch (IOException ex) {
            return null;
        }
    }

    private static String bounded(String value) {
        var quote = REPLY_QUOTE.matcher(value);
        String current = quote.find() ? value.substring(0, quote.start()) : value;
        if (current.length() > EmailTextTriage.MAX_TEXT_LENGTH) return null;
        var forwarded = FORWARD_MARKER.matcher(current);
        if (!forwarded.find()) return current;
        int start = forwarded.end();
        if (forwarded.find()) return null;
        String[] lines = current.substring(start).stripLeading().split("\\R", -1);
        int headerEnd = 0;
        while (headerEnd < lines.length && FORWARD_HEADER.matcher(lines[headerEnd]).matches()) {
            boolean subject = SUBJECT_HEADER.matcher(lines[headerEnd++]).matches();
            if (subject && headerEnd + 1 < lines.length && !lines[headerEnd].isBlank()
                    && !FORWARD_HEADER.matcher(lines[headerEnd]).matches()
                    && FORWARD_HEADER.matcher(lines[headerEnd + 1]).matches()) {
                // Gmail may wrap a long subject without indenting its continuation.
                headerEnd++;
            }
        }
        // Without a clearly delimited header block, do not relocate fields across a chain.
        if (headerEnd == 0 || headerEnd >= lines.length || !lines[headerEnd].isBlank()) return null;
        return String.join("\n", java.util.Arrays.copyOfRange(lines, headerEnd + 1, lines.length)).stripLeading();
    }
}
