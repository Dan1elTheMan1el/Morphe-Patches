package app.danielthemaniel.patches.applemusic.extension;

import android.content.ComponentName;
import android.content.Context;
import android.media.MediaDescription;
import android.media.MediaMetadata;
import android.media.Rating;
import android.media.browse.MediaBrowser;
import android.media.session.MediaController;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import com.apple.android.music.mediaapi.models.MediaEntity;
import com.apple.android.music.mediaapi.models.internals.Attributes;
import com.apple.android.music.mediaapi.models.internals.SearchResultsResponse;
import com.apple.android.music.mediaapi.repository.MediaApiSearchResultsResponse;
import com.apple.android.music.mediaapi.repository.MediaApiSearchSession;
import com.apple.android.music.player.viewmodel.PlayerLyricsViewModel;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The user's library, playlists, radio and Apple Music search.
 *
 * Browsing uses the tree Apple Music already serves to Android Auto, through Android's own MediaBrowser.
 * The app trusts requests from its own process, so nothing is unlocked: the tree still depends on the
 * account and subscription. Search goes through the search session of the phone app's search screen.
 */
public final class Library {
    /** Root of the tree Apple Music builds for Android Auto. */
    static final String ROOT = "__AUTO_ROOT__";
    private static final String PLAYER_SERVICE = "com.apple.android.music.player.MediaPlaybackService";
    private static final String ACTION = "com.apple.android.music.playback.action.";
    private static final String FAVORITE = ACTION + "FAVORITE", ADD = ACTION + "ADD_TO_LIBRARY";
    private static final String AUTOPLAY = ACTION + "ACTION_ENABLE_CONTINUOUS_PLAYBACK";
    private static final String LIKE_STATE = "com.apple.android.music.playback.metadata.LIKE_STATE";
    private static final String LIBRARY_STATE = "com.apple.android.music.playback.metadata.IN_LIBRARY";
    private static final long PINS_WAIT_MS = 3000;
    private static final long LOAD_TIMEOUT_MS = 20000, OPTIMISTIC_MS = 4000;

    static final class Item {
        final String id, title, subtitle, art;
        final boolean open;         // opens a list; otherwise it plays
        final boolean store;        // id is a catalogue number, not an entry of the tree
        final long queueId;         // for "up next", else -1
        final boolean header;
        final List<Pins.Pin> pins;  // the row of pins, else null
        private Item(String id, String title, String subtitle, String art, boolean open, boolean store, long queueId, boolean header) {
            this(id, title, subtitle, art, open, store, queueId, header, null);
        }
        private Item(String id, String title, String subtitle, String art, boolean open, boolean store, long queueId, boolean header, List<Pins.Pin> pins) {
            this.id = id; this.title = title == null ? "" : title; this.subtitle = subtitle == null ? "" : subtitle;
            this.art = art; this.open = open; this.store = store; this.queueId = queueId; this.header = header;
            this.pins = pins;
        }
        static Item header(String title) { return new Item("", title, "", null, false, false, -1, true); }
        static Item pinned(List<Pins.Pin> pins) { return new Item("", "", "", null, false, false, -1, false, pins); }
        static Item page(Pins.Pin pin) { return new Item(pin.page(), pin.title, "", null, true, false, -1, false); }
        static Item queued(NowPlaying.Track track, String art) { return new Item(track.id, track.title, track.artist, art, false, false, track.queueId, false); }
        /** Last part of the tree path, such as "playlists". */
        String key() { return id.substring(id.lastIndexOf('/') + 1); }
    }

    /** Gets the items, or null when loading failed. Main thread. */
    interface Result { void done(List<Item> items); }

    private static Library active;

    private final NowPlaying player;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final MediaBrowser browser;
    final Pins pins = new Pins();
    private final List<Runnable> waiting = new ArrayList<>();
    private MediaController controller;
    private MediaMetadata sessionMetadata;
    private boolean connecting, closed;
    private MediaApiSearchSession search;
    private Result searchResult;
    private String wishedId;              // song whose star or plus was just tapped
    private long wishedAt;
    private Boolean wishedFavorite, wishedLibrary;

    private final Context context;

    Library(Context context, NowPlaying player) {
        this.context = context;
        this.player = player;
        active = this;
        browser = new MediaBrowser(context, new ComponentName(context.getPackageName(), PLAYER_SERVICE), new MediaBrowser.ConnectionCallback() {
            @Override public void onConnected() {
                connecting = false;
                controller = new MediaController(Library.this.context, browser.getSessionToken());
                controller.registerCallback(changes, main);
                sessionMetadata = controller.getMetadata();
                CarLog.i("library connected");
                flush();
            }
            @Override public void onConnectionSuspended() { forget(); }
            @Override public void onConnectionFailed() {
                connecting = false;
                CarLog.i("library connection refused");
                flush();
            }
        }, null);
        connect();
    }

    /** Kept up to date by the session: asking it for every frame would copy the cover each time. */
    private final MediaController.Callback changes = new MediaController.Callback() {
        @Override public void onMetadataChanged(MediaMetadata metadata) { sessionMetadata = metadata; }
        @Override public void onSessionDestroyed() { forget(); }
    };

    private void forget() {
        if (controller != null) controller.unregisterCallback(changes);
        controller = null;
        sessionMetadata = null;
    }

    private void connect() {
        if (closed || connecting || browser.isConnected()) return;
        connecting = true;
        try { browser.connect(); }
        catch (IllegalStateException busy) { connecting = false; CarLog.w("Library connection failed", busy); }
    }

    private void flush() {
        List<Runnable> now = new ArrayList<>(waiting);
        waiting.clear();
        for (Runnable task : now) task.run();
    }

    void close() {
        closed = true;
        if (active == this) active = null;
        main.removeCallbacksAndMessages(null);
        waiting.clear();
        pins.close();
        forget();
        try { browser.disconnect(); } catch (IllegalStateException ignored) {}
    }

    // ---- browsing ----------------------------------------------------------------------------------

    void load(String id, Result result) {
        if (!browser.isConnected()) {
            connect();
            if (connecting) waiting.add(() -> { if (browser.isConnected()) load(id, result); else result.done(null); });
            else main.post(() -> result.done(null));
            return;
        }
        boolean[] answered = { false };
        Runnable[] timeout = { null };
        MediaBrowser.SubscriptionCallback callback = new MediaBrowser.SubscriptionCallback() {
            private void answer(List<Item> items) {
                if (answered[0] || closed) return;
                answered[0] = true;
                main.removeCallbacks(timeout[0]);
                // Once is enough. Unsubscribing inside the callback would upset the browser.
                main.post(() -> { if (browser.isConnected()) browser.unsubscribe(id, this); });
                result.done(items);
            }
            @Override public void onChildrenLoaded(String parent, List<MediaBrowser.MediaItem> children) {
                List<Item> items = new ArrayList<>(children.size());
                for (MediaBrowser.MediaItem child : children) if (child.getMediaId() != null) items.add(item(child));
                CarLog.i("opened " + id + ": " + items.size());
                answer(items);
            }
            @Override public void onError(String parent) { CarLog.i("could not open " + id); answer(null); }
        };
        timeout[0] = () -> callback.onError(id);
        main.postDelayed(timeout[0], LOAD_TIMEOUT_MS);
        browser.subscribe(id, callback);
    }

    private static Item item(MediaBrowser.MediaItem child) {
        MediaDescription about = child.getDescription();
        return new Item(child.getMediaId(), String.valueOf(about.getTitle() == null ? "" : about.getTitle()),
                about.getSubtitle() == null ? "" : about.getSubtitle().toString(),
                about.getIconUri() == null ? null : about.getIconUri().toString(), child.isBrowsable(), false, -1, false);
    }

    /** First page: the pins, the library's sections, then everything else Android Auto gets (Home, Radio). */
    void loadHome(Result result) {
        // Shown together, so that nothing moves under a finger. Late or missing pins don't hold up the rest.
        List<List<Pins.Pin>> pinned = new ArrayList<>();
        List<List<Item>> sections = new ArrayList<>();
        boolean[] shown = { false };
        Runnable show = () -> {
            if (shown[0] || closed || sections.isEmpty()) return;
            shown[0] = true;
            List<Item> items = sections.get(0);
            if (items != null && !pinned.isEmpty() && !pinned.get(0).isEmpty()) items.add(0, Item.pinned(pinned.get(0)));
            result.done(items);
        };
        pins.load(found -> { pinned.add(found); show.run(); });
        loadSections(items -> {
            sections.add(items);
            if (items == null || !pinned.isEmpty()) show.run(); else main.postDelayed(show, PINS_WAIT_MS);
        });
    }

    private void loadSections(Result result) {
        load(ROOT, sections -> {
            if (sections == null) { result.done(null); return; }
            Item library = null;
            List<Item> others = new ArrayList<>();
            for (Item section : sections) if ("library".equals(section.key())) library = section; else others.add(section);
            if (library == null) { result.done(others); return; }
            load(library.id, mine -> {
                List<Item> all = mine == null ? new ArrayList<>() : new ArrayList<>(mine);
                all.addAll(others);
                result.done(all);
            });
        });
    }

    void play(Pins.Pin pin) {
        CarLog.i("play pin type=" + pin.item.getContentType() + " shuffle=" + pin.shuffles);
        player.playPin(pin);
    }

    void play(Item item) {
        CarLog.i("play " + item.id);
        if (item.queueId >= 0) player.skipTo(item.queueId);
        else if (item.store) player.playFromStore(item.id);
        else if (controller != null) controller.getTransportControls().playFromMediaId(item.id, Bundle.EMPTY);
    }

    // ---- favourite, library, autoplay --------------------------------------------------------------

    boolean canFavorite() {
        NowPlaying.Track track = player.track();
        return controller != null && track != null && track.item.getSubscriptionStoreId() != null;
    }

    boolean favorite() {
        if (wished() && wishedFavorite != null) return wishedFavorite;
        MediaMetadata metadata = metadata();
        if (metadata != null && metadata.containsKey(LIKE_STATE)) return metadata.getLong(LIKE_STATE) == 2;
        Rating rating = metadata == null ? null : metadata.getRating(MediaMetadata.METADATA_KEY_USER_RATING);
        if (rating != null && rating.getRatingStyle() == Rating.RATING_HEART && rating.isRated()) return rating.hasHeart();
        NowPlaying.Track track = player.track();
        return track != null && track.item.getLikeState() == 2;
    }

    boolean inLibrary() {
        if (wished() && wishedLibrary != null) return wishedLibrary;
        MediaMetadata metadata = metadata();
        if (metadata != null && metadata.containsKey(LIBRARY_STATE)) return metadata.getLong(LIBRARY_STATE) == 1;
        NowPlaying.Track track = player.track();
        return track != null && track.item.inLibrary();
    }

    void toggleFavorite() {
        boolean now = !favorite();
        wish();
        wishedFavorite = now;
        send(FAVORITE, Bundle.EMPTY);
    }

    void addToLibrary() {
        if (inLibrary()) return;
        wish();
        wishedLibrary = true;
        send(ADD, Bundle.EMPTY);
    }

    void setAutoplay(boolean on) {
        Bundle arguments = new Bundle();
        arguments.putBoolean(AUTOPLAY + "_ARG_ENABLED", on);
        send(AUTOPLAY, arguments);
    }

    private void send(String action, Bundle arguments) {
        if (controller != null) controller.getTransportControls().sendCustomAction(action, arguments);
    }

    /** Shows the new state at once: the app takes a moment to report it. */
    private void wish() {
        NowPlaying.Track track = player.track();
        String id = track == null ? null : track.id;
        if (!wished()) { wishedFavorite = null; wishedLibrary = null; }
        wishedId = id;
        wishedAt = SystemClock.uptimeMillis();
    }

    private boolean wished() {
        NowPlaying.Track track = player.track();
        return track != null && track.id.equals(wishedId) && SystemClock.uptimeMillis() - wishedAt < OPTIMISTIC_MS;
    }

    /** The session's metadata, if it is about the current song. */
    private MediaMetadata metadata() {
        MediaMetadata metadata = sessionMetadata;
        NowPlaying.Track track = player.track();
        if (metadata == null || track == null) return null;
        String title = metadata.getString(MediaMetadata.METADATA_KEY_TITLE);
        return title == null || title.equals(track.title) ? metadata : null;
    }

    // ---- search ------------------------------------------------------------------------------------

    /**
     * Filled in by the patch: Apple Music's own way of making a search session, which needs a coroutine
     * scope whose class name is obfuscated. The view model only lends its scope.
     */
    private static MediaApiSearchSession newSearchSession(PlayerLyricsViewModel owner) { return null; }

    void search(String text, Result result) {
        main.removeCallbacks(searchTimeout);
        searchResult = result;
        try {
            if (search == null) search = newSearchSession(player.viewModel());
            if (search == null) throw new IllegalStateException("No search session");
            Map<String, String> store = new HashMap<>();
            store.put("platform", "android");
            store.put("types", "songs,albums,playlists");
            store.put("limit", "25");
            store.put("with", "serverBubbles");
            store.put("omit[resource]", "autos");
            Map<String, String> social = new HashMap<>();
            social.put("platform", "android");
            social.put("types", "playlists,social-profiles");
            social.put("with", "serverBubbles");
            social.put("omit[resource]", "autos");
            search.searchStoreWithSocial(text, store, social); // answers through searchLoaded()
            main.postDelayed(searchTimeout, LOAD_TIMEOUT_MS);
        } catch (RuntimeException error) {
            CarLog.w("Search failed", error);
            main.post(searchTimeout);
        }
    }

    private final Runnable searchTimeout = () -> answer(null);

    private void answer(List<Item> items) {
        Result result = searchResult;
        searchResult = null;
        main.removeCallbacks(this.searchTimeout);
        if (result != null && !closed) result.done(items);
    }

    /** Hook: start of MediaApiSearchSessionImpl.postSearchCatalogueResults(response). Any thread. */
    public static void searchLoaded(Object session, MediaApiSearchResultsResponse response) {
        try {
            Library library = active;
            if (library == null || library.search != session) return; // the phone's own search screen
            List<Item> items = results(response);
            CarLog.i("search results: " + (items == null ? "failed" : items.size()));
            library.main.post(() -> library.answer(items));
        } catch (Throwable error) { // never break Apple Music's own code
            CarLog.w("Search hook failed", error);
        }
    }

    private static List<Item> results(MediaApiSearchResultsResponse response) {
        SearchResultsResponse results = response == null ? null : response.getResults();
        if (results == null) return null;
        List<Item> items = new ArrayList<>();
        add(items, "Songs", results.getSong());
        add(items, "Albums", results.getAlbum());
        add(items, "Playlists", results.getPlaylist());
        return items;
    }

    private static void add(List<Item> items, String title, SearchResultsResponse.SearchSectionResultResponse section) {
        List<MediaEntity> found = section == null ? null : section.getData();
        if (found == null || found.isEmpty()) return;
        items.add(Item.header(title));
        for (MediaEntity entity : found) {
            if (entity == null || entity.getId() == null) continue;
            Attributes about = entity.getAttributes();
            String by = about == null ? null : about.getArtistName() != null ? about.getArtistName() : about.getCuratorName();
            String art = entity.getImageUrl();
            if (art != null) art = art.replace("{w}", "160").replace("{h}", "160").replace("{c}", "cc").replace("{f}", "jpg");
            items.add(new Item(entity.getId(), entity.getTitle(), by, art, false, true, -1, false));
        }
    }
}
