package app.danielthemaniel.patches.applemusic.extension;

import android.app.Presentation;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.drawable.ColorDrawable;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.view.Surface;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import com.apple.android.music.player.LyricsBackgroundLayerView;

/**
 * The car's surface as an ordinary Android window: Apple Music's own animated lyrics background, the
 * lyrics or the library on the left and the player on the right.
 */
final class CarScreen {
    private final Context context;
    private final NowPlaying player;
    private final Library library;
    private final Runnable askSearch;
    private Surface surface;
    private int width, height, dpi;
    private VirtualDisplay display;
    private Presentation window;
    private FrameLayout root;
    private LyricsBackgroundLayerView background;
    private LyricsView lyrics;
    private PlayerView controls;
    private BrowserView browser;
    private LibraryButton libraryButton;
    private int ticks;
    private Rect visibleArea, stableArea;
    private boolean visible = true;

    /** [askSearch] opens the car's keyboard. */
    CarScreen(Context context, NowPlaying player, Library library, Runnable askSearch) {
        this.context = context; this.player = player; this.library = library; this.askSearch = askSearch;
    }

    void surface(Surface value, int w, int h, int density) {
        CarLog.i("surface " + w + "x" + h + "@" + density);
        if (display != null && w == width && h == height && density == dpi) {
            display.setSurface(value);
            if (surface != null && surface != value) surface.release();
            surface = value;
            return;
        }
        destroy();
        surface = value; width = w; height = h; dpi = density;
        display = context.getSystemService(DisplayManager.class).createVirtualDisplay(
                "AppleMusicCarLyrics", w, h, density, value, DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY);
        window = new Presentation(context, display.getDisplay(), android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        Window frame = window.getWindow();
        frame.addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED);
        frame.setBackgroundDrawable(new ColorDrawable(Color.BLACK));

        Context themed = window.getContext();
        root = new FrameLayout(themed);
        try {
            background = new LyricsBackgroundLayerView(themed);
            // It rounds its top corners like the phone's player sheet: push those off the screen.
            int margin = Math.round(48 * density / 160f);
            FrameLayout.LayoutParams layout = new FrameLayout.LayoutParams(w + 2 * margin, h + 2 * margin);
            layout.leftMargin = layout.topMargin = -margin;
            root.addView(background, layout);
        } catch (RuntimeException | LinkageError error) { // the lyrics still work on black
            CarLog.w("Lyrics background unavailable", error);
            background = null;
        }
        lyrics = new LyricsView(themed, player);
        controls = new PlayerView(themed, player, library, () -> { if (browser.showingQueue()) browser.hide(); else show(browser::openQueue); });
        libraryButton = new LibraryButton(themed);
        browser = new BrowserView(themed, library, player, new BrowserView.Host() {
            @Override public void askSearch() { askSearch.run(); }
            @Override public void browserClosed() { panel(false); }
        });
        for (View view : new View[] { lyrics, controls, libraryButton, browser }) root.addView(view, new FrameLayout.LayoutParams(1, 1));
        window.setContentView(root);
        root.setVisibility(visible ? View.VISIBLE : View.INVISIBLE);
        applyAreas();
        window.show();
        artworkChanged();
    }

    void surfaceGone() {
        if (display != null) display.setSurface(null);
        if (surface != null) surface.release();
        surface = null;
    }

    void visible(boolean value) {
        visible = value;
        if (root != null) root.setVisibility(value ? View.VISIBLE : View.INVISIBLE); // stops both animations
    }

    void visibleArea(Rect area) { visibleArea = area; applyAreas(); }
    void stableArea(Rect area) { stableArea = area; applyAreas(); }

    private void applyAreas() {
        if (lyrics == null) return;
        Rect full = new Rect(0, 0, width, height), safe = null;
        for (Rect area : new Rect[] { stableArea, visibleArea }) {
            if (area == null || area.isEmpty()) continue;
            Rect inside = new Rect(area);
            // The stable area can be tiny while the host's buttons are up: then use the next best.
            if (inside.intersect(full) && inside.width() >= width / 2 && inside.height() >= height / 2) { safe = inside; break; }
        }
        arrange(safe == null ? full : safe);
    }

    private void arrange(Rect area) {
        boolean wide = area.width() > area.height() * 1.25f;
        float unit = Math.min(area.height() / 720f, area.width() / (wide ? 1280f : 760f));
        int edge = Math.round(28 * unit), rail = Math.round(84 * unit), gap = Math.round(44 * unit);
        int left = area.left + edge, top = area.top + edge, right = area.right - edge, bottom = area.bottom - edge;
        place(libraryButton, left, top, left + rail, top + rail);
        if (wide) {
            int column = Math.round(Math.max(400 * unit, Math.min(440 * unit, area.width() * .24f)));
            int split = right - column - gap;
            place(controls, right - column, top, right, bottom);
            place(browser, left, top, split, bottom);
            place(lyrics, left + rail + Math.round(36 * unit), area.top, split, area.bottom);
            lyrics.setMetrics(unit, .34f);
        } else {
            int split = bottom - Math.round(400 * unit);
            place(controls, left, split, right, bottom);
            place(browser, left, top, right, split - gap / 2);
            place(lyrics, left + Math.round(8 * unit), top + rail + Math.round(16 * unit), right, split - gap / 2);
            lyrics.setMetrics(unit, .22f);
        }
        controls.setUnit(unit);
        browser.setUnit(unit);
    }

    private static void place(View view, int left, int top, int right, int bottom) {
        FrameLayout.LayoutParams at = new FrameLayout.LayoutParams(Math.max(1, right - left), Math.max(1, bottom - top));
        at.leftMargin = left;
        at.topMargin = top;
        view.setLayoutParams(at);
    }

    // ---- library panel -----------------------------------------------------------------------------

    private void show(Runnable open) {
        boolean sliding = !browser.showing();
        open.run();
        panel(true);
        if (!sliding) return;
        browser.setAlpha(0);
        browser.setTranslationX(-browser.getWidth() * .06f);
        browser.animate().alpha(1).translationX(0).setDuration(220).start();
    }

    private void panel(boolean open) {
        lyrics.setVisibility(open ? View.INVISIBLE : View.VISIBLE);
        libraryButton.setVisibility(open ? View.INVISIBLE : View.VISIBLE);
        controls.setQueueOpen(open && browser.showingQueue());
        lyrics.changed();
    }

    void showSearch(String text) { if (browser != null) show(() -> browser.openSearch(text)); }

    /** The car's back button. */
    void back() { if (browser != null) browser.goBack(); }

    // ---- updates -----------------------------------------------------------------------------------

    void changed() {
        if (lyrics == null) return;
        lyrics.changed();
        controls.changed();
    }

    void songChanged() {
        changed();
        if (browser != null) browser.songChanged();
    }

    /** Ten times a second: the time, and buttons changed from the phone or the steering wheel. */
    void tick() { if (controls != null && visible && ++ticks % 4 == 0) controls.invalidate(); }

    void artworkChanged() {
        if (lyrics == null) return;
        Bitmap artwork = player.artwork();
        if (artwork != null && background != null) background.setArtwork(artwork);
        changed();
    }

    // ---- touch -------------------------------------------------------------------------------------

    void tap(float x, float y) {
        if (root == null) return;
        if (inside(controls, x, y, 0)) controls.tap(x - controls.getLeft(), y - controls.getTop());
        else if (browser.showing()) { if (inside(browser, x, y, 0)) browser.tap(x - browser.getLeft(), y - browser.getTop()); }
        else if (inside(libraryButton, x, y, libraryButton.getWidth() / 3)) show(browser::openHome);
        else if (inside(lyrics, x, y, 0)) lyrics.tap(y - lyrics.getTop());
    }

    private static boolean inside(View view, float x, float y, int reach) {
        return x >= view.getLeft() - reach && x < view.getRight() + reach && y >= view.getTop() - reach && y < view.getBottom() + reach;
    }

    void scroll(float distance) { if (browser != null && browser.showing()) browser.scroll(distance); }

    private static final class LibraryButton extends View {
        private final Style style;
        private final Paint shape = new Paint(Paint.ANTI_ALIAS_FLAG);
        LibraryButton(Context context) { super(context); style = new Style(context); shape.setColor(0x2effffff); }
        @Override protected void onDraw(Canvas canvas) {
            float x = getWidth() / 2f, y = getHeight() / 2f;
            canvas.drawCircle(x, y, x, shape);
            style.icon(canvas, "nav_auto_library", x, y, x * 1.3f, 0xff);
        }
    }

    private void destroy() {
        if (browser != null) browser.close();
        if (window != null) window.dismiss();
        if (display != null) display.release();
        if (surface != null) surface.release();
        window = null; display = null; surface = null; root = null; background = null; lyrics = null;
        controls = null; browser = null; libraryButton = null;
    }

    void close() { destroy(); }
}
