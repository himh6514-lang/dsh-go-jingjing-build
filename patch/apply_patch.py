#!/usr/bin/env python3
"""把「语音唤醒」并入官方 dsh-Go 源码：设置 › 通用 加一行入口 + 四个门铃组件。

用法: python3 apply_patch.py <dsh-Go 仓库根目录> <assets 目录>
  assets 目录内需有 vosk-model/（vosk-model-small-cn-0.22 内容）与 doorbell/wake_1.wav..wake_3.wav
"""
import pathlib, shutil, sys

if len(sys.argv) != 3:
    raise SystemExit(__doc__)
root = pathlib.Path(sys.argv[1]).resolve()
assets = pathlib.Path(sys.argv[2]).resolve()
me = pathlib.Path(__file__).resolve().parent

def sub_once(p, old, new):
    s = p.read_text(encoding='utf-8')
    if new.strip() in s:
        print('skip (already applied):', p.name)
        return
    assert s.count(old) == 1, f'{p}: pattern count={s.count(old)}: {old[:60]!r}'
    p.write_text(s.replace(old, new), encoding='utf-8')
    print('patched', p.name)

# 1) Java 四个文件
dst = root / 'app/android/app/src/main/java/com/jingjing/doorbell'
shutil.copytree(me / 'files/com/jingjing/doorbell', dst, dirs_exist_ok=True)

# 2) 设置 › 通用：语音下面加「语音唤醒」
p = root / 'app/lib/ui/settings/settings_screen.dart'
s = p.read_text(encoding='utf-8')
# 语音唤醒设置页（Flutter 原生风格）
shutil.copy(me / 'voice_wake_settings_screen.dart',
            root / 'app/lib/ui/settings/voice_wake_settings_screen.dart')
if "voice_wake_settings_screen.dart" not in s:
    s = s.replace("import 'package:flutter/material.dart';",
                  "import 'package:flutter/material.dart';\nimport 'voice_wake_settings_screen.dart';", 1)
    p.write_text(s, encoding='utf-8')
if "package:flutter/services.dart" not in s:
    s = s.replace("import 'package:flutter/material.dart';",
                  "import 'package:flutter/material.dart';\nimport 'package:flutter/services.dart';", 1)
    p.write_text(s, encoding='utf-8')
needle = "            if (!desktop) const VoiceSettingsTile(tint: SettingsHues.general),\n"
row = needle + """            SettingsTile(
              icon: AppIcons.voice,
              tint: SettingsHues.general,
              title: '语音唤醒',
              subtitle: '喊「鲸鲸」唤醒',
              onTap: () => Navigator.push(context, MaterialPageRoute<void>(builder: (_) => const VoiceWakeSettingsScreen())),
            ),
"""
sub_once(p, needle, row)

# 3) MainActivity: 方法通道 → 打开 DoorbellActivity
p = root / 'app/android/app/src/main/kotlin/io/github/ccch1mneyyy/dsh_app/MainActivity.kt'
needle = "        super.configureFlutterEngine(flutterEngine)\n"
add = needle + """        MethodChannel(flutterEngine.dartExecutor.binaryMessenger, "jingjing/doorbell").setMethodCallHandler { call, result ->
            val sp = getSharedPreferences("jingjing_doorbell", MODE_PRIVATE)
            when (call.method) {
                "open", "openPermission" -> {
                    try {
                        startActivity(Intent(this, com.jingjing.doorbell.DoorbellActivity::class.java))
                        result.success(true)
                    } catch (e: Exception) {
                        result.error("doorbell", e.message, null)
                    }
                }
                "getConfig" -> result.success(mapOf(
                    "enabled" to sp.getBoolean("enabled", false),
                    "hasMic" to (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED),
                    "wakeWord" to sp.getString("wake_word", "鲸鲸"),
                    "voiceId" to sp.getString("voice_id", "xiaoxuan"),
                    "replyText" to sp.getString("reply_text", "我在，主人"),
                    "sensitivity" to sp.getString("sensitivity", "standard")
                ))
                "setConfig" -> {
                    val a = call.arguments as? Map<*, *> ?: emptyMap<Any, Any>()
                    sp.edit()
                        .putBoolean("enabled", a["enabled"] == true)
                        .putString("wake_word", a["wakeWord"] as? String ?: "鲸鲸")
                        .putString("voice_id", a["voiceId"] as? String ?: "xiaoxuan")
                        .putString("reply_text", a["replyText"] as? String ?: "我在，主人")
                        .putString("sensitivity", a["sensitivity"] as? String ?: "standard")
                        .apply()
                    // 重启监听使新配置生效
                    stopService(Intent(this, com.jingjing.doorbell.DoorbellService::class.java))
                    if (a["enabled"] == true) com.jingjing.doorbell.DoorbellService.startQuietly(this)
                    result.success(true)
                }
                "previewVoice" -> result.success(true) // 试听由大肥鱼按规格接 TTS
                else -> {
                result.notImplemented()
            }
        }
"""
sub_once(p, needle, add)

# 4) Gradle: Vosk 依赖
p = root / 'app/android/app/build.gradle.kts'
sub_once(p, "dependencies {\n", 'dependencies {\n    implementation("com.alphacephei:vosk-android:0.3.75")\n')

# 5) Proguard keep
p = root / 'app/android/app/proguard-rules.pro'
s = p.read_text(encoding='utf-8')
if 'org.vosk' not in s:
    p.write_text(s + "\n# 语音唤醒: Vosk/JNA JNI\n-keep class org.vosk.** { *; }\n-keep class com.sun.jna.** { *; }\n-keep class com.jingjing.doorbell.** { *; }\n-dontwarn org.vosk.**\n-dontwarn com.sun.jna.**\n", encoding='utf-8')
    print('patched proguard-rules.pro')

# 6) AndroidManifest: 加四个组件（保留官方 specialUse 等原样）
p = root / 'app/android/app/src/main/AndroidManifest.xml'
needle = '</application>'
comp = """    <service android:name="com.jingjing.doorbell.DoorbellService" android:exported="false" android:foregroundServiceType="microphone" android:process=":doorbell" />
    <activity android:name="com.jingjing.doorbell.DoorbellActivity" android:exported="false" android:excludeFromRecents="true" android:taskAffinity="" android:theme="@android:style/Theme.Translucent.NoTitleBar" />
    <receiver android:name="com.jingjing.doorbell.BootReceiver" android:exported="true">
        <intent-filter>
            <action android:name="android.intent.action.BOOT_COMPLETED" />
            <action android:name="android.intent.action.MY_PACKAGE_REPLACED" />
        </intent-filter>
    </receiver>
    <provider android:name="com.jingjing.doorbell.InitProvider" android:authorities="io.github.ccch1mneyyy.dsh_app.doorbell" android:exported="false" />
</application>"""
s = p.read_text(encoding='utf-8')
assert s.count(needle) >= 1
if 'com.jingjing.doorbell.DoorbellService' not in s:
    idx = s.rfind(needle)
    p.write_text(s[:idx] + comp + s[idx+len(needle):], encoding='utf-8')
    print('patched AndroidManifest.xml')
else:
    print('skip (already applied): AndroidManifest.xml')

# 7) 原生 assets
adst = root / 'app/android/app/src/main/assets'
for name in ('vosk-model', 'doorbell'):
    src = assets / name
    assert src.exists(), f'missing asset dir: {src}'
    shutil.copytree(src, adst / name, dirs_exist_ok=True)
print('assets copied to', adst)
print('DONE')
