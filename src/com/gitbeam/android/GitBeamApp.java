package com.gitbeam.android;

import android.app.Application;
import android.os.Environment;
import android.util.Log;

import androidx.appcompat.app.AppCompatDelegate;

import java.io.File;
import java.io.FileWriter;
import java.io.PrintWriter;
import java.io.StringWriter;

/** Applies the persisted light/dark choice and records crashes for diagnosis. */
public class GitBeamApp extends Application {

    @Override
    public void onCreate() {
        super.onCreate();
        installCrashLogger();
        AppCompatDelegate.setDefaultNightMode(nightMode(new Prefs(this).theme()));
    }

    private void installCrashLogger() {
        final Thread.UncaughtExceptionHandler previous =
                Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, error) -> {
            StringWriter stack = new StringWriter();
            error.printStackTrace(new PrintWriter(stack));
            writeCrash(stack.toString());
            if (previous != null) {
                previous.uncaughtException(thread, error);
            }
        });
    }

    private void writeCrash(String text) {
        try {
            File publicDir = new File(Environment.getExternalStorageDirectory(),
                    "Download/OpenCode");
            File file = new File(publicDir, "crash.log");
            FileWriter writer = new FileWriter(file, false);
            writer.write(text);
            writer.close();
            return;
        } catch (Throwable ignored) {
            // Scoped storage may block public writes; try the app-private directory.
        }
        try {
            File file = new File(getFilesDir(), "crash.log");
            FileWriter writer = new FileWriter(file, false);
            writer.write(text);
            writer.close();
        } catch (Throwable ignored) {
            Log.e("GitBeam", "cannot record crash", ignored);
        }
    }

    static int nightMode(int theme) {
        switch (theme) {
            case Prefs.THEME_LIGHT:
                return AppCompatDelegate.MODE_NIGHT_NO;
            case Prefs.THEME_DARK:
                return AppCompatDelegate.MODE_NIGHT_YES;
            default:
                return AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM;
        }
    }
}
