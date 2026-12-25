import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

/// 语音唤醒设置页。
/// 构建时请把这里的标准 Material 组件替换成工程现成的设置组件
/// （分组卡片 / SettingsTile / AppIcons），与设置 › 通用视觉完全一致。
class VoiceWakeSettingsScreen extends StatefulWidget {
  const VoiceWakeSettingsScreen({super.key});

  @override
  State<VoiceWakeSettingsScreen> createState() => _VoiceWakeSettingsScreenState();
}

class _Voice {
  const _Voice(this.id, this.name, this.desc);
  final String id;
  final String name;
  final String desc;
}

const _voices = <_Voice>[
  _Voice('xiaoxuan', '晓萱', '温柔女声'),
  _Voice('yunxi', '云希', '清爽男声'),
  _Voice('xiaojing', '小鲸', '活泼可爱'),
  _Voice('dafeiyu', '大肥鱼', '憨厚低音'),
  _Voice('guanjia', '管家', '沉稳可靠'),
];

class _VoiceWakeSettingsScreenState extends State<VoiceWakeSettingsScreen> {
  static const _channel = MethodChannel('jingjing/doorbell');

  bool _enabled = false;
  bool _hasMic = false;
  String _wakeWord = '鲸鲸';
  String _voiceId = 'xiaoxuan';
  String _replyText = '我在，主人';
  String _sensitivity = 'standard';

  @override
  void initState() {
    super.initState();
    unawaited(_load());
  }

  Future<void> _load() async {
    try {
      final cfg = await _channel.invokeMapMethod<String, Object?>('getConfig');
      if (!mounted || cfg == null) return;
      setState(() {
        _enabled = cfg['enabled'] == true;
        _hasMic = cfg['hasMic'] == true;
        _wakeWord = (cfg['wakeWord'] as String?) ?? _wakeWord;
        _voiceId = (cfg['voiceId'] as String?) ?? _voiceId;
        _replyText = (cfg['replyText'] as String?) ?? _replyText;
        _sensitivity = (cfg['sensitivity'] as String?) ?? _sensitivity;
      });
    } on PlatformException {
      // 原生侧未就绪时保持默认值
    }
  }

  Future<void> _save() async {
    await _channel.invokeMethod<void>('setConfig', <String, Object?>{
      'enabled': _enabled,
      'wakeWord': _wakeWord,
      'voiceId': _voiceId,
      'replyText': _replyText,
      'sensitivity': _sensitivity,
    });
  }

  Future<void> _editText({
    required String title,
    required String initial,
    required ValueChanged<String> onDone,
  }) async {
    final controller = TextEditingController(text: initial);
    final value = await showDialog<String>(
      context: context,
      builder: (context) => AlertDialog(
        title: Text(title),
        content: TextField(controller: controller, autofocus: true),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(context),
            child: const Text('取消'),
          ),
          TextButton(
            onPressed: () => Navigator.pop(context, controller.text.trim()),
            child: const Text('保存'),
          ),
        ],
      ),
    );
    if (value != null && value.isNotEmpty) {
      setState(() => onDone(value));
      await _save();
    }
  }

  @override
  Widget build(BuildContext context) {
    final voice = _voices.firstWhere(
      (v) => v.id == _voiceId,
      orElse: () => _voices.first,
    );
    return Scaffold(
      appBar: AppBar(title: const Text('语音唤醒')),
      body: ListView(
        children: [
          SwitchListTile(
            title: const Text('语音唤醒'),
            subtitle: Text(
              !_hasMic
                  ? '未授权麦克风'
                  : _enabled
                      ? '已开启，喊「$_wakeWord」唤醒'
                      : '已关闭',
            ),
            value: _enabled,
            onChanged: (v) async {
              setState(() => _enabled = v);
              if (v && !_hasMic) {
                await _channel.invokeMethod<void>('openPermission');
              }
              await _save();
              await _load();
            },
          ),
          const Divider(height: 1),
          ListTile(
            title: const Text('唤醒词'),
            subtitle: Text('喊「$_wakeWord」'),
            trailing: const Icon(Icons.chevron_right),
            onTap: () => _editText(
              title: '自定义唤醒词',
              initial: _wakeWord,
              onDone: (v) => _wakeWord = v,
            ),
          ),
          ListTile(
            title: const Text('回应音色'),
            subtitle: Text('${voice.name} · ${voice.desc}'),
            trailing: const Icon(Icons.chevron_right),
            onTap: () => Navigator.push(
              context,
              MaterialPageRoute<void>(
                builder: (_) => _VoiceStoreScreen(
                  currentId: _voiceId,
                  onPick: (id) async {
                    setState(() => _voiceId = id);
                    await _save();
                  },
                ),
              ),
            ),
          ),
          ListTile(
            title: const Text('回应语'),
            subtitle: Text(_replyText),
            trailing: const Icon(Icons.chevron_right),
            onTap: () => _editText(
              title: '自定义回应语',
              initial: _replyText,
              onDone: (v) => _replyText = v,
            ),
          ),
          ListTile(
            title: const Text('灵敏度'),
            subtitle: Text(
              switch (_sensitivity) {
                'low' => '低（少误触发）',
                'high' => '高（更容易喊醒）',
                _ => '标准',
              },
            ),
            trailing: const Icon(Icons.chevron_right),
            onTap: () async {
              final picked = await showModalBottomSheet<String>(
                context: context,
                builder: (context) => SafeArea(
                  child: Column(
                    mainAxisSize: MainAxisSize.min,
                    children: [
                      for (final (value, label) in const [
                        ('low', '低（少误触发）'),
                        ('standard', '标准'),
                        ('high', '高（更容易喊醒）'),
                      ])
                        ListTile(
                          title: Text(label),
                          trailing: _sensitivity == value
                              ? const Icon(Icons.check)
                              : null,
                          onTap: () => Navigator.pop(context, value),
                        ),
                    ],
                  ),
                ),
              );
              if (picked != null) {
                setState(() => _sensitivity = picked);
                await _save();
              }
            },
          ),
          const Divider(height: 1),
          ListTile(
            title: const Text('试一试'),
            subtitle: const Text('播放一次回应'),
            trailing: const Icon(Icons.play_arrow),
            onTap: () => _channel.invokeMethod<void>(
              'previewVoice',
              <String, Object?>{'voiceId': _voiceId},
            ),
          ),
          const Padding(
            padding: EdgeInsets.all(16),
            child: Text(
              '唤醒识别在手机本地离线完成，录音不会上传。'
              '常驻监听会增加一些耗电；锁屏唤醒可能需要在系统设置里允许后台弹出。',
            ),
          ),
        ],
      ),
    );
  }
}

/// 音色商店（第一期：内置音色，点选试听并生效；
/// 第二期在此接 GitHub Release 音色包下载）。
class _VoiceStoreScreen extends StatelessWidget {
  const _VoiceStoreScreen({required this.currentId, required this.onPick});

  final String currentId;
  final ValueChanged<String> onPick;

  @override
  Widget build(BuildContext context) {
    const channel = MethodChannel('jingjing/doorbell');
    return Scaffold(
      appBar: AppBar(title: const Text('音色商店')),
      body: ListView.builder(
        itemCount: _voices.length,
        itemBuilder: (context, i) {
          final v = _voices[i];
          final selected = v.id == currentId;
          return ListTile(
            leading: CircleAvatar(child: Text(v.name.characters.first)),
            title: Text(v.name),
            subtitle: Text(v.desc),
            trailing: Row(
              mainAxisSize: MainAxisSize.min,
              children: [
                IconButton(
                  icon: const Icon(Icons.play_arrow),
                  onPressed: () => channel.invokeMethod<void>(
                    'previewVoice',
                    <String, Object?>{'voiceId': v.id},
                  ),
                ),
                if (selected)
                  const Icon(Icons.check_circle)
                else
                  TextButton(
                    onPressed: () {
                      onPick(v.id);
                      Navigator.pop(context);
                    },
                    child: const Text('使用'),
                  ),
              ],
            ),
          );
        },
      ),
    );
  }
}
