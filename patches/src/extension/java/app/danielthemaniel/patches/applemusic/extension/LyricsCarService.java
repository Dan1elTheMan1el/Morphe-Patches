// Adapted from the Google Maps native car code in this repo (googlemaps/extension/car), itself ported
// from Dutch App Patches (JohninNL, GPLv3) via Homie-7/AA_Max (GPLv3).
package app.danielthemaniel.patches.applemusic.extension;

import android.app.Service;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.content.pm.SigningInfo;
import android.content.res.Configuration;
import android.graphics.Rect;
import android.os.Binder;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.os.RemoteException;
import android.view.Surface;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.Map;

/**
 * The navigation app Android Auto sees. It never starts navigation: it only wants the full screen that
 * navigation apps get, so directions from another app keep running.
 */
public final class LyricsCarService extends Service {
    private static final String CAR = "androidx.car.app.ICarApp";
    private static final String APP = "androidx.car.app.IAppManager";
    private static final String SURFACE = "androidx.car.app.ISurfaceCallback";
    private static final String SEARCH = "androidx.car.app.model.ISearchCallback";
    private static final String NAVIGATION = "androidx.car.app.navigation.INavigationManager";
    private static final String APP_HOST = "androidx.car.app.IAppHost";
    private static final String PLAYER_SERVICE = "com.apple.android.music.player.MediaPlaybackService";

    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile Session active;

    private interface Action { void run() throws Exception; }

    /** Android hands out one binder per intent, so a session ends only when its own intent is unbound. */
    private final Map<Intent.FilterComparison, CarBinder> binders = new HashMap<>();

    @Override public IBinder onBind(Intent intent) {
        CarBinder binder = new CarBinder();
        binders.put(new Intent.FilterComparison(new Intent(intent)), binder);
        return binder;
    }

    @Override public boolean onUnbind(Intent intent) {
        CarBinder binder = binders.get(new Intent.FilterComparison(new Intent(intent)));
        if (binder != null) release(binder.session);
        return true; // on a rebind the host gets the same binder and repeats its handshake
    }

    @Override public void onDestroy() {
        release(active);
        super.onDestroy();
    }

    // ---- session -----------------------------------------------------------------------------------

    /** One connection to the car. Used on the main thread, except uid and closed. */
    private final class Session implements NowPlaying.Listener {
        final int uid;
        volatile boolean closed;
        IBinder host, appHost;
        IBinder.DeathRecipient death;
        NowPlaying player;
        Library library;
        CarScreen screen;
        ServiceConnection playerConnection;
        boolean searching; // the host's keyboard page is up

        Session(int uid) { this.uid = uid; }

        void create(IBinder carHost) throws RemoteException {
            if (host != null) throw new IllegalStateException("Car app is already created");
            if (carHost == null) throw new IllegalArgumentException("Missing car host");
            host = carHost;
            death = () -> release(this);
            host.linkToDeath(death, 0);
            appHost = CarProtocol.hostService(host, "app");
            player = new NowPlaying(LyricsCarService.this, this);
            connectPlayer();
            library = new Library(LyricsCarService.this, player);
            screen = new CarScreen(LyricsCarService.this, player, library, () -> search(true));
            player.start();
            CarProtocol.send(appHost, APP_HOST, 4, data -> data.writeStrongBinder(new SurfaceBinder(this)));
        }

        /** Brings up Apple Music's own player service, so playback can be resumed without the phone app. */
        private void connectPlayer() {
            playerConnection = new ServiceConnection() {
                @Override public void onServiceConnected(ComponentName name, IBinder binder) {}
                @Override public void onServiceDisconnected(ComponentName name) {}
            };
            Intent service = new Intent("android.media.browse.MediaBrowserService").setClassName(getPackageName(), PLAYER_SERVICE);
            if (!bindService(service, playerConnection, Context.BIND_AUTO_CREATE)) CarLog.i("player service unavailable");
        }

        void close() {
            closed = true;
            if (screen != null) screen.close();
            if (library != null) library.close();
            if (player != null) player.close();
            if (playerConnection != null) try { unbindService(playerConnection); } catch (IllegalArgumentException ignored) {}
            if (host != null) try { host.unlinkToDeath(death, 0); } catch (java.util.NoSuchElementException ignored) {}
        }

        @Override public void songChanged() { screen.songChanged(); }
        @Override public void playingChanged() { screen.changed(); }
        @Override public void lyricsChanged() { screen.changed(); }
        @Override public void artworkChanged() { screen.artworkChanged(); }
        @Override public void tick() { screen.tick(); }

        /** Swaps between our screen and the host's keyboard. */
        void search(boolean open) {
            searching = open;
            try { CarProtocol.send(appHost, APP_HOST, 2, data -> {}); } // asks the host to call getTemplate again
            catch (RemoteException | RuntimeException gone) { release(this); }
        }

        void searched(String text) {
            if (!searching) return;
            search(false);
            if (!text.trim().isEmpty()) screen.showSearch(text.trim());
        }

        void back() {
            if (searching) search(false);
            else if (screen != null) screen.back();
        }

        Bundle template() {
            return searching ? CarProtocol.search("Songs, albums and playlists", new SearchBinder(this)) : CarProtocol.player();
        }
    }

    private void release(Session session) {
        if (session == null) return;
        if (Looper.myLooper() != Looper.getMainLooper()) { main.post(() -> release(session)); return; }
        if (active == session) active = null;
        if (session.closed) return;
        CarLog.i("car session closed");
        session.close();
    }

    /** Runs work for a session on the main thread and answers the host. */
    private void dispatch(Session session, IBinder callback, Action action) {
        main.post(() -> {
            try {
                if (session.closed || active != session) throw new IllegalStateException("Car session closed");
                action.run();
                CarProtocol.complete(callback, null, null);
            } catch (Exception error) {
                CarLog.w("Car request failed", error);
                CarProtocol.complete(callback, null, error);
            }
        });
    }

    // ---- host check --------------------------------------------------------------------------------

    private Session handshake(int uid, Bundle info) throws Exception {
        String host = CarProtocol.member(info, "mHostPackageName").getString("tag_value");
        int api = CarProtocol.member(info, "mHostCarAppApiLevel").getInt("tag_value");
        String[] current = null, history = null;
        PackageManager packages = getPackageManager();
        if ("com.google.android.projection.gearhead".equals(host)) {
            PackageInfo installed = packages.getPackageInfo(host, PackageManager.GET_SIGNING_CERTIFICATES);
            SigningInfo signing = installed.signingInfo;
            if (signing != null) {
                current = digests(signing.getApkContentsSigners());
                if (!signing.hasMultipleSigners()) history = digests(signing.getSigningCertificateHistory());
            }
        }
        CarLog.i("handshake host=" + host + " api=" + api);
        if (!HostPolicy.permits(host, uid, packages.getPackagesForUid(uid), current, history))
            throw new SecurityException("Unrecognized car host");
        Session previous = active;
        Session session = new Session(uid);
        active = session;
        if (previous != null) main.post(() -> release(previous));
        return session;
    }

    private static String[] digests(Signature[] signatures) throws Exception {
        if (signatures == null) return null;
        String[] result = new String[signatures.length];
        for (int i = 0; i < signatures.length; i++) {
            StringBuilder hex = new StringBuilder();
            for (byte value : MessageDigest.getInstance("SHA-256").digest(signatures[i].toByteArray())) hex.append(String.format("%02x", value));
            result[i] = hex.toString();
        }
        return result;
    }

    /** The session of the calling host; anyone else is refused. */
    private Session owned() {
        Session session = active;
        if (session == null || session.closed || session.uid != Binder.getCallingUid()) throw new SecurityException("Host handshake required");
        return session;
    }

    private void require(Session session) {
        if (owned() != session) throw new SecurityException("Car session replaced");
    }

    // ---- binders -----------------------------------------------------------------------------------

    private final class CarBinder extends Binder {
        volatile Session session;

        @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) {
            if (CarProtocol.basic(CAR, code, data, reply)) return true;
            int uid = Binder.getCallingUid();
            IBinder callback = null;
            try {
                switch (code) {
                    case 10: // getAppInfo
                        CarProtocol.complete(data.readStrongBinder(), CarProtocol.appInfo(), null);
                        return true;
                    case 11: { // onHandshakeCompleted
                        Bundle info = CarProtocol.readBundleable(data);
                        callback = data.readStrongBinder();
                        session = handshake(uid, info);
                        CarProtocol.complete(callback, null, null);
                        return true;
                    }
                    case 2: { // onAppCreate
                        IBinder host = data.readStrongBinder();
                        CarProtocol.nullable(data, Intent.CREATOR);
                        CarProtocol.nullable(data, Configuration.CREATOR);
                        callback = data.readStrongBinder();
                        Session session = owned();
                        dispatch(session, callback, () -> session.create(host));
                        return true;
                    }
                    case 3: case 4: case 5: case 6: { // onAppStart, onAppResume, onAppPause, onAppStop
                        callback = data.readStrongBinder();
                        Session session = owned();
                        dispatch(session, callback, () -> {
                            if (session.screen == null) return;
                            if (code == 3 || code == 4) session.screen.visible(true);
                            else if (code == 6) session.screen.visible(false);
                        });
                        return true;
                    }
                    case 7: // onNewIntent
                        CarProtocol.nullable(data, Intent.CREATOR);
                        callback = data.readStrongBinder();
                        dispatch(owned(), callback, () -> {});
                        return true;
                    case 8: // onConfigurationChanged
                        CarProtocol.nullable(data, Configuration.CREATOR);
                        callback = data.readStrongBinder();
                        dispatch(owned(), callback, () -> {});
                        return true;
                    case 9: { // getManager
                        String name = data.readString();
                        callback = data.readStrongBinder();
                        Session session = owned();
                        Bundle manager = "app".equals(name) ? CarProtocol.interfaceBinder("androidx.car.app.IAppManager$Stub", new AppBinder(session))
                                : "navigation".equals(name) ? CarProtocol.interfaceBinder("androidx.car.app.navigation.INavigationManager$Stub", new NavigationBinder(session))
                                : null;
                        CarProtocol.complete(callback, manager, null);
                        return true;
                    }
                    case 12:
                        callback = data.readStrongBinder();
                        owned();
                        CarProtocol.complete(callback, null, null);
                        return true;
                    default:
                        return false;
                }
            } catch (Exception error) {
                CarLog.w("Car call " + code + " failed", error);
                CarProtocol.complete(callback, null, error);
                return true;
            }
        }
    }

    private final class AppBinder extends Binder {
        private final Session session;
        AppBinder(Session session) { this.session = session; }
        @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) {
            if (CarProtocol.basic(APP, code, data, reply)) return true;
            if (code < 2 || code > 5) return false;
            IBinder callback = data.readStrongBinder();
            try {
                require(session);
                if (code == 2) main.post(() -> { // getTemplate
                    try {
                        if (session.closed || session.player == null) throw new IllegalStateException("Car app has not been created");
                        CarProtocol.complete(callback, session.template(), null);
                    } catch (RuntimeException error) { CarProtocol.complete(callback, null, error); }
                });
                else if (code == 3) dispatch(session, callback, session::back);
                else CarProtocol.complete(callback, null, null); // start/stop location updates
            } catch (RuntimeException error) { CarProtocol.complete(callback, null, error); }
            return true;
        }
    }

    private final class NavigationBinder extends Binder {
        private final Session session;
        NavigationBinder(Session session) { this.session = session; }
        @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) {
            if (CarProtocol.basic(NAVIGATION, code, data, reply)) return true;
            if (code != 2) return false; // onStopNavigation
            IBinder callback = data.readStrongBinder();
            try { require(session); CarProtocol.complete(callback, null, null); } // nothing to stop
            catch (RuntimeException error) { CarProtocol.complete(callback, null, error); }
            return true;
        }
    }

    private final class SearchBinder extends Binder {
        private final Session session;
        SearchBinder(Session session) { this.session = session; attachInterface(null, SEARCH); }
        @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) {
            if (CarProtocol.basic(SEARCH, code, data, reply)) return true;
            if (code != 2 && code != 3) return false; // text changed, text submitted
            String text = data.readString();
            IBinder callback = data.readStrongBinder();
            try { require(session); dispatch(session, callback, () -> { if (code == 3 && text != null) session.searched(text); }); }
            catch (RuntimeException error) { CarProtocol.complete(callback, null, error); }
            return true;
        }
    }

    private final class SurfaceBinder extends Binder {
        private final Session session;
        SurfaceBinder(Session session) { this.session = session; }
        @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) {
            if (CarProtocol.basic(SURFACE, code, data, reply)) return true;
            IBinder callback = null;
            try {
                switch (code) {
                    case 2: case 5: { // onSurfaceAvailable, onSurfaceDestroyed
                        Bundle container = CarProtocol.readBundleable(data);
                        callback = data.readStrongBinder();
                        Surface surface = CarProtocol.surface(container);
                        IBinder answer = callback;
                        if (code == 5 || surface == null) {
                            if (surface != null) surface.release(); // this parcel holds its own reference
                            if (Binder.getCallingUid() != session.uid) throw new SecurityException("Not this session's host");
                            // The host sends this right before unbinding, so the session may be gone already.
                            main.post(() -> { if (!session.closed && session.screen != null) session.screen.surfaceGone(); CarProtocol.complete(answer, null, null); });
                            return true;
                        }
                        int width = CarProtocol.member(container, "mWidth").getInt("tag_value");
                        int height = CarProtocol.member(container, "mHeight").getInt("tag_value");
                        int dpi = CarProtocol.member(container, "mDpi").getInt("tag_value");
                        try { require(session); } catch (SecurityException refused) { surface.release(); throw refused; }
                        main.post(() -> {
                            try {
                                if (session.closed || session.screen == null) throw new IllegalStateException("Car session closed");
                                session.screen.surface(surface, width, height, dpi); // the screen owns it now
                                CarProtocol.complete(answer, null, null);
                            } catch (RuntimeException error) {
                                CarLog.w("Car screen failed", error);
                                CarProtocol.complete(answer, null, error);
                            }
                        });
                        return true;
                    }
                    case 3: case 4: { // onVisibleAreaChanged, onStableAreaChanged
                        Rect area = CarProtocol.nullable(data, Rect.CREATOR);
                        callback = data.readStrongBinder();
                        require(session);
                        dispatch(session, callback, () -> { if (code == 3) session.screen.visibleArea(area); else session.screen.stableArea(area); });
                        return true;
                    }
                    case 6: case 7: { // onScroll(distance), onFling(velocity)
                        data.readFloat();
                        float y = data.readFloat();
                        require(session);
                        dispatch(session, null, () -> session.screen.scroll(code == 6 ? y : -y * .15f));
                        return true;
                    }
                    case 8: return true; // scale
                    case 9: { // onClick
                        float x = data.readFloat(), y = data.readFloat();
                        require(session);
                        dispatch(session, null, () -> session.screen.tap(x, y));
                        return true;
                    }
                    default: return false;
                }
            } catch (RuntimeException error) {
                CarLog.w("Surface call " + code + " failed", error);
                CarProtocol.complete(callback, null, error);
                return true;
            }
        }
    }
}
