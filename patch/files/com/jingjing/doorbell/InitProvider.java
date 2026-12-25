package com.jingjing.doorbell;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

/** 不增加桌面入口：DSH Go 进程启动时对齐麦克风权限并拉起门铃服务。 */
public class InitProvider extends ContentProvider {
    @Override
    public boolean onCreate() {
        final Context ctx = getContext();
        if (ctx == null) return true;
        try {
            boolean hasMic = ctx.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
                    == PackageManager.PERMISSION_GRANTED;
            boolean enabled = ctx.getSharedPreferences("jingjing_doorbell", Context.MODE_PRIVATE)
                    .getBoolean("enabled", false);
            // Only auto-start after the user explicitly enabled the doorbell.
            // Never pop the permission page during first-run runtime setup.
            if (hasMic && enabled) {
                Handler h = new Handler(Looper.getMainLooper());
                h.postDelayed(new Runnable() {
                    @Override public void run() { DoorbellService.startQuietly(ctx); }
                }, 15000);
            }
        } catch (Throwable ignored) {}
        return true;
    }

    @Override public Cursor query(Uri u, String[] p, String s, String[] a, String o) { return null; }
    @Override public String getType(Uri u) { return null; }
    @Override public Uri insert(Uri u, ContentValues v) { return null; }
    @Override public int delete(Uri u, String s, String[] a) { return 0; }
    @Override public int update(Uri u, ContentValues v, String s, String[] a) { return 0; }
}
