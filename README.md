# 微信 AI（wxai）

让 AI 通过**你自己的微信小号**在微信里跟你聊天。

App 装在安卓手机上，启动后对着微信「读屏 → 理解 → 打字/发语音」，不需要 root，不需要电脑挂机（语音合成除外）。你在微信里说话，AI 就在微信里回你，跟真人聊天一样。

> 现状：文字收发链路稳定可用；语音回复需要另配一台装了 VoiceStudio 的电脑 + USB 声卡回环，细节见 [docs/VOICE.md](docs/VOICE.md)。

---

## 它解决什么问题

现在的大模型只能在它自己的 App 里聊。这个项目把 AI 塞进微信：AI 的回复真的从你的微信小号发出去，出现在和对方的聊天窗口里。

因为主要用途是「跟自己聊」，所以它支持手机常亮、微信在前台、自动收发。

## 架构

```
┌──────────────────────────── 手机（安卓，免 root） ───────────────────────────┐
│  wxai App                                                                  │
│   ├─ Shell：内置 ADB 客户端，连本机「无线调试」端口（127.0.0.1）              │
│   ├─ ScreenChat：screencap 截屏 → ML Kit 中文 OCR → 还原气泡/输入框          │
│   ├─ RunnerService：前台服务 + WakeLock，1.5s/30s 两档轮询聊天页             │
│   ├─ TypeIme：自建输入法，逐字 commitText（对方能看到「正在输入」）           │
│   ├─ VoiceSender：切到「按住 说话」→ 长按 → 播放 wav → 松手                  │
│   └─ VoiceRead：长按对方语音气泡 → 点「转文字」→ OCR 识别结果                │
│                                                                            │
│        微信（小号） ← input tap/swipe + adb shell                          │
└────────────────────────────────────────────────────────────────────────────┘
                    │  HTTP（同一局域网 / 电脑热点）
                    ▼
┌──────────────────── 电脑（可选，语音合成） ────────────────────┐
│  wx-voice-warm.py  :3910   /say(文本) → audio/wav              │
│    └─ 常驻 VoiceStudio sidecar（OmniVoice，零样本音色克隆）     │
│  播放 → USB 声卡耳机口 → 3.5mm 对录线 → 声卡麦克风口 → 手机     │
└────────────────────────────────────────────────────────────────┘
```

关键点：微信 8.0.x 把整个窗口从无障碍树里摘掉了（实测同一时刻桌面能 dump 到 32KB 节点，微信页面只有 407 字节空节点），所以**任何按控件操作的方案对微信都无效**。本项目改走「截屏 + OCR + shell 输入」，这也是它不需要 root 的原因。

## 目录

```
android/      主 App（Kotlin，versionName 7.35）
voice-test/   语音发送的独立试验 App（只用来验证「按住说话 + 放音」链路）
voice/        PC 端常驻合成服务 wx-voice-warm.py（接 VoiceStudio）
docs/         架构与语音部署细节
```

## 快速开始

### 1. 装 App

要求：Android 8.0+（minSdk 26）、已登录的微信（建议小号）、能打开「开发者选项 → 无线调试」。

```bash
# 用 Android Studio 打开 android/，或用命令行
cd android
./gradlew :app:assembleDebug        # Windows: gradlew.bat :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

首次启动按引导走五步：通知权限 → 无障碍服务 → 连接本机（无线调试配对）→ 后台白名单 → 屏幕常亮。

> 配对最省事的办法：在电脑上 `adb pair <手机IP>:<端口>` 一次，然后把电脑的 `~/.android/adbkey` 导入 App（引导页有入口）；这样以后不用再输配对码。

### 2. 配模型

设置 → 接口：填 OpenAI 兼容的 `base_url`、`model`、`api_key`（任何兼容 `/chat/completions` 的服务都行）。

设置 → 人格：写人设；设置 → 自动回复：白名单（**留空 = 所有会话都回，包括群聊，慎用**）、最小间隔、语音开关。

### 3. 语音（可选）

见 [docs/VOICE.md](docs/VOICE.md)：装 VoiceStudio → 下载 OmniVoice 模型 → 跑 `voice/wx-voice-warm.py` → 手机填电脑地址 → USB 声卡回环。

## 已知限制

- **重启手机后要手动重开「无线调试」**（Android 安全设计），否则引擎不工作。
- 微信改版可能让 OCR 布局判断失效，需要跟着调。
- 群聊目前按会话标题判断，无法区分群里是谁在说话。
- 语音回复必须外接 USB 声卡做线路回环；只靠手机外放会吵，且入耳式耳机自回环只有 6–8dB，不成立。
- 语音合成依赖 VoiceStudio（AGPL-3.0）与 OmniVoice（CC-BY-NC），**商用/分发前请自行确认许可**。

## 许可

GPL-3.0（因为依赖 `libadb-android`，其为 GPL-3.0）。见 [LICENSE](LICENSE)。