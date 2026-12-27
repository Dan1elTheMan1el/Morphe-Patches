package app.danielthemaniel.patches.applemusic.extension;

import android.util.Log;

/** One logcat tag for the whole car side: logcat -s AppleMusicCar */
final class CarLog {
    private static final String TAG = "AppleMusicCar";
    private CarLog() {}
    static void i(String message) { Log.i(TAG, message); }
    static void w(String message, Throwable error) { Log.w(TAG, message, error); }
}
