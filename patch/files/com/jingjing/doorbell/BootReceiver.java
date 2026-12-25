package com.jingjing.doorbell;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;

/** 开机/更新后恢复门铃监听（仅当麦克风权限已授）。 */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null) return;
        try {
            boolean enabled = context.getSharedPreferences("jingjing_doorbell", Context.MODE_PRIVATE)
                    .getBoolean("enabled", false);
            if (enabled && context.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
                    == PackageManager.PERMISSION_GRANTED) {
                DoorbellService.startQuietly(context);
            }
        } catch (Throwable ignored) {}
    }
}
