# 维护笔记

仓库已经推到 <https://github.com/snq666/wxai-android>（public，`main`）。

## 以后怎么再推

这台开发机的 `git` 直连 `github.com` 会超时，但系统里跑着 Clash（mixed 端口 `7897`），所以推送前给 git 指个代理就行：

```powershell
$env:HTTPS_PROXY = "http://127.0.0.1:7897"
$env:HTTP_PROXY  = "http://127.0.0.1:7897"
git push
```

或者在仓库里固化（只影响本机，不进版本库）：

```powershell
git config --local http.proxy http://127.0.0.1:7897
```

凭据由 Windows 凭据管理器（Git Credential Manager）提供，不需要手动填 token。

## 自己从零建仓库（换机器时）

```bash
git init -b main
git add -A
git commit -m "微信 AI 7.9"
git remote add origin https://github.com/<账号>/wxai-android.git
git push -u origin main
```

GitHub 上建仓库时选 **Public**，不要勾 README / .gitignore / License（会和本地历史冲突）。

## 首次发布记录（7.9）

- 96 个文件，`versionCode 73` / `versionName 7.9`
- `dist/wxai-7.9.apk`：59,492,119 字节
  SHA-256 `BBAE93AF23B7DB77A122B5C4A4B81D8B7E3B17DE8A5F097604B37B7F0731EAF0`
- 许可证 GPL-3.0（因为内置 ADB 客户端用的是 GPL 的 `libadb-android`）

最新版本、APK 下载及校验值见 [README](README.md)。用于覆盖升级的签名私钥由维护者离线保存，不要放进仓库。

## 发版建议

`dist/` 里放 APK 只是为了让「下载即用」成立，但它会让仓库变大。正式发版建议：

1. 打 tag：`git tag -a v7.9 -m "7.9" && git push --tags`
2. 在 GitHub 上把这个 tag 建成 Release，把 `dist/wxai-7.9.apk` 作为 Release 附件上传
3. 之后可以把 `dist/` 里的 APK 删掉（`.gitignore` 里加 `dist/*.apk`），仓库只留源码