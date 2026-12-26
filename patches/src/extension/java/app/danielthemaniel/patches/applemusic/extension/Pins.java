package app.danielthemaniel.patches.applemusic.extension;

import android.os.Handler;
import android.os.Looper;
import com.apple.android.music.model.CollectionItemView;
import com.apple.android.music.playback.queue.LibraryCollectionPlaybackQueueItemProvider;
import com.apple.android.music.playback.queue.LibraryItemPlaybackQueueItemProvider;
import com.apple.android.music.playback.queue.PlaybackQueueItemProvider;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** The music pinned at the top of the library in the phone app, each with the tap action chosen there. */
final class Pins {
    private static final int PLAY = 1, SHUFFLE = 2, OPEN = 3; // com.apple.android.music.model.PinAction
    private static final int ARTIST = 6;                      // content type
    private static final int TRIES = 6;
    private static final long RETRY_MS = 500;

    static final class Pin {
        final CollectionItemView item;
        final String title;
        final boolean artist, opens, shuffles;
        String art; // main thread; arrives after the pin itself
        Pin(CollectionItemView item) {
            this.item = item;
            title = item.getTitle() == null ? "" : item.getTitle();
            artist = item.getContentType() == ARTIST;
            int action = item.getPinAction();
            shuffles = action == SHUFFLE;
            // Android Auto's library has pages for artists only: albums and playlists play when tapped.
            opens = artist && action != PLAY && action != SHUFFLE;
        }

        /** The phone app's icon for the action, or null. */
        String icon() { return opens ? null : shuffles ? "library_pins_shuffle" : "library_pins_play"; }

        /** The artist's page in the Android Auto tree. */
        String page() { return Library.ROOT + "/library/artists/" + ARTIST + "-" + item.getPersistentId(); }

        PlaybackQueueItemProvider queue() {
            int shuffle = shuffles ? 1 : 0;
            if (artist) return new LibraryCollectionPlaybackQueueItemProvider.Builder(ARTIST, item.getPersistentId())
                    .filterSubType(1).shuffleMode(shuffle).playActivityFeatureName("library / pins").build();
            return new LibraryItemPlaybackQueueItemProvider.Builder(item)
                    .shuffleMode(shuffle).globalShuffleMode(shuffles ? -1 : 0).playActivityFeatureName("library / pins").build();
        }
    }

    interface Result { void done(List<Pin> pins); }

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    /** Runs on the main thread when a cover's address has arrived. */
    Runnable coverFound = () -> {};

    /** Answers on the main thread, with an empty list when there are none or the library can't be read. */
    void load(Result result) {
        if (worker.isShutdown()) return;
        worker.execute(() -> {
            List<Pin> pins = new ArrayList<>();
            try {
                for (CollectionItemView item : read()) pins.add(new Pin(item));
                CarLog.i("pins: " + pins.size());
            } catch (InterruptedException closed) { return; }
            catch (Exception | LinkageError error) { CarLog.w("Pins unavailable", error); }
            main.post(() -> result.done(pins));
            for (Pin pin : pins) {
                String url = null;
                try {
                    url = pin.item.getImageUrl();
                    if (url == null || url.isEmpty()) url = cover(pin.item);
                } catch (Exception | LinkageError error) { CarLog.w("No cover for a pin", error); }
                if (url == null || url.isEmpty()) continue;
                String found = url.startsWith("/") ? "file://" + url
                        : url.replace("{w}", "300").replace("{h}", "300").replace("{c}", "cc").replace("{f}", "jpg");
                main.post(() -> { pin.art = found; coverFound.run(); });
            }
        });
    }

    /** The library database opens a moment after the app starts. */
    private static List<CollectionItemView> read() throws InterruptedException {
        for (int attempt = 1; ; attempt++) {
            try { return query(); }
            catch (RuntimeException notReady) { if (attempt == TRIES) throw notReady; }
            Thread.sleep(RETRY_MS);
        }
    }

    void close() { worker.shutdownNow(); main.removeCallbacksAndMessages(null); }

    // Filled in by the patch with the calls of Apple Music's own home screen widget for pins, whose
    // classes have obfuscated names. Both wait for the library database: not for the main thread.

    private static List<CollectionItemView> query() { return new ArrayList<>(); }

    private static String cover(CollectionItemView item) { return null; }
}
