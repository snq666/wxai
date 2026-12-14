# 参与开发

## 两条底线

1. **不引入需要 root 的方案**（含 LSPosed / Xposed / 内核模块）。这个项目存在的意义就是免 root。
2. **不修改微信客户端**（不重打包、不注入、不 hook 微信进程）。所有操作必须是「真实的点击和打字」。

## 环境

- JDK 17、Gradle 8.7、Android SDK platform-34 + build-tools 34.0.0
- AGP 8.5.2 / Kotlin 1.9.24 / minSdk 26 / targetSdk 34
- 建议真机：Android 13+，一台愿意被折腾的手机

```bash
gradle -p . --no-daemon :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Windows 上如果报 `kotlin-compiler-*.alive` 的 `AccessDeniedException`，把 `TEMP`/`TMP` 指到工程内目录。

## 代码地图

| 文件 | 职责 | 改动风险 |
|---|---|---|
| `RunnerService.kt` | 主循环、判重、节奏、发送流程 | 高（一条链路错就整条不回） |
| `ScreenChat.kt` | 截屏、OCR、气泡归属、绿白判定 | 高（判错会把 AI 自己的话当对方说的，导致自问自答） |
| `Shell.kt` / `Pairer.kt` | 内置 ADB（配对、连接、跑命令、取图） | 高（这里挂了 App 就只会显示「还没连上手机」） |
| `TypeIme.kt` | 内置输入法逐字打字 | 中（切不回来会让用户整台手机没键盘，务必保证 `finally` 里恢复原输入法） |
| `Persona.kt` / `Memory.kt` / `Evolve.kt` | prompt 组装 | 中（改动只影响说话方式，不影响链路） |
| `*Fragment.kt` + `res/layout/*` | 界面 | 低 |

## 调试通道（重要）

App 注册了一批**调试广播**（`ActionReceiver`），用来在没有 UI 的情况下驱动和观察：

```bash
# 假装对方说了一句话，走真实接口 + 打字 + 发送（不会真的发出去，会进 WXDBG 日志）
adb shell am broadcast -a com.wxgate.app.action.ASK -p com.wxgate.app --es t "在干嘛呢"

# 抓一帧，把 OCR 结果写成文件（微信对 uiautomator 只回 407 字节，这是唯一能"看见"屏幕的办法）
adb shell am broadcast -a com.wxgate.app.action.SCAN -p com.wxgate.app
adb shell run-as com.wxgate.app cat files/last_scan.txt

# 立刻跑一次关系/心情整理
adb shell am broadcast -a com.wxgate.app.action.EVOLVE -p com.wxgate.app

# 看日志
adb logcat -d -s "WxGate:D"
```

新增广播时**必须**同时加到 `AndroidManifest.xml` 的 `<receiver>` intent-filter，否则 `am broadcast` 会静默不投递、`Broadcast completed: result=0` 是假的成功。

## 已知的坑（血泪）

- **微信不认瞬时 tap**：点输入框要用 `input swipe x y x y 90`，`input tap` 不会弹键盘
- **`input text` 不支持中文**（`InputShellCommand.sendText` 直接 NPE），必须走输入法 `commitText`
- **`input keyevent 66` 才是发送键**，点软键盘上的「发送」不一定有反应
- **剪贴板按用户隔离**：分身（user 999）里换剪贴板必须起一次 Activity，一起 Activity 就抢焦点、键盘收起，「正在输入」会断
- **HyperOS**：后台应用浮层会被隐藏（`mPolicyVisibility=false`）、`adb install -r` 会重置 `SYSTEM_ALERT_WINDOW`、后台广播会被 `Greezer` 拦、三方拉起录屏授权会被 cancel
- **配对端口随弹窗关闭而死**：手机上「使用配对码配对设备」的弹窗一关，那个端口就没了，所以配对 UI 必须在弹窗还开着的时候完成

## 提交前

- [ ] `gradle :app:assembleDebug` 通过
- [ ] 至少在真机上跑通一次「ASK → 打字 → 发送」
- [ ] 没有把 API Key、手机 IP、`adbkey.pk8` 之类的东西提交进来
- [ ] 改 UI 的话，浅色 / 深色都看一眼

## 版本号

`app/build.gradle.kts` 里的 `versionCode` 每次 +1，`versionName` 用 `x.y` 语义；Release 里附上本次改动说明。