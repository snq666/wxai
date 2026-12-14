# 架构说明

## 一、为什么不是「无障碍读控件」

微信 8.0.7x 把整个界面从无障碍树里摘掉了。同一台手机、同一时刻：

```
uiautomator dump 桌面      → 32516 字节，节点完整
uiautomator dump 微信页面  →   407 字节，只有一个 bounds="[0,0][0,0]" 的空节点
```

我们自己的无障碍服务也只看得到 `nodes=1 [0,0,0,0]`。这是微信自身的保护，不是权限问题。

顺带排除的几条路：

| 方案 | 结果 |
|---|---|
| 无障碍 `dispatchGesture` 跨用户注入 | 点自己 App 有效；点分身（user 999）里的微信返回 true 但不生效 |
| 无障碍读设置页（想自动读配对码） | `windows` 里只有 `com.miui.home` / `com.android.systemui`，设置窗口 `root == null` |
| 后台浮层卡（`TYPE_APPLICATION_OVERLAY` / `TYPE_ACCESSIBILITY_OVERLAY`） | 窗口加上了，但 HyperOS 把后台应用的浮层 `mPolicyVisibility=false` 隐藏 |
| 通知栏 `RemoteInput` 原地回复 | 通知是会话样式，但 MIUI 不渲染回复框（`uiautomator` 里 `EditText=0`） |
| 三方拉起系统录屏授权（读配对码） | `RESULT_CANCELED`，一闪即灭 |
| hook `AudioRecord.read` 做虚拟麦克风 | 微信语音走 `MediaRecorder` + `AudioSource=MIC`，PCM 在 mediaserver 里，进不了微信进程 |

**唯一活下来的路**：`screencap` 看 + `input` 点 + 输入法打字。这需要 shell 权限，于是 App 内置了一个 ADB 客户端。

## 二、内置 ADB

- 依赖 [libadb-android 3.1.1](https://github.com/MuntashirAkon/libadb-android)（JitPack），它实现了无线调试的 SPAKE2 + TLS-PSK 配对
- `Shell.kt`：`Mgr : AbsAdbConnectionManager`，密钥对生成在 `files/adb/`；`run(cmd)` 用 `openStream("shell:$cmd")`，命令末尾追加 `; echo __WXDONE__` 来判定结束（adb shell 流不会主动 EOF）
- 性能：判断结束标记只比对「上一块尾巴 64 字节 + 当前块」，不要每次 `toString()` 整个缓冲（5MB base64 时会把抓屏拖到 6 秒）
- 配对：`AdbMdns` 监听 `_adb-tls-pairing._tcp` 拿新鲜端口 → `pair()` → 再监听 `_adb-tls-connect._tcp` → `connect()`。**只接受配对开始之后出现的端口**，否则会拿到上一次的旧端口
- 配对一次后 `Prefs.paired = true`，从此只做「重连」，不再弹配对框

## 三、读屏与气泡归属

```
screencap -p /data/local/tmp/wxcap.png   →  base64 取回  →  Bitmap
       ↓ 缩放到 0.62（OCR 快一倍）
ML Kit 中文 OCR（TextRecognition.getClient(ChineseTextRecognizerOptions)）
       ↓ 每个 line 的 boundingBox
气泡归属：
  1) 在文字左侧整条横带上按步长 4 采样像素，判「微信绿」#95EC69：
     g > 170 && g-r > 25 && g-b > 35
  2) 绿像素 > 40  → 我发的
  3) 绿像素 == 0 且文字右边缘贴屏 80% → 兜底也判我发的
  4) 否则再判对方气泡必须是白底（r,g,b > 248 的像素占比 > 8%），
     不是白底就丢掉（过滤图片里的字、系统横幅）
```

> 早期版本用几何判断（`text.left > width*0.30` 就算自己发的），一旦回复变长、绿气泡左边缘跑到 14% 处，就会被判成「对方说的」，于是 AI 对自己的话再回一遍 —— 一句「你在干嘛」刷二十条。这是项目里最贵的一个 bug，务必用颜色判。

标题取顶部 `h*0.02 ~ h*0.085` 里最靠中间的一行；正文区 `h*0.10 ~ (键盘弹起时 h*0.55，否则 h*0.93)`；键盘弹起时如果用整屏，键盘上的字会被 OCR 认成聊天内容。

## 四、发消息

```
清空输入框：input keyevent 123（移到末尾）+ 67 × 40（退格）
点输入框：  input swipe w/2 (h*0.972) w/2 (h*0.972) 90
            → 轮询 dumpsys input_method | grep mInputShown，确认键盘真的弹了
切输入法：  ime set com.wxgate.app/.TypeIme（u0，分身也用 u0 的 IME）
打字：      广播 b64 → TypeIme.commitText 逐字写入，每字 42–84ms，
            按长度插 1–5 次 180–420ms 的停顿
发送：      input keyevent 66
恢复：      ime set <原输入法>
```

「对方正在输入…」是微信根据 input 事件推的，所以**不能整段粘贴**：粘贴只产生一次事件，微信只闪一下就没了。逐字 `commitText` 才能让对面一直看到提示。

## 五、判重与节奏

```
newSeenAt            第一次看见这条消息的时间（用于统计「看见→开口」的延迟）
lastHandledKey       内存去重
lastKey/lastKeyAt    持久化去重（5 分钟窗口）
lastKeyNorm          去掉标点后的文本（OCR 会抖动：`哈喽` / `哈喽?`）
replyCount           已经回过几条（按条数判断才是可靠的"新消息"）
noReplyUntil         发完后的短冷却（1.2s）
quietUntil           对方连发时等他说完（只有一次来了 ≥2 条才等）
```

判断流程：`unanswered = otherCount - replyCount`；`unanswered > 0` 就是新消息，直接放行（文字一模一样也回）；`unanswered == 0` 时再走 key / norm 的三道拦。

## 六、人格、记忆、关系

- `Persona.system()` 拼 system prompt：身份 → 关系 → 称呼 → 性格语气 → 篇幅 → 表情 → 口头禅 → 记忆 → 底线 → 硬规则（只输出消息本身、不承认是 AI、不用 Markdown、一次一条）
- `Memory`：七栏档案（称呼/身份/在做的事/喜欢/不喜欢/约定/注意），最多 500 字；模型输出必须能解析成「栏目：内容」行，否则整条丢弃
- `Evolve`：每 8 分钟最多跑一次，输出五行 `关系/温度/心情/强度/语气`；温度 -8..+8 累加到 `warmth`（0..100），心情 10 档 + 强度 1–5，45 分钟无对话自动降一级。亲密度可以降 —— 被敷衍、久不理就会往回退

## 七、废弃的实验路径（保留代码，未接入）

| 文件 | 当初想解决 | 为什么废弃 |
|---|---|---|
| `AutoPair.kt` | 用无障碍读配对弹窗里的 6 位码 | 这台 HyperOS 上无障碍收不到 `com.android.settings` 的事件 |
| `PairScanActivity/Service` | 用录屏读配对码 | 系统录屏授权被 cancel |
| `PairOverlay.kt` | 后台浮层输入配对码 | MIUI 隐藏后台浮层 |
| `ClipActivity` | 跨用户写剪贴板 | 仍然有效，但现在主路径是输入法，仅作兜底 |

## 八、语音（实验）

微信语音 = `MediaRecorder` + `AudioSource.MIC`（无 AEC/降噪/AGC），所以「虚拟麦克风」没有挂载点。唯一的无 root 路径是**声学耦合**：把合成的语音放给手机自己的麦克风听。

默认关闭。想要安静，需要一根 USB-C 转 3.5mm（带麦克风输入）+ 3.5mm TRRS 回环头，让声音走电信号而不是空气。