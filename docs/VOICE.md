# 本地语音：从文字到微信语音

目标：AI 想的回复，用你克隆的音色念出来，从微信发一条**真语音**出去，而且手机不响、不吵人。

链路：

```
App 回复文本 → HTTP :3910/say → wx-voice-warm.py → 常驻 OmniVoice sidecar → wav
wav → 手机扬声器(USB 声卡) → 3.5mm 对录线 → 声卡麦克风口 → 手机麦克风 → 微信「按住说话」
```

## 1. 装 VoiceStudio（提供模型与引擎）

VoiceStudio 是第三方开源应用（AGPL-3.0），负责下模型、跑推理。我们只用它的引擎，不用它的界面合成（它每次请求都重载模型，一句要 30–100 秒）。

- 下载：<https://github.com/debpalash/VoiceStudio/releases>（Windows 安装包）
- 安装到非系统盘：`VoiceStudio-<ver>-win-x64.exe /S /D=D:\VoiceStudio\App`
- 模型缓存**默认会写 C 盘**。原因是 `backend/core/config.py`：Windows 上没有设 `HF_HOME` 时会强制把 `HF_HUB_CACHE` 指到 `%LOCALAPPDATA%\OmniVoice\hf_cache`。所以启动时必须带环境变量：

```bat
set OMNIVOICE_DATA_DIR=D:\VoiceStudio\data
set OMNIVOICE_CACHE_DIR=D:\VoiceStudio\data\models
set HF_HOME=D:\VoiceStudio\data\models
set HF_HUB_CACHE=D:\VoiceStudio\data\models
start "" "D:\VoiceStudio\App\VoiceStudio.exe" --user-data-dir=D:\VoiceStudio\data
```

启动后用 `GET http://127.0.0.1:3900/models` 确认 `hf_cache_dir` 在 D 盘，再下 OmniVoice（约 2.4GB）。OmniVoice 是 CC-BY-NC 许可，界面里要手动点接受。

## 2. 准备参考音色

零样本克隆需要两样东西：

- `refs/xxx.wav`：**3–10 秒**、单声道、尽量干净的一段人声（太长会报 `clone_ref_too_long`）
- `refs/xxx.txt`：这段音频的**逐字**文本（UTF-8，无 BOM）

> 这一步最容易翻车：文本和音频对不上，合成就会退化成 1–2 秒的噪音，听起来像「模型坏了」。本项目就踩过——参考文本被误写成一段报错 JSON，排查了很久。

## 3. 跑常驻服务

```bash
pip install -r voice/requirements.txt   # 只需要标准库，实际无第三方依赖
python voice/wx-voice-warm.py --port 3910
```

它会：

- 用 VoiceStudio 自带的 sidecar（`backend/engines/omnivoice_subprocess/main.py`）常驻加载模型，避免每次重载；
- 暴露 `GET /health`、`GET|POST /say`（文本 → `audio/wav`）、`GET /app.apk`；
- 首次冷启动约 30–45 秒，之后每句 **1–2 秒**；
- 带文本哈希缓存，重复句子直接命中。

环境变量：

| 变量 | 默认 | 说明 |
|---|---|---|
| `WX_REF_WAV` | `refs/xiamo_A.wav` | 参考音频 |
| `WX_REF_TXT` | `refs/xiamo_A.txt` | 参考文本 |
| `WX_SPEED` | `1.1` | 语速，1.0 是原速 |

WAV 是 24kHz 单声道 PCM。

## 4. 手机侧

1. 手机与电脑同一局域网（或电脑开热点）。
2. App → 设置 → 自动回复 → 「回复形式」选「短句发语音」，填电脑地址（如 `http://192.168.137.1:3910`）。留空会依次尝试 `127.0.0.1`、`192.168.137.1`、`172.26.50.219`。
3. 防火墙放行 3910（管理员 PowerShell）：

```powershell
New-NetFirewallRule -DisplayName "WXVoice 3910" -Direction Inbound -Protocol TCP -LocalPort 3910 -Action Allow
```

## 5. USB 声卡回环（关键硬件）

手机只有一个 USB-C 口，所以声卡和手机之间用「耳机孔 + 麦克风口」两条线接：

```
USB 声卡 ── 耳机孔 ──3.5mm 对录线── 手机（Type-C 转 3.5mm）
        └─ 麦克风口 ──3.5mm 对录线── 手机（同上，二选一）
```

准确接法取决于声卡：把**声卡的耳机输出**接到**声卡的麦克风输入**，手机通过 Type-C 声卡同时充当播放与录音设备。判断标准只有一个：App 里「回声自检」的余量。

- 余量 ≥ 12dB：线路通，可以发语音。
- 余量 6–8dB：这是「耳机塞在耳朵里、耳机麦在耳外」的声学泄漏，不是线路，发出去是空语音。
- App 的 `loopbackReady()` 会检查输出设备里有没有 USB/3.5mm 耳机；没有就自动退回打字。

## 6. 排错

| 现象 | 原因 |
|---|---|
| 每句 30–100 秒 | 走了 VoiceStudio 的 `/generate`（每次重载模型），要用 `wx-voice-warm.py` |
| 合成只有 1–2 秒噪声 | 参考文本和音频不匹配 |
| 微信提示「说话时间太短」 | 进入语音模式时误触了录音键；或音频 < 1.2 秒 |
| 语音发出去但没声音 | 声卡没插/路由不对，跑一次回声自检 |
| 手机连不上 3910 | 防火墙、或不在同一网段 |

## 许可提醒

VoiceStudio 是 AGPL-3.0；OmniVoice 模型是 CC-BY-NC（非商用）；克隆音色请只用你有权使用的声音。分发本项目时请自行确认这些依赖的许可。