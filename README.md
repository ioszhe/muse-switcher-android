# 上号器 2.0 (Android)

基于 macOS 版 `v2.0.1` 功能设计的 **Android 原生版**（Kotlin + Jetpack Compose + `androidx.webkit` Multi-Profile），用于多账号隔离登录、额度查询与 Cookie 管理。

> [!NOTE]
> 所有账号数据、Cookie、`localStorage`（含 `hatch:debug:device-id`）均仅保存在应用私有目录（已禁用 Android 云备份 `allowBackup="false"`），不会上传到任何第三方服务器。

## 核心特性

- **多账号隔离引擎（`androidx.webkit` Multi-Profile）**
  - 当系统 WebView 支持 `WebViewFeature.MULTI_PROFILE` 时，每个账号拥有独立的 `Profile`、`CookieManager` 与 `WebStorage`，支持多账号并行保活、秒切无刷新。
  - 若设备 WebView 版本较旧不支持 `MULTI_PROFILE`，自动降级为单会话兼容模式（切换账号时清空重注），并在界面顶部提示更新 Android System WebView。
- **隔离弹窗（`onCreateWindow`）**
  - 在 `muse.ai` 内点击打开 Meta 账户等新窗口时，弹出共享同 `Profile` 的「隔离弹窗」，支持前进/后退、实时地址栏、复制链接与刷新，保留 `window.opener` 与 Cookie 状态。
- **`muse.ai` 专属 `localStorage` 持久化**
  - 仅在 `muse.ai` 域名下通过 `addDocumentStartJavaScript` 恢复与保存 `localStorage.json`（防止 `accountscenter.meta.com` 等其他域名覆盖 `hatch:debug:device-id`）。
- **「清空重登」保留设备 ID**
  - 清空该账号的本地会话 Cookie 与缓存后重新注入初始导入快照，同时保留 `hatch:debug:device-id` 及设备凭证 Cookie（`datr`、`hatch_native_auth_device`、`__Host-hatch_one_tap`、`ig_did`）。
- **额度查询（纯 HTTP）**
  - 使用 `OkHttp` 调用 Muse Next.js Server Action，仅发送 `muse.ai` 域名 Cookie，支持 HTTP 409 自动发现新 Action ID 与批量并发查询。
- **完整账号管理**
  - 支持文件选择（`.txt` / `.json`）与剪贴板粘贴导入 Cookie JSON 或账号行（`邮箱----链接`、`邮箱----密码----client_id----refresh_token`）
  - 支持搜索、备注名修改、上下移动排序、单账号导出 Cookie 文件、空白隔离页与运行日志查看
- **跨端差异说明**
  - 安卓端不包含桌面版 Mac 的 `ego lite` 浏览器本地 Cookie 一键同步能力。

## 环境与构建

- **最低系统**：Android 8.0（API 26）
- **推荐环境**：Android System WebView / Chrome 较新版本（以启用 `MULTI_PROFILE`）
- **技术栈**：Kotlin `1.9.24` · AGP `8.5.2` · Gradle `8.7` · Jetpack Compose BOM `2024.06.00` · `androidx.webkit:1.11.0` · `OkHttp 4.12.0`

### 本地编译

```bash
gradle :app:assembleRelease
```

未配置签名环境变量时，默认回退使用 debug 签名以便直接安装测试。如需正式签名，可通过环境变量注入：

- `ANDROID_KEYSTORE_PATH`
- `ANDROID_KEYSTORE_PASSWORD`
- `ANDROID_KEY_ALIAS`
- `ANDROID_KEY_PASSWORD`

### GitHub Actions 自动构建

推送到 `main` 分支后，`.github/workflows/build-android.yml` 会自动在 `ubuntu-latest` 上编译 APK 并上传为 Workflow Artifact（`muse-switcher-android-apk`）。

## 相关仓库

- macOS 版：https://github.com/ioszhe/muse-switcher-mac
- Windows 版：https://github.com/ioszhe/muse-switcher-win
