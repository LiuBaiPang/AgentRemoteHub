# 远程Agent链接中心 (RemoteAgent Hub)

安卓端「链接式 Agent」统一接入入口：以 WebView 多标签方式打开任意基于 URL 的远程 Agent 会话
（ZCode 远程、Claude Code Web、各类 Web Agent 控制台等），登录态本机持久化，配置与凭证完全由用户自行填写、应用零内置。

## 特性

- **通用链接接入**：可添加任意多个远程 Agent 地址，顶栏一键切换，支持创建桌面快捷方式
- **多标签浏览**：标签持久化、前进/后退、文件选择桥接、DownloadManager 下载
- **登录态持久**：Cookie + localStorage 本机保存，配置的地址二次打开免登录
- **强制身份验证**：进入应用需指纹/锁屏密码（Android 11+ BiometricPrompt），离开后台 3 秒回来重新验证
- **后台保活**：常驻低优先级通知，降低进程被杀概率（可选）
- **离线引导**：断网/加载失败显示引导遮罩，未配置时按钮引导去添加地址
- **纯黑配色**：#000000 纯黑 + 灰度分层 + #FF9800 警告橙强调
- **零内置凭证**：分享给他人 = 对方配置自己的地址，不含任何账号信息

## 构建

```bash
bash build.sh 1.8        # 版本号自定义，versionCode 自动推导
```

产物输出到 `../apk输出/远程Agent链接中心-v<版本>.apk`。

依赖（Linux 环境）：
- JDK 8+（javac / jar / keytool）
- Android SDK 组件：`aapt2`、`android.jar (API 34)`、`r8.jar`、`apksigner`
- 签名密钥 `debug.jks`（首次构建自动生成，**已 gitignore，勿提交**；丢失将导致无法覆盖安装）

## 架构

```
src/com/zcode/shell/
├── MainActivity        多标签 WebView + 工具栏 + 锁屏验证 + 离线遮罩
├── ConfigActivity      地址管理 + 开关 + 桌面快捷方式
├── Store               SharedPreferences 配置存储（JSON 列表，同步落盘）
├── KeepAliveService    后台保活前台服务
└── CrashLogger         全局崩溃捕获 → Download/zcode-crash.txt
```

## 隐私

- 应用不内置任何账号、密钥、服务器地址
- 所有配置与登录态仅存本机（SharedPreferences / Cookie）
- 无任何统计、上报、第三方 SDK
