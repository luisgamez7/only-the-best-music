package com.otbm.music;

import android.os.Handler;
import android.os.Looper;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Pools acotados de hilos para evitar tormentas de threads y leaks (v3.8).
 */
public final class AppExecutors {
    private static final ExecutorService IO = Executors.newFixedThreadPool(3);
    private static final ExecutorService CPU = Executors.newFixedThreadPool(2);
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private AppExecutors() {}

    public static void io(Runnable r) {
        if (r != null) IO.execute(r);
    }

    public static void cpu(Runnable r) {
        if (r != null) CPU.execute(r);
    }

    public static void main(Runnable r) {
        if (r == null) return;
        if (Looper.myLooper() == Looper.getMainLooper()) {
            r.run();
        } else {
            MAIN.post(r);
        }
    }
}
