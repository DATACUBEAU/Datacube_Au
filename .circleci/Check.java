package au.datacube.adcheck;

import android.app.*;
import android.content.*;
import android.os.*;
import android.view.*;
import android.widget.*;
import android.graphics.Rect;
import java.lang.reflect.*;
import java.util.concurrent.*;

// Loaded only by am instrument on a fresh emulator. No SDK or AU classes are
// packaged here. All calls use the installed release's own classes and resources.
public final class Check extends Instrumentation {
    private static final String AU = "au.datacube.app.monetization.";
    private final StringBuilder report = new StringBuilder();
    private Activity activity;
    private Class<?> type(String name) throws Exception {
        return getTargetContext().getClassLoader().loadClass(name);
    }
    private Object singleton(String name) throws Exception {
        return type(AU + name).getField("INSTANCE").get(null);
    }
    private <T> T ui(Callable<T> block) throws Exception {
        FutureTask<T> task = new FutureTask<>(block);
        runOnMainSync(task);
        return task.get();
    }
    private void note(String line) {
        report.append(line).append('\n');
        android.util.Log.i("AuAdCheck", line);
    }
    private void testAds(boolean enabled) throws Exception {
        ui(() -> type("com.startapp.sdk.adsbase.StartAppSDK")
            .getMethod("setTestAdsEnabled", boolean.class).invoke(null, enabled));
    }
    // Bridge the actual Kotlin suspend functions without bundling another runtime.
    private Object call(Object receiver, String method, Class<?> input, Object arg) throws Exception {
        Class<?> cont = type("kotlin.coroutines.Continuation");
        Object suspended = type("kotlin.coroutines.intrinsics.CoroutineSingletons")
            .getField("COROUTINE_SUSPENDED").get(null);
        Object main = type("kotlinx.coroutines.Dispatchers").getMethod("getMain").invoke(null);
        CompletableFuture<Object> result = new CompletableFuture<>();
        Object callback = Proxy.newProxyInstance(cont.getClassLoader(), new Class<?>[]{cont},
            (proxy, action, args) -> {
                switch (action.getName()) {
                    case "getContext": return main;
                    case "resumeWith": result.complete(args[0]); return null;
                    case "equals": return proxy == args[0];
                    case "hashCode": return System.identityHashCode(proxy);
                    default: return "AdCheck";
                }
            });
        Object value = ui(() -> receiver.getClass().getMethod(method, input, cont)
            .invoke(receiver, arg, callback));
        if (value == suspended) value = result.get(80, TimeUnit.SECONDS);
        if (value != null && value.getClass().getName().equals("kotlin.Result$Failure"))
            throw new IllegalStateException("Suspended operation failed");
        return value;
    }
    private void nativeAd(Object adapter, String slot) throws Exception {
        Class<?> placement = type(AU + "NativeAdPlacement");
        Object response = call(adapter, "request", placement, placement.getField(slot).get(null));
        if (!type(AU + "NativeAdRequestResult$Loaded").isInstance(response)) {
            note(slot + " UNAVAILABLE");
            return;
        }
        Object creative = response.getClass().getMethod("getCreative").invoke(response);
        try {
            View ad = ui(() -> {
                Object layout = type(AU + "NativeAdLayout").getConstructor(Context.class).newInstance(activity);
                Field binder = creative.getClass().getDeclaredField("bind");
                binder.setAccessible(true);
                View view = (View) type("kotlin.jvm.functions.Function1").getMethod("invoke", Object.class)
                    .invoke(binder.get(creative), layout);
                activity.addContentView(view, new ViewGroup.LayoutParams(-1,-2));
                return view;
            });
            SystemClock.sleep(2000);
            boolean visible = ui(() -> {
                Rect bounds = new Rect();
                TextView headline = (TextView) ad.getClass().getMethod("getHeadline").invoke(ad);
                boolean shown = ad.hasWindowFocus() && ad.isShown() && ad.getGlobalVisibleRect(bounds)
                    && !bounds.isEmpty() && headline.length() > 0 && headline.getGlobalVisibleRect(bounds);
                ((ViewGroup) ad.getParent()).removeView(ad);
                return shown;
            });
            note(slot + (visible ? " VISIBLE_HEADLINE" : " LOADED_NOT_VISIBLE"));
        } finally {
            ui(() -> { ((AutoCloseable) creative).close(); return null; });
        }
    }
    @Override public void onCreate(Bundle args) {
        super.onCreate(args);
        start();
    }
    @Override public void onStart() {
        int code = Activity.RESULT_CANCELED;
        try {
            if (!"1".equals(android.provider.Settings.Global.getString(
                    getTargetContext().getContentResolver(), "device_provisioned")))
                note("Device setup incomplete");
            testAds(true);
            note("TEST_MODE_ENABLED");
            activity = startActivitySync(new Intent(Intent.ACTION_MAIN)
                .setClassName("au.datacube.app","au.datacube.app.MainActivity")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            Object provider = singleton("AdProvider");
            Object adapter = call(provider, "prepare", Activity.class, activity);
            if (adapter == null) throw new IllegalStateException("Initialization failed");
            note("READY");
            for (String slot : new String[]{"HOME","DOCUMENT_OVERVIEW","SETTINGS"}) {
                try { nativeAd(adapter, slot); }
                catch (Exception e) { note(slot + " " + e.getClass().getSimpleName()); }
            }
            for (String method : new String[]{"loadReward","loadWelcome"}) {
                try {
                    Object ad = call(provider, method, Activity.class, activity);
                    note(method + (ad == null ? " UNAVAILABLE" : " LOADED"));
                } catch (Exception e) { note(method + " " + e.getClass().getSimpleName()); }
            }
            Object trace = singleton("DeliveryTrace");
            note((String) trace.getClass().getMethod("snapshot").invoke(trace));
            code = Activity.RESULT_OK;
        } catch (Throwable e) {
            while (e.getCause() != null) e = e.getCause();
            note("FAILED " + e.getClass().getName() + " " + e.getStackTrace()[0]);
        } finally {
            try { testAds(false); note("TEST_MODE_OFF"); }
            catch (Exception ignored) { code = Activity.RESULT_CANCELED; }
            Bundle out = new Bundle();
            out.putString("summary", report.toString());
            finish(code, out);
        }
    }
}
