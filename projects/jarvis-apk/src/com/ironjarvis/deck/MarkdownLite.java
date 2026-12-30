package com.ironjarvis.deck;

import android.graphics.Color;
import android.graphics.Typeface;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.BackgroundColorSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.StyleSpan;
import android.text.style.TypefaceSpan;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Lightweight Markdown to Spannable renderer for chat bubbles and docs. */
public final class MarkdownLite {
    private static final Pattern INLINE = Pattern.compile("(\\*\\*[^*]+\\*\\*|`[^`]+`)");
    private static final int CODE_BG = Color.rgb(13, 27, 44);
    private static final int CODE_FG = Color.rgb(124, 235, 255);

    private MarkdownLite() {}

    public static CharSequence render(String md, int textColor, int headColor) {
        if (md == null) return "";
        SpannableStringBuilder out = new SpannableStringBuilder();
        String[] lines = md.replace("\r\n", "\n").split("\n", -1);
        boolean inFence = false;
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            if (line.trim().startsWith("```")) {
                inFence = !inFence;
                continue;
            }
            int start = out.length();
            if (inFence) {
                out.append(line.length() == 0 ? " " : line);
                out.setSpan(new TypefaceSpan("monospace"), start, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                out.setSpan(new ForegroundColorSpan(CODE_FG), start, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                out.setSpan(new BackgroundColorSpan(CODE_BG), start, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            } else if (line.startsWith("#")) {
                String clean = line.replaceFirst("^#{1,6}\\s*", "");
                out.append(clean);
                out.setSpan(new StyleSpan(Typeface.BOLD), start, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                out.setSpan(new ForegroundColorSpan(headColor), start, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                out.setSpan(new RelativeSizeSpan(1.22f), start, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            } else if (line.startsWith("- ") || line.startsWith("* ")) {
                out.append("• ");
                appendInline(out, line.substring(2));
            } else {
                appendInline(out, line);
            }
            if (i < lines.length - 1) out.append("\n");
        }
        return out;
    }

    private static void appendInline(SpannableStringBuilder out, String s) {
        int pos = 0;
        Matcher m = INLINE.matcher(s);
        while (m.find()) {
            if (m.start() > pos) out.append(s, pos, m.start());
            String tok = m.group();
            int start = out.length();
            if (tok.startsWith("**")) {
                out.append(tok, 2, tok.length() - 2);
                out.setSpan(new StyleSpan(Typeface.BOLD), start, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            } else {
                out.append(tok, 1, tok.length() - 1);
                out.setSpan(new TypefaceSpan("monospace"), start, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                out.setSpan(new ForegroundColorSpan(CODE_FG), start, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            pos = m.end();
        }
        if (pos < s.length()) out.append(s, pos, s.length());
    }
}
