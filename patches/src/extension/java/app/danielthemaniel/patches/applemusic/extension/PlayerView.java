package app.danielthemaniel.patches.applemusic.extension;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.SystemClock;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.View;
import java.util.ArrayList;
import java.util.List;

/** Cover, song, progress and every playback control. Stays on screen whatever is open beside it. */
final class PlayerView extends View {
    private static final long PRESS_MS = 180;

    private static final class Button {
        final RectF area = new RectF(); // what can be tapped
        final Runnable action;
        final float size;
        String icon;
        int alpha = 0xff;
        boolean enabled = true;
        Button(float x, float y, float w, float h, float size, Runnable action) {
            area.set(x - w / 2, y - h / 2, x + w / 2, y + h / 2);
            this.size = size;
            this.action = action;
        }
    }

    private final NowPlaying player;
    private final Library library;
    private final Runnable openQueue;
    private final Style style;
    private final TextPaint titlePaint, artistPaint, timePaint;
    private final Paint shape = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final List<Button> buttons = new ArrayList<>();
    private final RectF cover = new RectF(), bar = new RectF();
    private Button favorite, add, previous, play, next, shuffle, repeat, autoplay, sing, queue;
    private Button pressed;
    private long pressedAt;
    private boolean dirty = true, queueOpen;
    private float unit = 1, textX, titleY;
    private StaticLayout title, artist;

    PlayerView(Context context, NowPlaying player, Library library, Runnable openQueue) {
        super(context);
        this.player = player;
        this.library = library;
        this.openQueue = openQueue;
        style = new Style(context);
        titlePaint = Style.text(Style.bold(context));
        artistPaint = Style.text(Style.medium(context));
        timePaint = Style.text(Style.medium(context));
    }

    void setUnit(float value) { unit = value; changed(); }
    void setQueueOpen(boolean open) { queueOpen = open; invalidate(); }
    void changed() { dirty = true; invalidate(); }
    @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) { dirty = true; }

    // ---- layout ------------------------------------------------------------------------------------

    private void layout() {
        dirty = false;
        buttons.clear();
        float w = getWidth(), h = getHeight();
        titlePaint.setTextSize(33 * unit);
        artistPaint.setTextSize(27 * unit);
        timePaint.setTextSize(20 * unit);
        boolean column = h > w;
        float small = 56 * unit; // favourite and add, beside the title

        // From the bottom up: modes, transport, progress. What is left goes to the cover and the title.
        float modes = h - 36 * unit, transport = modes - 98 * unit, progress = transport - 100 * unit;
        float slot = w / 5;
        shuffle = add(slot * .5f, modes, slot, 76 * unit, 52 * unit, player::toggleShuffle);
        repeat = add(slot * 1.5f, modes, slot, 76 * unit, 52 * unit, player::nextRepeat);
        autoplay = add(slot * 2.5f, modes, slot, 76 * unit, 52 * unit, () -> library.setAutoplay(!player.autoplay()));
        sing = add(slot * 3.5f, modes, slot, 76 * unit, 72 * unit, player::toggleSing);
        queue = add(slot * 4.5f, modes, slot, 76 * unit, 52 * unit, openQueue);
        previous = add(w * .19f, transport, w * .3f, 104 * unit, 70 * unit, player::previous);
        play = add(w * .5f, transport, w * .32f, 104 * unit, 82 * unit, player::playPause);
        next = add(w * .81f, transport, w * .3f, 104 * unit, 70 * unit, player::next);
        bar.set(0, progress, w, progress + 7 * unit);

        float titles = 82 * unit;
        NowPlaying.Track track = player.track();
        String titleText = track == null ? "" : track.title, artistText = track == null ? "" : track.artist;
        if (column) {
            float size = Math.max(0, Math.min(w, progress - titles - 42 * unit));
            cover.set((w - size) / 2, 0, (w + size) / 2, size);
            textX = 0;
            titleY = cover.bottom + 20 * unit;
        } else {
            float size = Math.max(0, progress - 24 * unit);
            cover.set(0, 0, size, size);
            textX = size + 22 * unit;
            titleY = (size - titles) / 2;
        }
        float textWidth = w - textX - 2 * small - 10 * unit;
        title = line(titleText, titlePaint, textWidth);
        artist = line(artistText, artistPaint, textWidth);
        float middle = titleY + titles / 2 - 2 * unit;
        favorite = add(w - small * 1.5f - 2 * unit, middle, small, small * 1.3f, 46 * unit, library::toggleFavorite);
        add = add(w - small * .5f, middle, small, small * 1.3f, 30 * unit, library::addToLibrary);
    }

    private Button add(float x, float y, float w, float h, float size, Runnable action) {
        Button button = new Button(x, y, w, h, size, action);
        buttons.add(button);
        return button;
    }

    private static StaticLayout line(String text, TextPaint paint, float width) {
        return StaticLayout.Builder.obtain(text, 0, text.length(), paint, Math.max(1, Math.round(width)))
                .setIncludePad(false).setMaxLines(1).setEllipsize(TextUtils.TruncateAt.END).build();
    }

    // ---- drawing -----------------------------------------------------------------------------------

    private void refresh() {
        boolean song = player.track() != null;
        set(previous, "ic_nowplaying_mp_rewind", song, 0xff);
        set(play, player.playing() ? "ic_nowplaying_mp_pause" : "ic_nowplaying_mp_play", song, 0xff);
        set(next, "ic_nowplaying_mp_fforward", song, 0xff);
        boolean shuffled = player.shuffled();
        set(shuffle, shuffled ? "ic_nowplaying_shuffleon" : "ic_nowplaying_shuffle", player.canShuffle(), shuffled ? 0xff : 0xb0);
        int mode = player.repeat();
        set(repeat, mode == NowPlaying.REPEAT_ONE ? "ic_nowplaying_repeatoneon" : mode == NowPlaying.REPEAT_ALL ? "ic_nowplaying_repeaton" : "ic_nowplaying_repeat",
                player.canRepeat(), mode == NowPlaying.REPEAT_OFF ? 0xb0 : 0xff);
        boolean endless = player.autoplay();
        set(autoplay, endless ? "ic_nowplaying_autoplay_on" : "ic_nowplaying_autoplay", player.canAutoplay(), endless ? 0xff : 0xb0);
        boolean singing = player.singing();
        set(sing, "ic_nowplaying_vocal", player.canSing(), singing ? 0xff : 0xb0);
        set(queue, queueOpen ? "ic_nowplaying_queueon" : "ic_nowplaying_queue", song, queueOpen ? 0xff : 0xb0);
        boolean liked = library.favorite();
        set(favorite, liked ? "ic_nowplaying_favorited" : "ic_nowplaying_favorite", song && library.canFavorite(), 0xff);
        boolean mine = library.inLibrary();
        set(add, mine ? "ic_checkmark" : "ic_navbar_add", song && library.canFavorite(), mine ? 0x80 : 0xff);
        if (mine) add.enabled = false;
    }

    private static void set(Button button, String icon, boolean enabled, int alpha) {
        button.icon = icon;
        button.enabled = enabled;
        button.alpha = enabled ? alpha : 0x46;
    }

    @Override protected void onDraw(Canvas canvas) {
        if (getWidth() == 0 || getHeight() == 0) return;
        if (dirty) layout();
        refresh();
        Bitmap artwork = player.track() == null ? null : player.artwork();
        if (artwork != null) style.picture(canvas, artwork, cover, 14 * unit);
        else {
            shape.setColor(0x24ffffff);
            canvas.drawRoundRect(cover, 14 * unit, 14 * unit, shape);
            style.icon(canvas, "ic_library_link_icon_songs", cover.centerX(), cover.centerY(), cover.width() * .5f, 0x60);
        }
        canvas.save();
        canvas.translate(textX, titleY);
        title.draw(canvas);
        canvas.translate(0, title.getHeight() + 2 * unit);
        artistPaint.setAlpha(0xa6);
        artist.draw(canvas);
        canvas.restore();

        long duration = player.duration(), position = Math.max(0, Math.min(duration, player.position()));
        float round = bar.height() / 2;
        shape.setColor(0x40ffffff);
        canvas.drawRoundRect(bar, round, round, shape);
        if (duration > 0) {
            shape.setColor(0xd9ffffff);
            canvas.drawRoundRect(bar.left, bar.top, bar.left + Math.max(bar.height(), bar.width() * position / duration), bar.bottom, round, round, shape);
            timePaint.setAlpha(0x99);
            float base = bar.bottom + 27 * unit;
            timePaint.setTextAlign(Paint.Align.LEFT);
            canvas.drawText(time(position), bar.left, base, timePaint);
            timePaint.setTextAlign(Paint.Align.RIGHT);
            canvas.drawText("-" + time(duration - position), bar.right, base, timePaint);
        }

        boolean flash = pressed != null && SystemClock.uptimeMillis() - pressedAt < PRESS_MS;
        for (Button button : buttons) {
            float x = button.area.centerX(), y = button.area.centerY();
            if (flash && button == pressed) {
                shape.setColor(0x33ffffff);
                canvas.drawCircle(x, y, Math.min(button.area.width(), button.area.height()) * .5f, shape);
            }
            if (button == sing && player.singing() && button.enabled) { // the app has no separate "on" icon for this one
                shape.setColor(0x47ffffff);
                canvas.drawRoundRect(x - 26 * unit, y - 26 * unit, x + 26 * unit, y + 26 * unit, 12 * unit, 12 * unit, shape);
            }
            style.icon(canvas, button.icon, x, y, button.size, button.alpha);
        }
        if (flash) postInvalidateDelayed(PRESS_MS);
    }

    private static String time(long ms) {
        long seconds = Math.max(0, ms / 1000);
        return seconds / 60 + (seconds % 60 < 10 ? ":0" : ":") + seconds % 60;
    }

    // ---- touch -------------------------------------------------------------------------------------

    void tap(float x, float y) {
        if (dirty) return;
        for (Button button : buttons) {
            if (!button.area.contains(x, y)) continue;
            if (!button.enabled) return;
            pressed = button;
            pressedAt = SystemClock.uptimeMillis();
            button.action.run();
            invalidate();
            return;
        }
        long duration = player.duration();
        if (duration > 0 && y > bar.top - 26 * unit && y < bar.bottom + 30 * unit) {
            player.seek((long) (duration * Math.max(0, Math.min(1, x / bar.width()))));
            invalidate();
        }
    }
}
