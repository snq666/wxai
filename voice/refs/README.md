# 参考音色（不入库）

这里需要有你自己有权使用的两样文件：

```
refs/xiamo_A.wav    3–10 秒、单声道、干净人声
refs/xiamo_A.txt    与上面那段音频逐字对应的文本（UTF-8，无 BOM）
```

默认文件名是 `xiamo_A.wav` / `xiamo_A.txt`，也可以用环境变量换：

```bash
WX_REF_WAV=D:\refs\my.wav WX_REF_TXT=D:\refs\my.txt python voice/wx-voice-warm.py
```

注意：

- 音频超过 10 秒容易触发 `clone_ref_too_long`，用 ffmpeg 截一段：
  `ffmpeg -i in.mp4 -ss 10 -t 9 -ac 1 -ar 24000 -af "highpass=f=80,loudnorm=I=-18:TP=-2" refs/xiamo_A.wav`
- 文本必须和音频**一字不差**，否则合成会退化成 1–2 秒噪声。
- 只放你有权使用的声音；本仓库不附带任何音色素材。