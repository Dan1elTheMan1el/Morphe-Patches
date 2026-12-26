package app.danielthemaniel.patches.applemusic.extension;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Shader;
import android.os.SystemClock;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.view.View;

/**
 * The lyrics, in the style of Apple Music's phone view: the sung line is bright and fills word by
 * word, the coming lines wait below it, and everything glides up when the line changes.
 */
final class LyricsView extends View {
    /** Lines light up slightly early, so they can be read as they are sung. */
    private static final int LEAD_MS = 300;
    private static final int SCROLL_MS = 650;
    private static final int STAGGER_MS = 35;
    private static final int FOCUS_MS = 160;
    private static final int UNSUNG = 0x73; // alpha of the part of the line that hasn't been sung yet
    private static final int WHITE = 0xffffffff;

    /** A line laid out for the current width. */
    private static final class Row {
        final Lyrics.Line line;
        StaticLayout main, background;
        float y, height;
        float from;    // scroll offset the current glide started at
        float focus;   // 0 waiting, 1 being sung
        Row(Lyrics.Line line) { this.line = line; }
    }

    private final NowPlaying player;
    private final TextPaint lyricPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG), backgroundPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shape = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Matrix matrix = new Matrix();

    private boolean dirty = true;
    private float unit = 1, rest = .34f, anchor, feather;

    private Lyrics lyrics;
    private Row[] rows = new Row[0];
    private float contentHeight;
    private LinearGradient fill;
    private int current = -1, previous = -1;
    private long glideAt, frameAt;
    private long loadingSince;
    private int laidOutWidth;

    LyricsView(Context context, NowPlaying player) {
        super(context);
        this.player = player;
        for (TextPaint paint : new TextPaint[] { lyricPaint, backgroundPaint }) {
            paint.setTypeface(Style.bold(context));
            paint.setColor(WHITE);
        }
        shape.setColor(WHITE);
    }

    /** Size of the text and where the sung line rests, as a part of this view's height. */
    void setMetrics(float unit, float rest) {
        this.unit = unit;
        this.rest = rest;
        rows = new Row[0];
        lyrics = null;
        changed();
    }

    /** Song, lyrics or play state changed. */
    void changed() {
        dirty = true;
        invalidate();
    }

    @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) { dirty = true; }

    @Override protected void onVisibilityChanged(View changed, int visibility) {
        super.onVisibilityChanged(changed, visibility);
        if (visibility == VISIBLE) invalidate();
    }

    // ---- layout ------------------------------------------------------------------------------------

    private void layout() {
        dirty = false;
        lyricPaint.setTextSize(62 * unit);
        backgroundPaint.setTextSize(40 * unit);
        feather = 70 * unit;
        anchor = rest * getHeight();
        Lyrics now = player.lyrics();
        if (now != lyrics || laidOutWidth != getWidth()) {
            lyrics = now;
            laidOutWidth = getWidth();
            layoutLyrics();
            current = previous = -1;
            jumpTo(-1);
        }
        if (player.lyricsState() != NowPlaying.LyricsState.LOADING) loadingSince = 0;
        else if (loadingSince == 0) loadingSince = SystemClock.uptimeMillis();
    }

    private void layoutLyrics() {
        fill = new LinearGradient(0, 0, feather, 0, WHITE, UNSUNG << 24 | 0xffffff, Shader.TileMode.CLAMP);
        rows = new Row[lyrics == null ? 0 : lyrics.lines.size()];
        float y = 0, gap = 34 * unit;
        int width = Math.max(1, getWidth());
        // In duets each singer keeps to their side.
        int textWidth = lyrics != null && lyrics.duet ? Math.round(width * .85f) : width;
        for (int i = 0; i < rows.length; i++) {
            Row row = rows[i] = new Row(lyrics.lines.get(i));
            row.y = y;
            if (row.line.instrumental()) row.height = 44 * unit;
            else {
                row.main = text(row.line.text, lyricPaint, textWidth, row.line.opposite);
                row.height = row.main.getHeight();
                if (row.line.background != null) {
                    row.background = text(row.line.background, backgroundPaint, textWidth, row.line.opposite);
                    row.height += row.background.getHeight() + 6 * unit;
                }
            }
            y += row.height + gap;
        }
        contentHeight = Math.max(0, y - gap);
    }

    private static StaticLayout text(String text, TextPaint paint, int width, boolean opposite) {
        return StaticLayout.Builder.obtain(text, 0, text.length(), paint, width)
                .setAlignment(opposite ? Layout.Alignment.ALIGN_OPPOSITE : Layout.Alignment.ALIGN_NORMAL)
                .setLineSpacing(0, 1.04f).setIncludePad(false).setBreakStrategy(Layout.BREAK_STRATEGY_HIGH_QUALITY).build();
    }

    // ---- movement ----------------------------------------------------------------------------------

    private float target(int index) { return index < 0 || rows.length == 0 ? 0 : rows[Math.min(index, rows.length - 1)].y; }

    /** Places everything at once, without a glide. */
    private void jumpTo(int index) {
        for (Row row : rows) row.from = target(index);
        glideAt = 0;
    }

    private void moveTo(int index, long now) {
        for (int i = 0; i < rows.length; i++) rows[i].from = offset(i, now);
        previous = current;
        current = index;
        glideAt = now;
    }

    /** How far row i is scrolled up right now. Lower rows follow a little later, like a loose spring. */
    private float offset(int i, long now) {
        float to = target(current);
        if (glideAt == 0) return to;
        int step = current - previous;
        long delay = step == 1 ? STAGGER_MS * Math.max(0, Math.min(8, i - current + 1)) : 0;
        float t = Math.max(0, Math.min(1, (now - glideAt - delay) / (float) SCROLL_MS));
        float left = 1 - t;
        return to + (rows[i].from - to) * left * left * left * left;
    }

    private boolean gliding(long now) { return glideAt != 0 && now - glideAt < SCROLL_MS + 9 * STAGGER_MS; }

    // ---- drawing -----------------------------------------------------------------------------------

    @Override protected void onDraw(Canvas canvas) {
        if (getWidth() == 0 || getHeight() == 0) return;
        if (dirty) layout();
        long now = SystemClock.uptimeMillis(), position = player.position();
        float elapsed = frameAt == 0 ? 0 : Math.min(100, now - frameAt);
        frameAt = now;

        if (player.track() == null) { message(canvas, "Play something in Apple Music"); postInvalidateDelayed(500); return; }
        if (lyrics == null) {
            if (player.lyricsState() == NowPlaying.LyricsState.NONE) message(canvas, "No lyrics for this song");
            else if (loadingSince != 0 && now - loadingSince > 2000) message(canvas, "Loading lyrics\u2026");
            postInvalidateDelayed(500);
            return;
        }

        boolean busy;
        if (lyrics.synced) busy = drawSynced(canvas, now, position, elapsed);
        else { drawUnsynced(canvas, position); busy = false; }

        if (busy) postInvalidateOnAnimation();
        else if (player.playing()) postInvalidateDelayed(33);
    }

    private void message(Canvas canvas, String text) {
        lyricPaint.setShader(null);
        lyricPaint.setAlpha(0x8c);
        StaticLayout layout = text(text, lyricPaint, Math.max(1, getWidth()), false);
        canvas.save();
        canvas.translate(0, Math.max(0, (getHeight() - layout.getHeight()) / 2f));
        layout.draw(canvas);
        canvas.restore();
    }

    private boolean drawSynced(Canvas canvas, long now, long position, float elapsed) {
        int index = lyrics.at(position + LEAD_MS);
        if (index != current) {
            if (current == -1 && glideAt == 0) { current = index; jumpTo(index); } // just opened, or a new song
            else moveTo(index, now);
        }
        boolean busy = gliding(now);
        float step = elapsed / FOCUS_MS;
        for (int i = 0; i < rows.length; i++) {
            Row row = rows[i];
            // Overlapping lines (two singers at once) stay lit together.
            boolean lit = i == current || i < current && i >= current - 3 && row.line.end > position && !row.line.instrumental();
            float goal = lit ? 1 : 0;
            if (row.focus != goal) {
                row.focus = goal > row.focus ? Math.min(goal, row.focus + step) : Math.max(goal, row.focus - step * .5f);
                busy = true;
            }
            float top = anchor + row.y - offset(i, now);
            if (top > getHeight() || top + row.height < 0) continue;
            int distance = Math.abs(i - current);
            float rest = i < current ? .26f : Math.max(.24f, .46f - .05f * distance);
            drawRow(canvas, row, top, rest + (1 - rest) * row.focus, position);
        }
        return busy;
    }

    /** Untimed lyrics move along with the song as a whole. */
    private void drawUnsynced(Canvas canvas, long position) {
        long duration = player.duration();
        float travel = Math.max(0, contentHeight - (getHeight() - anchor) * .6f);
        float scroll = duration <= 0 ? 0 : travel * Math.max(0, Math.min(1, position / (float) duration));
        for (Row row : rows) {
            float top = anchor + row.y - scroll;
            if (top <= getHeight() && top + row.height >= 0) drawRow(canvas, row, top, .85f, -1);
        }
    }

    private void drawRow(Canvas canvas, Row row, float top, float alpha, long position) {
        alpha *= edge(top + row.height / 2);
        if (alpha <= .01f) return;
        if (row.line.instrumental()) { drawDots(canvas, row, top, position); return; }

        float scale = .965f + .035f * row.focus;
        float x = row.line.opposite ? getWidth() - row.main.getWidth() : 0;
        canvas.save();
        canvas.translate(x, top);
        canvas.scale(scale, scale, row.line.opposite ? row.main.getWidth() : 0, row.height / 2);
        boolean byWord = position >= 0 && row.focus > 0 && row.line.words.length > 0 && position < (long) row.line.end + 1500;
        lyricPaint.setAlpha(Math.round(255 * alpha));
        if (byWord) drawFilling(canvas, row, position);
        else { lyricPaint.setShader(null); row.main.draw(canvas); }
        if (row.background != null) {
            canvas.translate(0, row.main.getHeight() + 6 * unit);
            backgroundPaint.setAlpha(Math.round(255 * alpha * .7f));
            row.background.draw(canvas);
        }
        canvas.restore();
    }

    /** Draws a line with the sung part bright, one visual line at a time, with a soft edge. */
    private void drawFilling(Canvas canvas, Row row, long position) {
        StaticLayout text = row.main;
        for (int l = 0; l < text.getLineCount(); l++) {
            boolean rtl = text.getParagraphDirection(l) == Layout.DIR_RIGHT_TO_LEFT;
            float left = text.getLineLeft(l), right = text.getLineRight(l), width = Math.max(1, right - left);
            float sung = sung(row, l, position, rtl ? right : left);
            float done = Math.max(0, Math.min(1, (rtl ? right - sung : sung - left) / width));
            // The soft edge starts outside the text and has fully passed it at the end.
            float bright = rtl ? sung + feather * (1 - done) : sung - feather * (1 - done);
            matrix.setScale(rtl ? -1 : 1, 1);
            matrix.postTranslate(bright, 0);
            fill.setLocalMatrix(matrix);
            lyricPaint.setShader(fill);
            canvas.save();
            float bleed = l == 0 || l == text.getLineCount() - 1 ? 20 * unit : 0;
            canvas.clipRect(-20 * unit, text.getLineTop(l) - (l == 0 ? bleed : 0), text.getWidth() + 20 * unit,
                    text.getLineBottom(l) + (l == text.getLineCount() - 1 ? bleed : 0));
            text.draw(canvas);
            canvas.restore();
        }
        lyricPaint.setShader(null);
    }

    /** Where on visual line l the singing has got to. */
    private float sung(Row row, int l, long position, float start) {
        StaticLayout text = row.main;
        int first = text.getLineStart(l), end = text.getLineEnd(l);
        float x = start;
        for (Lyrics.Word word : row.line.words) {
            if (word.from < first) continue;
            if (word.from >= end || position < word.begin) break;
            float from = text.getPrimaryHorizontal(word.from), to = after(text, l, word.to);
            if (position >= word.end) { x = to; continue; }
            x = from + (to - from) * (position - word.begin) / Math.max(1, word.end - word.begin);
            break;
        }
        return x;
    }

    private static float after(StaticLayout text, int l, int offset) {
        if (offset < text.getLineVisibleEnd(l)) return text.getPrimaryHorizontal(offset);
        return text.getParagraphDirection(l) == Layout.DIR_RIGHT_TO_LEFT ? text.getLineLeft(l) : text.getLineRight(l);
    }

    /** Three dots that fill up during an instrumental part. */
    private void drawDots(Canvas canvas, Row row, float top, long position) {
        if (row.focus <= 0) return;
        float progress = (position - row.line.begin) / (float) Math.max(1, row.line.end - row.line.begin);
        float pulse = 1 + .1f * (float) Math.sin(position / 480.0), radius = 11 * unit * pulse * row.focus;
        for (int d = 0; d < 3; d++) {
            float filled = Math.max(0, Math.min(1, progress * 3 - d));
            shape.setAlpha(Math.round(255 * row.focus * edge(top + row.height / 2) * (.3f + .7f * filled)));
            canvas.drawCircle((14 + 36 * d) * unit, top + row.height / 2, radius, shape);
        }
    }

    /** Fades rows out near the top and bottom of the lyrics. */
    private float edge(float y) {
        float soft = getHeight() * .16f;
        return Math.max(0, Math.min(1, Math.min(y, getHeight() - y) / soft));
    }

    // ---- touch -------------------------------------------------------------------------------------

    /** Tapping a line jumps to it, as on the phone. */
    void tap(float y) {
        if (lyrics == null || !lyrics.synced) return;
        long now = SystemClock.uptimeMillis();
        float reach = 17 * unit;
        for (int i = 0; i < rows.length; i++) {
            float top = anchor + rows[i].y - offset(i, now);
            if (y < top - reach || y > top + rows[i].height + reach) continue;
            player.seek(rows[i].line.begin);
            invalidate();
            return;
        }
    }
}
