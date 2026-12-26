package app.danielthemaniel.patches.applemusic.extension;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.SystemClock;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.View;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/** The library, over the lyrics: a dark glass panel so the animated background still shows through. */
final class BrowserView extends View {
    interface Host {
        /** Opens the car's own keyboard. */
        void askSearch();
        void browserClosed();
    }

    private static final int PRESS_MS = 180;
    private static final String CHEVRON = "sf_chevron_backward_monochrome_medium_medium"; // points left

    private static final class Page {
        final String title;
        final boolean home, queue;
        List<Library.Item> items; // null while loading
        boolean failed;
        Runnable load;
        float scroll, shownScroll;
        Page(String title, boolean home, boolean queue) { this.title = title; this.home = home; this.queue = queue; }
    }

    private final Library library;
    private final NowPlaying player;
    private final Host host;
    private final Style style;
    private final Images images, covers; // rows, pins
    private final TextPaint headingPaint, titlePaint, subtitlePaint, sectionPaint, pinPaint;
    private final Paint shape = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Deque<Page> pages = new ArrayDeque<>();
    private final RectF back = new RectF(), up = new RectF(), down = new RectF(), search = new RectF(), list = new RectF(), art = new RectF();
    private float unit = 1;
    private int pressedRow = -1, pressedPin = -1;
    private final RectF tile = new RectF();
    private long pressedAt, frameAt;

    BrowserView(Context context, Library library, NowPlaying player, Host host) {
        super(context);
        this.library = library;
        this.player = player;
        this.host = host;
        style = new Style(context);
        images = new Images(context, 160, this::invalidate);
        covers = new Images(context, 300, this::invalidate);
        library.pins.coverFound = this::invalidate;
        headingPaint = Style.text(Style.bold(context));
        titlePaint = Style.text(Style.medium(context));
        subtitlePaint = Style.text(Style.medium(context));
        sectionPaint = Style.text(Style.bold(context));
        pinPaint = Style.text(Style.medium(context));
        setVisibility(GONE);
    }

    void setUnit(float value) {
        unit = value;
        headingPaint.setTextSize(44 * unit);
        titlePaint.setTextSize(32 * unit);
        subtitlePaint.setTextSize(25 * unit);
        sectionPaint.setTextSize(30 * unit);
        pinPaint.setTextSize(27 * unit);
        invalidate();
    }

    void close() { images.close(); covers.close(); }

    // ---- pages -------------------------------------------------------------------------------------

    boolean showing() { return !pages.isEmpty(); }
    boolean showingQueue() { return showing() && pages.peek().queue; }

    void openHome() {
        pages.clear();
        Page page = new Page("Library", true, false);
        page.load = () -> library.loadHome(items -> loaded(page, items));
        push(page);
    }

    void openQueue() {
        pages.clear();
        Page page = new Page("Playing Next", false, true);
        page.load = () -> loaded(page, queued());
        push(page);
    }

    private List<Library.Item> queued() {
        List<Library.Item> items = new ArrayList<>();
        for (NowPlaying.Track track : player.upNext()) items.add(Library.Item.queued(track, track.item.getArtworkUrl(160, 160)));
        return items;
    }

    void openSearch(String text) {
        if (!showing()) openHome();
        while (pages.size() > 1) pages.pop();
        Page page = new Page("\u201c" + text + "\u201d", false, false);
        page.load = () -> library.search(text, items -> loaded(page, items));
        push(page);
    }

    private void open(Library.Item item) {
        Page page = new Page(item.title, false, false);
        page.load = () -> library.load(item.id, items -> loaded(page, items));
        push(page);
    }

    private void push(Page page) {
        pages.push(page);
        pressedRow = -1;
        setVisibility(VISIBLE);
        invalidate();
        page.load.run();
    }

    private void loaded(Page page, List<Library.Item> items) {
        page.items = items == null ? new ArrayList<>() : items;
        page.failed = items == null;
        invalidate();
    }

    /** One page back, or closed. False when nothing was open. */
    boolean goBack() {
        if (!showing()) return false;
        pages.pop();
        pressedRow = -1;
        if (!showing()) hide(); else invalidate();
        return true;
    }

    void hide() {
        pages.clear();
        setVisibility(GONE);
        host.browserClosed();
    }

    /** The song changed: the queue moved on. */
    void songChanged() {
        Page page = pages.peek();
        if (page != null && page.queue) page.load.run();
    }

    // ---- drawing -----------------------------------------------------------------------------------

    private float rowHeight(Library.Item item) {
        if (item.pins != null) return (item.pins.size() + pinColumns() - 1) / pinColumns() * pinHeight() + 6 * unit;
        return (item.header ? 66 : 92) * unit;
    }

    // Pins: up to six covers side by side, or two rows of three where there is less room.
    private int pinColumns() { return getWidth() >= 1000 * unit ? 6 : 3; }
    private float pinSize() { return Math.min(178 * unit, (list.width() - (pinColumns() - 1) * 22 * unit) / pinColumns()); }
    private float pinHeight() { return pinSize() + 62 * unit; }
    /** From one cover's left edge to the next: the last one ends at the right edge of the list. */
    private float pinStep() { return (list.width() - pinSize()) / (pinColumns() - 1); }

    private float contentHeight(Page page) {
        float height = 0;
        if (page.items != null) for (Library.Item item : page.items) height += rowHeight(item);
        return height;
    }

    private void layout(Page page) {
        float w = getWidth(), h = getHeight(), pad = 22 * unit, size = 72 * unit;
        back.set(pad, pad, pad + size, pad + size);
        down.set(w - pad - size, pad, w - pad, pad + size);
        up.set(down.left - 12 * unit - size, pad, down.left - 12 * unit, pad + size);
        float top = back.bottom + 14 * unit;
        if (page.home) {
            search.set(pad, top, w - pad, top + 74 * unit);
            top = search.bottom + 10 * unit;
        } else search.setEmpty();
        list.set(pad, top, w - pad, h);
        page.scroll = Math.max(0, Math.min(page.scroll, contentHeight(page) + pad - list.height()));
    }

    @Override protected void onDraw(Canvas canvas) {
        Page page = pages.peek();
        if (page == null || getWidth() == 0) return;
        layout(page);
        long now = SystemClock.uptimeMillis();
        float elapsed = Math.min(64, now - frameAt);
        frameAt = now;
        float left = page.scroll - page.shownScroll;
        page.shownScroll = Math.abs(left) < 1 ? page.scroll : page.shownScroll + left * Math.min(1, elapsed / 90);

        shape.setColor(0x59000000);
        canvas.drawRoundRect(0, 0, getWidth(), getHeight(), 30 * unit, 30 * unit, shape);
        round(canvas, back, pages.size() > 1 ? CHEVRON : "sf_xmark_monochrome_medium_medium", 0, 0xff);
        boolean scrolls = contentHeight(page) > list.height();
        if (scrolls) {
            round(canvas, up, CHEVRON, 90, page.scroll > 0 ? 0xff : 0x50);
            round(canvas, down, CHEVRON, -90, page.scroll < contentHeight(page) + 22 * unit - list.height() - 1 ? 0xff : 0x50);
        }
        float heading = back.right + 22 * unit, room = (scrolls ? up.left : getWidth()) - 20 * unit - heading;
        text(canvas, page.title, headingPaint, 0xff, heading, back.centerY(), room);

        if (page.home) {
            shape.setColor(0x2effffff);
            canvas.drawRoundRect(search, 20 * unit, 20 * unit, shape);
            style.icon(canvas, "ic_search_magnifyingglass", search.left + 40 * unit, search.centerY(), 34 * unit, 0xc0);
            text(canvas, "Songs, albums and playlists", titlePaint, 0xa6, search.left + 76 * unit, search.centerY(), search.width() - 100 * unit);
        }

        if (page.items == null) note(canvas, "Loading\u2026");
        else if (page.failed) note(canvas, "Couldn\u2019t load this. Tap to try again.");
        else if (page.items.isEmpty()) note(canvas, page.queue ? "Nothing is up next" : page.home ? "Sign in to Apple Music on your phone" : "Nothing here");
        else rows(canvas, page, now);

        if (page.shownScroll != page.scroll) postInvalidateOnAnimation();
    }

    private void rows(Canvas canvas, Page page, long now) {
        canvas.save();
        canvas.clipRect(0, list.top, getWidth(), list.bottom);
        float y = list.top - page.shownScroll;
        for (int i = 0; i < page.items.size() && y < list.bottom; i++) {
            Library.Item item = page.items.get(i);
            float height = rowHeight(item);
            if (y + height > list.top) row(canvas, item, i, y, height, now);
            y += height;
        }
        canvas.restore();
    }

    private void row(Canvas canvas, Library.Item item, int index, float y, float height, long now) {
        float x = list.left, middle = y + height / 2;
        if (item.pins != null) { pins(canvas, item.pins, y, now); return; }
        if (item.header) { text(canvas, item.title, sectionPaint, 0xff, x + 4 * unit, middle + 6 * unit, list.width()); return; }
        if (index == pressedRow && now - pressedAt < PRESS_MS) {
            shape.setColor(0x26ffffff);
            canvas.drawRoundRect(x - 8 * unit, y + 2 * unit, list.right + 8 * unit, y + height - 2 * unit, 16 * unit, 16 * unit, shape);
            postInvalidateDelayed(PRESS_MS);
        }
        art.set(x, middle - 36 * unit, x + 72 * unit, middle + 36 * unit);
        String icon = icon(item);
        Bitmap picture = item.art == null || icon != null ? null : images.get(item.art);
        if (picture != null) style.picture(canvas, picture, art, 9 * unit);
        else {
            shape.setColor(0x24ffffff);
            canvas.drawRoundRect(art, 9 * unit, 9 * unit, shape);
            style.icon(canvas, icon != null ? icon : "ic_library_link_icon_songs", art.centerX(), art.centerY(), 54 * unit, icon != null ? 0xff : 0x70);
        }
        float textX = art.right + 22 * unit, room = list.right - textX - (item.open ? 50 * unit : 10 * unit);
        if (item.subtitle.isEmpty()) text(canvas, item.title, titlePaint, 0xff, textX, middle, room);
        else {
            text(canvas, item.title, titlePaint, 0xff, textX, middle - 17 * unit, room);
            text(canvas, item.subtitle, subtitlePaint, 0x99, textX, middle + 21 * unit, room);
        }
        if (item.open) style.icon(canvas, "ic_chevron_bold", list.right - 18 * unit, middle, 26 * unit, 0xb0);
        shape.setColor(0x1fffffff);
        canvas.drawRect(textX, y + height - 1, list.right, y + height, shape);
    }

    /** As in the phone app: the cover, round for artists, and the title with a play or shuffle icon before it. */
    private void pins(Canvas canvas, List<Pins.Pin> pins, float top, long now) {
        float size = pinSize(), step = pinStep();
        boolean flash = now - pressedAt < PRESS_MS;
        for (int i = 0; i < pins.size(); i++) {
            Pins.Pin pin = pins.get(i);
            float x = list.left + i % pinColumns() * step, y = top + i / pinColumns() * pinHeight() + 4 * unit;
            tile.set(x, y, x + size, y + size);
            float corner = pin.artist ? size / 2 : 12 * unit;
            Bitmap picture = pin.art == null ? null : covers.get(pin.art);
            if (picture != null) style.picture(canvas, picture, tile, corner);
            else {
                shape.setColor(0x24ffffff);
                canvas.drawRoundRect(tile, corner, corner, shape);
                style.icon(canvas, pin.artist ? "ic_library_link_icon_artists" : "ic_library_link_icon_songs", tile.centerX(), tile.centerY(), size * .5f, 0x70);
            }
            if (flash && i == pressedPin) {
                shape.setColor(0x4dffffff);
                canvas.drawRoundRect(tile, corner, corner, shape);
                postInvalidateDelayed(PRESS_MS);
            }
            String icon = pin.icon();
            float glyph = icon == null ? 0 : 32 * unit, room = Math.min(size + 38 * unit, step - 14 * unit) - glyph, middle = tile.bottom + 27 * unit;
            CharSequence title = TextUtils.ellipsize(pin.title, pinPaint, Math.max(0, room), TextUtils.TruncateAt.END);
            float start = tile.centerX() - (glyph + pinPaint.measureText(title, 0, title.length())) / 2;
            if (icon != null) style.icon(canvas, icon, start + 12 * unit, middle, 25 * unit, 0xd9);
            text(canvas, title.toString(), pinPaint, 0xff, start + glyph, middle, size);
        }
    }

    private void tapPin(List<Pins.Pin> pins, float x, float y) {
        int column = (int) ((x - list.left) / pinStep()), index = (int) (y / pinHeight()) * pinColumns() + column;
        if (x < list.left || column >= pinColumns() || index >= pins.size()) return;
        if (x - list.left - column * pinStep() > pinSize()) return; // the gap between two covers
        Pins.Pin pin = pins.get(index);
        pressedPin = index;
        pressedAt = SystemClock.uptimeMillis();
        invalidate();
        if (pin.opens) open(Library.Item.page(pin));
        else { library.play(pin); hide(); }
    }

    /** The phone app's icons for the library's sections. */
    private static String icon(Library.Item item) {
        if (item.store || item.queueId >= 0 || !item.id.startsWith(Library.ROOT)) return null;
        switch (item.key()) {
            case "playlists": return "ic_library_link_icon_playlists";
            case "artists": return "ic_library_link_icon_artists";
            case "albums": return "ic_library_link_icon_album";
            case "songs": return item.open ? "ic_library_link_icon_songs" : "ic_nowplaying_shuffle";
            case "recently_added": return "ic_library_link_icon_recentlyadded";
            case "offline_content": return "ic_library_link_icon_downloads";
            case "home": return "ic_library_link_icon_madeforyou";
            case "radio": return "nav_auto_radio";
            case "downloaded_music": return "ic_nowplaying_shuffle";
            default: return null;
        }
    }

    private void round(Canvas canvas, RectF at, String icon, float turn, int alpha) {
        shape.setColor(0x2effffff);
        canvas.drawCircle(at.centerX(), at.centerY(), at.width() / 2, shape);
        canvas.save();
        canvas.rotate(turn, at.centerX(), at.centerY());
        style.icon(canvas, icon, at.centerX(), at.centerY(), 46 * unit, alpha);
        canvas.restore();
    }

    private static void text(Canvas canvas, String text, TextPaint paint, int alpha, float x, float middle, float room) {
        paint.setAlpha(alpha);
        CharSequence shown = TextUtils.ellipsize(text, paint, Math.max(0, room), TextUtils.TruncateAt.END);
        canvas.drawText(shown, 0, shown.length(), x, middle - (paint.ascent() + paint.descent()) / 2, paint);
    }

    private void note(Canvas canvas, String text) {
        text(canvas, text, titlePaint, 0x99, list.left + 6 * unit, list.top + 60 * unit, list.width());
    }

    // ---- touch -------------------------------------------------------------------------------------

    void scroll(float distance) {
        Page page = pages.peek();
        if (page == null) return;
        page.scroll += distance;
        invalidate(); // layout() keeps it within bounds
    }

    void tap(float x, float y) {
        Page page = pages.peek();
        if (page == null) return;
        float reach = 8 * unit;
        if (back.left - reach <= x && x <= back.right + reach && y <= back.bottom + reach) { goBack(); return; }
        if (contentHeight(page) > list.height() && y <= up.bottom + reach) {
            if (up.left - reach / 2 <= x && x < up.right + reach / 2) { scroll(-list.height() * .8f); return; }
            if (down.left - reach / 2 <= x) { scroll(list.height() * .8f); return; }
        }
        if (search.contains(x, y)) { host.askSearch(); return; }
        if (y < list.top) return;
        if (page.failed) { page.failed = false; page.items = null; invalidate(); page.load.run(); return; }
        if (page.items == null) return;
        float at = list.top - page.shownScroll;
        for (int i = 0; i < page.items.size(); i++) {
            Library.Item item = page.items.get(i);
            float height = rowHeight(item);
            if (y >= at && y < at + height) {
                if (item.header) return;
                pressedPin = -1;
                if (item.pins != null) { pressedRow = -1; tapPin(item.pins, x, y - at); return; }
                pressedRow = i;
                pressedAt = SystemClock.uptimeMillis();
                invalidate();
                if (item.open) open(item);
                else { library.play(item); hide(); }
                return;
            }
            at += height;
        }
    }
}
