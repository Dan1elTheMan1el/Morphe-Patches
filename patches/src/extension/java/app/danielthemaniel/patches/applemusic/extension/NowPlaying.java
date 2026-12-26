package app.danielthemaniel.patches.applemusic.extension;

import android.app.Application;
import android.content.Context;
import android.graphics.Bitmap;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import com.apple.android.music.model.Song;
import com.apple.android.music.playback.controller.MediaPlayerController;
import com.apple.android.music.playback.model.PlayerMediaItem;
import com.apple.android.music.playback.model.PlayerQueueItem;
import com.apple.android.music.playback.queue.StorePlaybackQueueItemProvider;
import com.apple.android.music.player.viewmodel.PlayerLyricsViewModel;
import com.apple.android.music.ttml.javanative.model.SongInfo;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * What Apple Music is playing: song, position, artwork and lyrics, read from its own player and lyrics
 * loader. Everything runs on the main thread except the artwork download.
 */
public final class NowPlaying {
    interface Listener {
        void songChanged();
        void playingChanged();
        void lyricsChanged();
        void artworkChanged();
        /** Ten times a second while a car is connected. */
        void tick();
    }

    static final class Track {
        final PlayerMediaItem item;
        final long queueId;
        final String id, title, artist;
        Track(PlayerQueueItem queued) {
            item = queued.getItem();
            queueId = queued.getPlaybackQueueId();
            String store = item.getSubscriptionStoreId();
            id = store != null ? store : String.valueOf(item.getPersistentId());
            title = item.getTitle() == null ? "" : item.getTitle();
            artist = item.getArtistName() == null ? "" : item.getArtistName();
        }
        boolean same(Track other) {
            return other != null && queueId == other.queueId && id.equals(other.id) && title.equals(other.title);
        }
    }

    enum LyricsState { NONE, LOADING, READY }

    private static final int TICK_MS = 100;
    private static final int PLAYING = 1; // com.apple.android.music.playback.model.PlaybackState
    private static final long[] RETRY_MS = { 3000, 8000, 20000, 60000 };
    private static final int ARTWORK_PX = 600;

    private static volatile MediaPlayerController controller;
    private static NowPlaying active;

    private final Context context;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService artworkLoader = Executors.newSingleThreadExecutor();
    private PlayerLyricsViewModel lyricsLoader;
    private Track track;
    private boolean playing, closed;
    private Lyrics lyrics;
    private LyricsState lyricsState = LyricsState.NONE;
    private int retries;
    private Bitmap artwork;

    // Smoothed playback clock: the player only refreshes its position now and then.
    private double clock;
    private long clockAt, lastRaw = -1, lastRawAt, seekAt;
    private boolean running;

    NowPlaying(Context context, Listener listener) {
        this.context = context.getApplicationContext();
        this.listener = listener;
    }

    // ---- hooks -------------------------------------------------------------------------------------

    /** Hook: end of MediaPlayerControllerFactory.createLocalController(Handler). */
    public static void controllerCreated(MediaPlayerController created) {
        controller = created;
        CarLog.i("player controller ready");
    }

    /** Hook: start of PlayerLyricsViewModel.buildTimeRangeToLyricsMap, which ends every lyrics load. */
    public static void lyricsLoaded(PlayerLyricsViewModel loader, SongInfo.SongInfoPtr info) {
        try {
            NowPlaying current = active;
            if (current == null || current.lyricsLoader != loader) return; // the phone's own lyrics screen
            if (Looper.myLooper() == Looper.getMainLooper()) current.loaded(info);
            else current.main.post(() -> current.loaded(info));
        } catch (Throwable error) { // never break Apple Music's own code
            CarLog.w("Lyrics hook failed", error);
        }
    }

    // ---- lifecycle ---------------------------------------------------------------------------------

    void start() {
        active = this;
        main.post(tick);
    }

    void close() {
        closed = true;
        if (active == this) active = null;
        main.removeCallbacksAndMessages(null);
        artworkLoader.shutdownNow();
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (closed) return;
            try { update(); listener.tick(); }
            catch (RuntimeException error) { CarLog.w("Update failed", error); }
            main.postDelayed(this, TICK_MS);
        }
    };

    private void update() {
        MediaPlayerController player = controller;
        PlayerQueueItem queued = player == null ? null : player.getCurrentItem();
        Track now = queued == null || queued.getItem() == null ? null : new Track(queued);
        if (now == null ? track != null : !now.same(track)) {
            track = now;
            clock = 0; clockAt = SystemClock.uptimeMillis(); lastRaw = -1;
            lyrics = null; retries = 0;
            lyricsState = now == null ? LyricsState.NONE : LyricsState.LOADING;
            main.removeCallbacks(loadLyrics);
            CarLog.i("song " + (now == null ? "none" : now.id + " lyrics=" + now.item.hasLyricsAvailable()));
            listener.songChanged();
            listener.lyricsChanged();
            loadArtwork();
            if (now != null) main.postDelayed(loadLyrics, 300); // lets quick skipping pass by
        }
        boolean nowPlaying = track != null && player.getPlaybackState() == PLAYING;
        if (track != null) measure(player.getCurrentPosition(), nowPlaying && !player.isBuffering());
        if (nowPlaying != playing) { playing = nowPlaying; listener.playingChanged(); }
    }

    // ---- state -------------------------------------------------------------------------------------

    Track track() { return track; }
    boolean playing() { return playing; }
    Lyrics lyrics() { return lyrics; }
    LyricsState lyricsState() { return lyricsState; }
    Bitmap artwork() { return artwork; }

    long duration() {
        MediaPlayerController player = controller;
        long duration = player == null || track == null ? 0 : player.getDuration();
        return duration > 0 ? duration : track == null ? 0 : Math.max(0, track.item.getDuration());
    }

    long position() {
        return (long) (running ? clock + (SystemClock.uptimeMillis() - clockAt) : clock);
    }

    private void measure(long raw, boolean moving) {
        long now = SystemClock.uptimeMillis();
        if (raw < 0 || now - seekAt < 500) return; // right after a seek the player still reports the old position
        boolean fresh = raw != lastRaw;
        if (fresh) { lastRaw = raw; lastRawAt = now; }
        // Playing but stuck for a while (stalled stream): hold the clock instead of running ahead.
        if (!moving || now - lastRawAt > 1500) { clock = raw; clockAt = now; running = false; return; }
        if (!running) { clock = raw; clockAt = now; running = true; return; }
        if (!fresh) return;
        double estimate = clock + (now - clockAt), off = raw - estimate;
        clock = Math.abs(off) > 400 ? raw : estimate + off * 0.15;
        clockAt = now;
    }

    // ---- controls ----------------------------------------------------------------------------------

    void playPause() {
        MediaPlayerController player = controller;
        if (player == null) return;
        if (player.getPlaybackState() == PLAYING) player.pause(); else player.play();
    }

    /** Shuffle, repeat, autoplay and Sing, as the player reports them. Off or unavailable without a player. */
    boolean canShuffle() { MediaPlayerController player = controller; return player != null && player.canSetShuffleMode(); }
    boolean shuffled() { MediaPlayerController player = controller; return player != null && player.getShuffleMode() == 1; }
    void toggleShuffle() { MediaPlayerController player = controller; if (player != null) player.setShuffleMode(shuffled() ? 0 : 1); }

    static final int REPEAT_OFF = 0, REPEAT_ONE = 1, REPEAT_ALL = 2;
    boolean canRepeat() { MediaPlayerController player = controller; return player != null && player.canSetRepeatMode(); }
    int repeat() { MediaPlayerController player = controller; return player == null ? REPEAT_OFF : player.getRepeatMode(); }
    /** Off, all, one, as in the phone app. */
    void nextRepeat() {
        MediaPlayerController player = controller;
        if (player == null) return;
        int mode = player.getRepeatMode();
        player.setRepeatMode(mode == REPEAT_OFF ? REPEAT_ALL : mode == REPEAT_ALL ? REPEAT_ONE : REPEAT_OFF);
    }

    boolean canAutoplay() { MediaPlayerController player = controller; return player != null && player.canSetContinuousPlaybackMode(); }
    boolean autoplay() { MediaPlayerController player = controller; return player != null && player.getContinuousPlaybackState() == 2; }

    /** Apple Music Sing: state 0 is on, 1 is off, anything else means this song or phone can't. */
    boolean canSing() { MediaPlayerController player = controller; return player != null && track != null && player.getVocalAttenuationState() <= 1; }
    boolean singing() { MediaPlayerController player = controller; return player != null && player.getVocalAttenuationMode() == 1; }
    void toggleSing() {
        MediaPlayerController player = controller;
        if (player == null) return;
        boolean on = !singing();
        player.setVocalAttenuationMode(on ? 1 : 0);
        if (on) player.setVocalAttenuationLevel(.1f); // the phone app's default; left alone, the voice stays at full volume
    }

    /** The songs after the current one. */
    List<Track> upNext() {
        List<Track> next = new ArrayList<>();
        MediaPlayerController player = controller;
        List<PlayerQueueItem> queue = player == null ? null : player.getQueueItems();
        if (queue == null) return next;
        PlayerQueueItem current = player.getCurrentItem();
        boolean found = false;
        for (PlayerQueueItem item : new ArrayList<>(queue)) {
            if (item == null || item.getItem() == null) continue;
            if (current != null && item.getPlaybackQueueId() == current.getPlaybackQueueId()) { next.clear(); found = true; continue; }
            next.add(new Track(item));
        }
        if (!found && next.isEmpty()) CarLog.i("queue is empty");
        return next;
    }
    void skipTo(long queueId) { MediaPlayerController player = controller; if (player != null) player.skipToQueueItemWithId(queueId); }

    /** Plays a song, album or playlist from the Apple Music catalogue, replacing the queue. */
    void playFromStore(String id) {
        MediaPlayerController player = controller;
        if (player != null) player.prepare(new StorePlaybackQueueItemProvider.Builder(id).build(), 1, true);
    }

    void playPin(Pins.Pin pin) {
        MediaPlayerController player = controller;
        if (player != null) player.prepare(pin.queue(), 1, true);
    }

    /** Also gives access to Apple Music's coroutine scope, which its search needs. */
    PlayerLyricsViewModel viewModel() {
        if (lyricsLoader == null) lyricsLoader = new PlayerLyricsViewModel((Application) context);
        return lyricsLoader;
    }

    void next() { MediaPlayerController player = controller; if (player != null) player.skipToNextItem(); }
    void previous() { MediaPlayerController player = controller; if (player != null) player.skipToPreviousItem(); }
    void seek(long position) {
        MediaPlayerController player = controller;
        if (player == null) return;
        player.seekToPosition(position);
        clock = position; clockAt = seekAt = SystemClock.uptimeMillis();
    }

    // ---- lyrics ------------------------------------------------------------------------------------

    private final Runnable loadLyrics = this::requestLyrics;

    private void requestLyrics() {
        Track wanted = track;
        if (closed || wanted == null) return;
        try {
            Song song = new Song();
            song.setId(wanted.id);
            song.setQueueId(wanted.queueId);
            song.setPersistentId(wanted.item.getPersistentId());
            song.setTitle(wanted.title);
            song.setArtistName(wanted.artist);
            song.setHasLyrics(wanted.item.hasLyricsAvailable());
            song.setOfflineLyricsFilePath(wanted.item.offlineLyricsFilePath());
            viewModel().loadLyrics(song); // answers through lyricsLoaded()
        } catch (RuntimeException error) { // e.g. an uploaded song without a catalogue number
            CarLog.w("Lyrics request failed", error);
            loaded(null);
        }
    }

    private void loaded(SongInfo.SongInfoPtr pointer) {
        Track wanted = track;
        if (closed || wanted == null) return;
        SongInfo.SongInfoNative info = pointer == null ? null : pointer.get();
        if (info != null) {
            if (!String.valueOf(info.getAdamId()).equals(wanted.id)) return; // a song that was skipped
            Lyrics parsed = null;
            try { parsed = Lyrics.from(info); }
            catch (RuntimeException error) { CarLog.w("Lyrics could not be read", error); }
            CarLog.i("lyrics " + (parsed == null ? "empty" : parsed.lines.size() + " lines, timed=" + parsed.synced));
            show(parsed);
            return;
        }
        if (lyrics != null) return;
        String custom = wanted.item.getCustomLyrics();
        if (custom != null && !custom.trim().isEmpty()) { show(Lyrics.plain(custom)); return; }
        if (wanted.item.hasLyricsAvailable() && retries < RETRY_MS.length) {
            CarLog.i("lyrics not loaded, retry " + (retries + 1));
            main.removeCallbacks(loadLyrics);
            main.postDelayed(loadLyrics, RETRY_MS[retries++]);
        } else show(null);
    }

    private void show(Lyrics value) {
        lyrics = value;
        lyricsState = value == null ? LyricsState.NONE : LyricsState.READY;
        listener.lyricsChanged();
    }

    // ---- artwork -----------------------------------------------------------------------------------

    private void loadArtwork() {
        Track wanted = track;
        if (wanted == null) { artwork = null; listener.artworkChanged(); return; }
        String url = wanted.item.getArtworkUrl(ARTWORK_PX, ARTWORK_PX);
        int color = wanted.item.getArtworkBackgroundColor();
        artworkLoader.execute(() -> {
            Bitmap loaded = null;
            try { loaded = url == null ? null : Images.square(Images.load(context, url, ARTWORK_PX)); }
            catch (Exception | OutOfMemoryError error) { CarLog.w("Artwork failed", error); }
            Bitmap result = loaded != null ? loaded : plain(color);
            main.post(() -> {
                if (closed || !wanted.same(track)) return;
                artwork = result;
                listener.artworkChanged();
            });
        });
    }

    private static Bitmap plain(int color) {
        Bitmap bitmap = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888);
        bitmap.eraseColor(color == 0 || color == -1 ? 0xff424242 : color | 0xff000000);
        return bitmap;
    }
}
