package com.jingjing.doorbell;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

/** 门铃开关页：申请麦克风权限后拉起常驻监听服务，然后自己退出。 */
public class DoorbellActivity extends Activity {
    private static final int REQ = 7101;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        List<String> need = new ArrayList<String>();
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            need.add(Manifest.permission.RECORD_AUDIO);
        }
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED) {
            need.add("android.permission.POST_NOTIFICATIONS");
        }
        if (!need.isEmpty()) {
            requestPermissions(need.toArray(new String[0]), REQ);
        } else {
            startDoorbell();
        }
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] perms, int[] grants) {
        if (req != REQ) return;
        boolean audioOk = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
        if (audioOk) {
            startDoorbell();
        } else {
            Toast.makeText(this, "需要麦克风权限才能听「鲸鲸」哦", Toast.LENGTH_LONG).show();
            finish();
        }
    }

    private void startDoorbell() {
        getSharedPreferences("jingjing_doorbell", MODE_PRIVATE)
                .edit().putBoolean("enabled", true).apply();
        DoorbellService.startQuietly(this);
        Toast.makeText(this, "语音唤醒已打开，喊「鲸鲸」试试～", Toast.LENGTH_LONG).show();
        finish();
    }
}
