# 微信 AI（wxai-android）

让 AI 住进微信里：在**自己手机上**、**不需要 root**、**不用电脑常开**的前提下，用一个独立的安卓 App 接管微信的输入框，把模型的回复「一个字一个字敲进」微信并发送出去。

> 目标场景：把闲置的账号（小号）登录在微信里，让 AI 替你回消息 / 陪你聊；或者自己跟自己聊。  
> 它不是「拦截协议」也不是「改包」：微信仍然是那个微信，所有动作都是**真实的点击和打字**，因此对微信版本不敏感，也不违反「修改客户端」那条红线。

<p align="center">
  <img src="docs/img/persona.png" width="31%" alt="旧版手填人格页" />
</p>

**[下载微信 AI 7.13（Android APK）](dist/wxai-7.13.apk)** · versionCode 77

SHA-256：`CF839AA24555AB0FE158B7BB6C6E9BFB48CCA5168CE0F99A37CED026499C75FB`

7.13 合并了「连接手机」修复和新版人格系统。已有同签名旧版可直接覆盖安装，无须卸载或重新答题。首次使用见[使用说明](docs/USAGE.md)；想通过答题定制回复风格，见[专属人格指南](docs/PERSONA_WIZARD.md)。

---

## 1. 它现在能做什么

- 盯住微信当前打开的聊天页，只在**内容变化时**才截屏识别，空闲时不烧电、不烧 token
- 判断「最后一条是不是对方发的」，不是就不回；一次来好几条会先等 2.5 秒再一起回
- 调 OpenAI 兼容接口（DeepSeek / 任意兼容服务）生成一句回复
- 用**内置输入法**把这句话逐字敲进微信输入框（对面能看到「对方正在输入…」），再按发送
- 人格可以手填，也可以选最多 3 个关键词，通过场景题定制。应用后，人格页显示「人格卡1·应用中」和最近会话的记忆摘要；点卡片可展开详情
- 长期记忆按会话保存，仅记录对方明确表达的长期信息，不把 AI 自己说过的话当成对方的经历
- 熟悉、信任、亲近、摩擦分别更新；晚回和短句本身不扣关系分。生成回复时参考手机本地时间，不要求每句话都报时
- 首次打开是五步引导（通知 → 无障碍 → 连接手机 → 后台 → 屏幕常亮），全部就绪才进主界面

## 2. 它是怎么做到的（关键点）

微信 8.0.7x 把自己整个界面从无障碍树里摘掉了（同机桌面 `uiautomator dump` 有 3 万字节，微信页面只有 407 字节的空节点），所以「读控件 → 点控件」这条路在微信上不成立。这个项目绕开的办法是：

```
ADB(无线调试) → screencap → ML Kit 中文 OCR → 气泡归属判定(像素颜色)
      → 聊天页/输入栏状态检查 → 调模型 → 内置 IME 逐字 commitText → 回车发送
```

- **adb**：App 内置 ADB 客户端（[libadb-android](https://github.com/MuntashirAkon/libadb-android)），通过「无线调试 → 使用配对码配对设备」配对一次，之后自己连；换 Wi-Fi 后靠 mDNS 重新找端口
- **读屏**：`screencap` 拿 PNG，ML Kit 中文 OCR（离线，不花 token），按「文字左/右位置 + 气泡底色是微信绿还是白色」判断哪条是自己发的
- **打字**：内置输入法 `TypeIme`，用 `InputConnection.commitText` 逐字写入（`adb shell input text` 不支持中文），带随机停顿
- **发送**：`input keyevent 66`

## 3. 目录结构

```
app/src/main/java/com/wxgate/app/
  OnboardingActivity.kt   首次引导（四步 + 权限门禁）
  MainActivity.kt         主界面宿主 + 底部四页签
  HomeFragment.kt         状态页（开关、统计、日志、快捷入口）
  PersonaFragment.kt      人格页（人设、记忆、关系/心情卡片、试一句）
  AutoFragment.kt         自动回复页（白名单、节奏、巡检、回复形式）
  SettingsFragment.kt     设置页（接口、权限、外观）
  RunnerService.kt        引擎主循环：监听 → OCR → 判重 → 调接口 → 输入 → 发送
  ScreenChat.kt           截屏 + OCR + 气泡解析 + 绿白判定
  Shell.kt                内置 ADB 客户端封装（配对/连接/执行命令/取图）
  Pairer.kt               配对 → 自动连接
  TypeIme.kt              内置输入法（逐字打字）
  ClipActivity.kt         跨用户写剪贴板（备用粘贴通道）
  ApiClient.kt            OpenAI 兼容接口客户端（纯 HttpURLConnection）
  Memory.kt               按会话保存已核对的长期事实
  WizardPersona.kt        人格卡应用、会话关系与语气
  PersonaWizardActivity.kt 专属人格创建器
  Persona.kt              system prompt 组装
  Prefs.kt                本地配置
  Notif.kt / ActionReceiver.kt  常驻通知与调试广播
  WxAccessibilityService.kt     无障碍辅助（配对浮卡、少量兜底能力）
  PairScan*.kt / AutoPair.kt    已废弃的实验路径（见 docs/ARCHITECTURE.md）
```

## 4. 自己编译

环境（本项目就是在 Windows 上这样编的）：

| 组件 | 版本 |
|---|---|
| JDK | 17（Temurin / Microsoft 均可） |
| Gradle | 8.7 |
| Android SDK | platform-34 + build-tools 34.0.0 |
| AGP / Kotlin | 8.5.2 / 1.9.24 |
| minSdk / targetSdk | 26 / 34 |

```bash
export JAVA_HOME=/path/to/jdk-17
export ANDROID_USER_HOME=$HOME/.android-home     # 可选，避免写用户目录
export TEMP=/path/to/workspace/tmp TMP=/path/to/workspace/tmp   # 见下方坑
gradle -p . --no-daemon :app:assembleDebug
```

产物：`app/build/outputs/apk/debug/app-debug.apk`（debug 签名，可直接安装）。

**已知的构建坑（Windows）**

- Gradle/Kotlin 会往 `%TEMP%` 写 `kotlin-compiler-*.alive`，某些受限环境写不进去会报 `AccessDeniedException`；把 `TEMP`/`TMP` 指到工程内目录即可
- `local.properties` 里的 `sdk.dir` 必须用正斜杠
- 仓库里所有 `android:exported` / 权限都已配好，但 **HyperOS（小米）** 会额外拦后台广播、隐藏后台浮层、拦截三方拉起录屏授权 —— 这些不是代码能绕的，相关代码里留了注释

## 5. 装到手机上的使用顺序

1. 装 APK，打开 App
2. 允许通知 → 打开无障碍（配对浮卡要用它）
3. 开发者选项 → 无线调试 → 使用配对码配对设备，6 位码填进浮卡，点配对
4. 后台运行（省电策略设为「无限制」）→ 屏幕常亮 → 开始使用
5. 设置 → 接口：填 base_url、API Key、模型名
6. 人格页：填写人设，或点「创建专属人格」答题。确认应用后，当前卡片会标记「应用中」；此操作不会自动开启回复
7. 打开微信分身/微信，进到要回的聊天，回 App 打开总开关

## 6. 安全与隐私

- API Key 存在手机本地 `SharedPreferences`，请求时用于向你配置的模型服务鉴权
- ADB 密钥对生成在 App 私有目录（`files/adb/`），配对后仅本机可用
- 生成回复时，配置的模型服务会收到本轮来信、相关对话上下文、当前人格、适用的记忆和设备本地时间；请使用你信任的接口

## 7. 已知限制

- 只能看见**微信正在前台显示**的那个聊天页；切到别的会话/别的 App 就看不见
- 手机重启 / 换 Wi-Fi 后，**无线调试会自己关掉**，需要在开发者选项里重新打开一次（Android 的安全设计），App 会自动重连、不用重新配对
- 小米分身（XSpace，user 999）里的微信**无法用无障碍读**，本项目正是为此走「截屏 + 坐标 + 输入法」路线
- 语音消息只做了「把合成语音放给麦克风听」的实验路径，默认关闭，且需要外接回环线才真正安静（见 docs/ARCHITECTURE.md）
- 没有做多账号、没有做群聊策略、没有做图片/表情回复

## 8. 参与开发

见 [CONTRIBUTING.md](CONTRIBUTING.md)。提 PR 前请先跑一遍 `gradle :app:assembleDebug`，并保持「不引入需要 root 的方案」「不修改微信客户端」两条底线。

## 9. 许可

本项目以 **GPL-3.0** 发布（`LICENSE`）。原因很实际：内置 ADB 客户端依赖 `com.github.MuntashirAkon:libadb-android`（GPL-3.0），分发 APK 时整个作品需要与之兼容。  
ML Kit 中文 OCR 为 Google 的闭源 SDK，按其条款随 App 一起分发（不修改、不反向）。

---

维护者：[@snq666](https://github.com/snq666)  
当前版本：**7.13**（versionCode 77）
