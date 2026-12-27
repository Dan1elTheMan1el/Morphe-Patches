package app.danielthemaniel.patches.applemusic.extension;

import android.text.Html;
import com.apple.android.music.ttml.javanative.model.LyricsAgent;
import com.apple.android.music.ttml.javanative.model.LyricsAgentVector;
import com.apple.android.music.ttml.javanative.model.LyricsLine;
import com.apple.android.music.ttml.javanative.model.LyricsLineVector;
import com.apple.android.music.ttml.javanative.model.LyricsSectionVector;
import com.apple.android.music.ttml.javanative.model.LyricsWord;
import com.apple.android.music.ttml.javanative.model.LyricsWordVector;
import com.apple.android.music.ttml.javanative.model.SongInfo;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Plain copy of a song's lyrics, taken out of Apple Music's native lyrics objects. Times are in ms. */
final class Lyrics {
    /** Gaps at least this long get the "instrumental" dots, as in the phone app. */
    private static final int INSTRUMENTAL_MS = 7000;

    static final class Word {
        final int begin, end;       // ms
        final int from, to;         // offsets in Line.text
        Word(int begin, int end, int from, int to) { this.begin = begin; this.end = end; this.from = from; this.to = to; }
    }

    static final class Line {
        final int begin, end;
        final String text;          // empty for instrumental dots
        final String background;    // background vocals, or null
        final Word[] words;         // empty when only the line is timed
        final boolean opposite;     // second singer of a duet: drawn on the other side
        Line(int begin, int end, String text, String background, Word[] words, boolean opposite) {
            this.begin = begin; this.end = end; this.text = text; this.background = background; this.words = words; this.opposite = opposite;
        }
        boolean instrumental() { return text.isEmpty(); }
    }

    final boolean synced;
    final boolean duet;
    final List<Line> lines;

    Lyrics(boolean synced, List<Line> lines) {
        this.synced = synced;
        this.lines = Collections.unmodifiableList(lines);
        boolean opposite = false;
        for (Line line : lines) opposite |= line.opposite;
        this.duet = opposite;
    }

    /** Index of the line being sung at a position, or -1 before the first one. */
    int at(long position) {
        int low = 0, high = lines.size() - 1, found = -1;
        while (low <= high) {
            int middle = (low + high) >>> 1;
            if (lines.get(middle).begin <= position) { found = middle; low = middle + 1; } else high = middle - 1;
        }
        return found;
    }

    /** Untimed text, such as lyrics the user typed in. */
    static Lyrics plain(String text) {
        List<Line> lines = new ArrayList<>();
        for (String line : text.split("\\r?\\n")) if (!line.trim().isEmpty()) lines.add(new Line(0, 0, line.trim(), null, new Word[0], false));
        return lines.isEmpty() ? null : new Lyrics(false, lines);
    }

    static Lyrics from(SongInfo.SongInfoNative info) {
        long timing = info.getTiming(); // 0 none, 1 line, 2 word
        boolean synced = timing != 0;
        Map<String, String> agents = agents(info);
        int singers = 0;
        for (String type : agents.values()) if ("Person".equals(type) || "Other".equals(type)) singers++;

        List<Line> sung = new ArrayList<>();
        String previousAgent = null;
        boolean previousOpposite = false;
        LyricsSectionVector sections = info.getSections();
        for (long s = 0; s < sections.size(); s++) {
            LyricsLineVector lines = sections.get(s).get().getLines();
            for (long l = 0; l < lines.size(); l++) {
                LyricsLine.LyricsLineNative line = lines.get(l).get();
                String text = text(line.getHtmlLineText()).trim();
                String background = text(line.getHtmlBackgroundVocalsLineText()).trim();
                if (text.isEmpty()) { text = background; background = ""; }
                if (text.isEmpty()) continue;

                boolean opposite = false;
                String agent = line.getAgent();
                if (singers > 1 && agent != null && !agent.isEmpty() && !"Group".equals(agents.get(agent))) {
                    if (previousAgent == null) opposite = "Other".equals(agents.get(agent));
                    else opposite = agent.equals(previousAgent) ? previousOpposite : !previousOpposite;
                    previousAgent = agent; previousOpposite = opposite;
                }
                Word[] words = timing == 2 ? words(line.getWords(), text) : new Word[0];
                sung.add(new Line(line.getBegin(), line.getEnd(), text, background.isEmpty() ? null : background, words, opposite));
            }
        }
        if (sung.isEmpty()) return null;
        if (!synced) return new Lyrics(false, sung);

        sung.sort((a, b) -> Integer.compare(a.begin, b.begin));
        List<Line> all = new ArrayList<>();
        int end = 0;
        for (Line line : sung) {
            if (line.begin - end >= INSTRUMENTAL_MS) all.add(new Line(end, line.begin, "", null, new Word[0], false));
            all.add(line);
            end = Math.max(end, line.end);
        }
        return new Lyrics(true, all);
    }

    /** Matches the timed words (or syllables) to the line's text. A line that doesn't match keeps line timing. */
    private static Word[] words(LyricsWordVector vector, String text) {
        List<Word> words = new ArrayList<>();
        int cursor = 0;
        for (long w = 0; w < vector.size(); w++) {
            LyricsWord.LyricsWordNative word = vector.get(w).get();
            if (word.isWhitespace()) continue;
            String part = text(word.getHtmlLineText()).trim();
            if (part.isEmpty()) continue;
            int from = text.indexOf(part, cursor);
            if (from < 0) return new Word[0];
            cursor = from + part.length();
            words.add(new Word(word.getBegin(), word.getEnd(), from, cursor));
        }
        return words.toArray(new Word[0]);
    }

    private static Map<String, String> agents(SongInfo.SongInfoNative info) {
        Map<String, String> types = new HashMap<>();
        try {
            LyricsAgentVector agents = info.getAgents();
            for (long a = 0; a < agents.size(); a++) {
                LyricsAgent.LyricsAgentNative agent = agents.get(a).get();
                // The enum's class name is obfuscated, its constants (Person, Group, Other...) are not.
                types.put(agent.getId(), String.valueOf(agent.getClass().getMethod("getType").invoke(agent)));
            }
        } catch (ReflectiveOperationException | RuntimeException unavailable) {
            CarLog.w("Duet singers unavailable", unavailable);
            types.clear();
        }
        return types;
    }

    private static String text(String html) {
        if (html == null) return "";
        return html.indexOf('&') < 0 && html.indexOf('<') < 0 ? html : Html.fromHtml(html, Html.FROM_HTML_MODE_LEGACY).toString();
    }
}
