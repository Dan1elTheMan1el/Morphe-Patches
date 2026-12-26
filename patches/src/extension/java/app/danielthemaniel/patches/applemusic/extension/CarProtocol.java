// Adapted from the Google Maps native car code in this repo (googlemaps/extension/car), itself ported
// from Dutch App Patches (JohninNL, GPLv3) via Homie-7/AA_Max (GPLv3).
package app.danielthemaniel.patches.applemusic.extension;

import android.os.Bundle;
import android.os.IBinder;
import android.os.Parcel;
import android.os.Parcelable;
import android.os.RemoteException;
import android.util.Log;
import android.view.Surface;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * The Car App Library's wire format. Apple Music ships the library with most of it stripped or renamed,
 * so the objects Android Auto expects are written as the bundles the library would produce.
 */
final class CarProtocol {
    private static final int VERSION_TRANSACTION = 16777215;

    private CarProtocol() {}

    // ---- values ------------------------------------------------------------------------------------

    private static Bundle object(String type) {
        Bundle bundle = new Bundle();
        bundle.putInt("tag_class_type", 5);
        bundle.putString("tag_class_name", type);
        return bundle;
    }

    private static Bundle primitive(Object value) {
        Bundle bundle = new Bundle();
        bundle.putInt("tag_class_type", 0);
        if (value instanceof Integer) bundle.putInt("tag_value", (Integer) value);
        else if (value instanceof String) bundle.putString("tag_value", (String) value);
        else if (value instanceof Boolean) bundle.putBoolean("tag_value", (Boolean) value);
        else throw new IllegalArgumentException("Unsupported protocol primitive");
        return bundle;
    }

    private static void field(Bundle bundle, String name, Bundle value) {
        bundle.putBundle(bundle.getString("tag_class_name") + name, value);
    }

    static Bundle member(Bundle bundle, String name) {
        if (bundle == null) throw new IllegalArgumentException("Missing protocol object");
        Bundle value = bundle.getBundle(bundle.getString("tag_class_name") + name);
        if (value == null) throw new IllegalArgumentException("Missing protocol field " + name);
        return value;
    }

    /** Null when the host sends a container without a surface, as it does while its layout changes. */
    static Surface surface(Bundle container) {
        if (container == null) throw new IllegalArgumentException("Missing surface container");
        Bundle value = container.getBundle(container.getString("tag_class_name") + "mSurface");
        return value == null ? null : value.getParcelable("tag_value");
    }

    private static Bundle list(List<Bundle> values) {
        Bundle bundle = new Bundle();
        bundle.putInt("tag_class_type", 4);
        bundle.putParcelableArrayList("tag_value", new ArrayList<>(values));
        return bundle;
    }

    private static Bundle list(Bundle... values) { return list(Arrays.asList(values)); }

    static Bundle interfaceBinder(String factoryClass, IBinder value) {
        Bundle bundle = new Bundle();
        bundle.putInt("tag_class_type", 1);
        bundle.putString("tag_class_name", factoryClass);
        bundle.putBinder("tag_value", value);
        return bundle;
    }

    // ---- what the host is given --------------------------------------------------------------------

    static Bundle appInfo() {
        Bundle info = object("androidx.car.app.AppInfo");
        field(info, "mMinCarAppApiLevel", primitive(5)); // taps on the surface
        field(info, "mLatestCarAppApiLevel", primitive(7));
        field(info, "mLibraryVersion", primitive("Apple Music lyrics (Morphe)"));
        return info;
    }

    /** One of the host's own buttons: Action.PAN or Action.BACK. */
    private static Bundle action(int type, int icon) {
        Bundle image = object("androidx.car.app.model.CarIcon");
        field(image, "mType", primitive(icon));
        Bundle action = object("androidx.car.app.model.Action");
        field(action, "mType", primitive(type));
        field(action, "mIsEnabled", primitive(true));
        field(action, "mIcon", image);
        return action;
    }

    private static Bundle strip(Bundle... actions) {
        Bundle strip = object("androidx.car.app.model.ActionStrip");
        field(strip, "mActions", list(actions));
        return strip;
    }

    private static final String PLAYER = "androidx.car.app.navigation.model.NavigationTemplate";
    private static final String SEARCH = "androidx.car.app.model.SearchTemplate";

    /**
     * The full-screen navigation template, without any button of the host: the whole screen is ours.
     * The pan action, which touchscreens don't show, is what makes the host pass on swipes.
     */
    static Bundle player() {
        Bundle template = object(PLAYER);
        field(template, "mActionStrip", strip());
        field(template, "mMapActionStrip", strip(action(65540, 7)));
        return wrapper(template, 1, info(PLAYER));
    }

    /** The host's search page, for its keyboard and microphone. */
    static Bundle search(String hint, IBinder callback) {
        Bundle delegate = object("androidx.car.app.model.SearchCallbackDelegateImpl");
        field(delegate, "mStubCallback", interfaceBinder("androidx.car.app.model.ISearchCallback$Stub", callback));
        Bundle template = object(SEARCH);
        field(template, "mIsLoading", primitive(false));
        field(template, "mSearchCallbackDelegate", delegate);
        field(template, "mSearchHint", primitive(hint));
        field(template, "mShowKeyboardByDefault", primitive(true));
        field(template, "mHeaderAction", action(65539, 3));
        return wrapper(template, 2, info(SEARCH), info(PLAYER));
    }

    private static Bundle info(String type) {
        Bundle templateClass = new Bundle();
        templateClass.putInt("tag_class_type", 8);
        templateClass.putString("tag_value", type);
        Bundle info = object("androidx.car.app.model.TemplateInfo");
        field(info, "mTemplateClass", templateClass);
        field(info, "mTemplateId", primitive(type));
        return info;
    }

    private static Bundle wrapper(Bundle template, int step, Bundle... screenStack) {
        Bundle wrapper = object("androidx.car.app.model.TemplateWrapper");
        field(wrapper, "mTemplate", template);
        field(wrapper, "mId", primitive(template.getString("tag_class_name")));
        field(wrapper, "mTemplateInfoForScreenStack", list(screenStack));
        field(wrapper, "mCurrentTaskStep", primitive(step));
        return wrapper;
    }

    private static Bundle failure(Throwable failure) {
        Bundle response = object("androidx.car.app.FailureResponse");
        int kind = failure instanceof SecurityException ? 4 : failure instanceof IllegalArgumentException ? 3 : 5;
        field(response, "mErrorType", primitive(kind));
        field(response, "mStackTrace", primitive(Log.getStackTraceString(failure)));
        return response;
    }

    // ---- transport ---------------------------------------------------------------------------------

    static Bundle readBundleable(Parcel data) {
        return data.readInt() == 0 ? null : data.readBundle(CarProtocol.class.getClassLoader());
    }

    static <T> T nullable(Parcel data, Parcelable.Creator<T> creator) {
        return data.readInt() == 0 ? null : creator.createFromParcel(data);
    }

    /** Answers the calls every AIDL interface has; true when nothing more is to be done. */
    static boolean basic(String descriptor, int code, Parcel data, Parcel reply) {
        if (code == IBinder.INTERFACE_TRANSACTION) {
            if (reply != null) reply.writeString(descriptor);
            return true;
        }
        data.enforceInterface(descriptor);
        if (code == VERSION_TRANSACTION) {
            if (reply != null) { reply.writeNoException(); reply.writeInt(1); }
            return true;
        }
        return false;
    }

    interface Writer { void write(Parcel parcel); }

    static void send(IBinder target, String descriptor, int transaction, Writer writer) throws RemoteException {
        Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(descriptor);
            writer.write(data);
            if (!target.transact(transaction, data, reply, 0)) throw new RemoteException("Unsupported " + descriptor + " transaction " + transaction);
            if (reply.dataSize() > 0) reply.readException();
        } finally { reply.recycle(); data.recycle(); }
    }

    static IBinder hostService(IBinder host, String name) throws RemoteException {
        Parcel request = Parcel.obtain(), reply = Parcel.obtain();
        try {
            request.writeInterfaceToken("androidx.car.app.ICarHost");
            request.writeString(name);
            if (!host.transact(3, request, reply, 0)) throw new RemoteException("Car host service unavailable: " + name);
            reply.readException();
            IBinder service = reply.readStrongBinder();
            if (service == null) throw new RemoteException("Car host has no " + name + " service");
            return service;
        } finally { reply.recycle(); request.recycle(); }
    }

    /** Answers an IOnDoneCallback. */
    static void complete(IBinder callback, Bundle value, Throwable error) {
        if (callback == null) return;
        Bundle response = error == null ? value : failure(error);
        try {
            send(callback, "androidx.car.app.IOnDoneCallback", error == null ? 2 : 3, data -> {
                data.writeInt(response == null ? 0 : 1);
                if (response != null) data.writeBundle(response);
            });
        } catch (RemoteException | RuntimeException gone) { CarLog.w("Car host went away", gone); }
    }
}
