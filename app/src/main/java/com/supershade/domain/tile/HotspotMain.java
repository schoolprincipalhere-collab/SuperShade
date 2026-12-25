package com.supershade.domain.tile;

import android.annotation.SuppressLint;
import android.content.AttributionSource;
import android.content.Context;
import android.content.ContextWrapper;
import android.os.Build;
import android.os.IBinder;
import android.os.Looper;

import androidx.annotation.Keep;
import androidx.annotation.RequiresApi;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

/**
 * Small command-line program that switches the phone's own hotspot on or off.
 *
 * Android has no shell command for this and normal apps may not do it, so the hotspot tile runs this
 * through Shizuku: CLASSPATH=our.apk app_process / com.supershade.domain.tile.HotspotMain on|off
 * Exit code 0 means it worked.
 */
@Keep
@SuppressLint({"PrivateApi", "DiscouragedPrivateApi", "BlockedPrivateApi", "SoonBlockedPrivateApi"})
public final class HotspotMain {

    private static final int TETHERING_WIFI = 0;
    private static final String SHELL = "com.android.shell";

    private HotspotMain() {
    }

    public static void main(String[] args) {
        int code = 1;
        try {
            boolean on = args.length > 0 && "on".equals(args[0]);
            Looper.prepareMainLooper();
            code = switchHotspot(on) ? 0 : 1;
        } catch (Throwable t) {
            t.printStackTrace();
        }
        System.exit(code);
    }

    private static boolean switchHotspot(boolean on) throws Exception {
        Class<?> managerClass = Class.forName("android.net.TetheringManager");
        Supplier<IBinder> service = () -> {
            try {
                return (IBinder) Class.forName("android.os.ServiceManager")
                        .getMethod("getService", String.class)
                        .invoke(null, "tethering");
            } catch (Exception e) {
                return null;
            }
        };
        Object manager = managerClass
                .getConstructor(Context.class, Supplier.class)
                .newInstance(new ShellContext(systemContext()), service);

        if (!on) {
            managerClass.getMethod("stopTethering", int.class).invoke(manager, TETHERING_WIFI);
            // The request is sent in the background, so let it leave before this program ends.
            Thread.sleep(1200L);
            return true;
        }

        Class<?> callbackClass = Class.forName("android.net.TetheringManager$StartTetheringCallback");
        CountDownLatch done = new CountDownLatch(1);
        AtomicBoolean started = new AtomicBoolean(false);
        InvocationHandler handler = (proxy, method, params) -> {
            switch (method.getName()) {
                case "onTetheringStarted":
                    started.set(true);
                    done.countDown();
                    return null;
                case "onTetheringFailed":
                    done.countDown();
                    return null;
                case "hashCode":
                    return System.identityHashCode(proxy);
                case "equals":
                    return proxy == params[0];
                case "toString":
                    return "HotspotCallback";
                default:
                    return null;
            }
        };
        Object callback = Proxy.newProxyInstance(
                HotspotMain.class.getClassLoader(), new Class<?>[]{callbackClass}, handler);
        Executor direct = Runnable::run;
        managerClass
                .getMethod("startTethering", int.class, Executor.class, callbackClass)
                .invoke(manager, TETHERING_WIFI, direct, callback);
        return done.await(8L, TimeUnit.SECONDS) && started.get();
    }

    private static Context systemContext() throws Exception {
        Class<?> threadClass = Class.forName("android.app.ActivityThread");
        Constructor<?> constructor = threadClass.getDeclaredConstructor();
        constructor.setAccessible(true);
        Object thread = constructor.newInstance();
        Field current = threadClass.getDeclaredField("sCurrentActivityThread");
        current.setAccessible(true);
        current.set(null, thread);
        Field isSystem = threadClass.getDeclaredField("mSystemThread");
        isSystem.setAccessible(true);
        isSystem.setBoolean(thread, true);
        Method getContext = threadClass.getDeclaredMethod("getSystemContext");
        getContext.setAccessible(true);
        return (Context) getContext.invoke(thread);
    }

    /** This program runs as the shell user, so it has to call itself the shell package. */
    private static final class ShellContext extends ContextWrapper {
        ShellContext(Context base) {
            super(base);
        }

        @Override
        public String getPackageName() {
            return SHELL;
        }

        @Override
        public String getOpPackageName() {
            return SHELL;
        }

        @RequiresApi(Build.VERSION_CODES.S)
        @Override
        public AttributionSource getAttributionSource() {
            return new AttributionSource.Builder(android.os.Process.myUid()).setPackageName(SHELL).build();
        }

        @Override
        public Context getApplicationContext() {
            return this;
        }
    }
}
