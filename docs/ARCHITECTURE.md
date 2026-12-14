# 引擎是怎么工作的

## 为什么不用无障碍

微信 8.0.x 把窗口从 AccessibilityService 的树里摘掉了：同一时刻桌面的 `uiautomator dump` 有 32KB 节点，微信页面只有 407 字节的空节点（`bounds="[0,0][0,0]"`）。所以「按控件 id 点按钮」对微信彻底无效。

微信仍然吃 shell 输入：`input tap/swipe/keyevent`、`screencap`、`am start`。于是整个引擎走：

```
screencap -p  →  Bitmap  →  ML Kit 中文 OCR  →  按位置分左右气泡  →  决定要不要回
                                                        ↓
                                        自建输入法逐字 commitText  →  keyevent 66 发送
```

## 权限与连接

App 内置了一个 ADB 客户端（`libadb-android`），连的是**手机自己**的 adbd：

- 无线调试打开后，adbd 在 `127.0.0.1:随机端口` 监听；App 用 mDNS 发现端口，用 App 自己生成的密钥 RSA 认证。
- 也可以用电脑 `adb pair` 一次，再把电脑的 `adbkey/adbcert` 导入 App（设置 → 连接手机 → 导入），以后免配对。
- 所有 shell 命令都走 `shell:` 流式通道，结尾打一个 `__WXDONE__` 标记，避免读到半截。

## 轮询与判定

`RunnerService` 是前台服务 + WakeLock，循环 tick：

| 状态 | 间隔 |
|---|---|
| 刚收发过（90 秒窗口内） | 1.5 秒 |
| 长时间没消息 | `heartbeat_sec`（默认 30 秒） |

每一 tick：

1. 截屏 → OCR，得到标题、气泡列表（左右按绿色/白色气泡和文字对齐判断）、输入栏文字。
2. 找「最后一条对方消息」，和本地记的 `lastKey` 比：
   - 对方条数比已回条数多 → 有新消息；
   - 或正文归一化后变了 → 有新消息；
   - 否则跳过（并检查是否还欠着没回的）。
3. 白名单、最小间隔、连发合并、失败重试（最多 3 次，复用上一次想好的回复）。
4. 打字前先点输入框、敲两下，占住「对方正在输入…」；然后调模型（30 秒超时）。
5. 发送：先 `keyevent 4` 收掉输入法窗口、重新点开输入框、再 `keyevent 66`；发送后回读整屏文字确认。
6. 只有确认发出才记账；失败会在下一轮重试，不会静默接受。

## 语音

- 回复文本交给 `PcVoice` → `POST http://<电脑>:3910/say` → 拿 wav → 切到微信语音模式 → 长按播放 → 松手。
- 播放走 USB 声卡，声音经对录线直接进声卡麦克风口，手机麦克风收到的是线路信号，微信那边就是一条正常语音。
- 详细部署见 [VOICE.md](VOICE.md)。

## 踩过的坑（改代码前先读）

- **微信不认瞬时 tap**：点输入框要用 `input swipe x y x y 90`。
- **`input text` 不支持中文** → 自建输入法。
- **`keyevent 66` 会被输入法吞**：发送前要先收起 IME 再重开输入框。
- **分身（多用户 u999）**：`run-as` 默认落在 user 0，改不到分身的 shared_prefs，所以有了 `SETPREF` 广播。
- **HyperOS 拦后台广播**：`am broadcast` 必须带 `--receiver-foreground --allow-background-activity-starts`。
- **HyperOS 会关无线调试**，重启后要手动打开。