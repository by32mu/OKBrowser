# OK浏览器

轻量 Android 浏览器（包名 `com.bigfre.manager.browser`），界面为液态玻璃风格的悬浮胶囊，资源统一 `lb_` 前缀，便于整块移植。

## 功能

- 单窗口多标签，会话与标签页自动恢复
- 广告拦截 + 点选标记隐藏广告元素
- 视频探测与下载（HLS/MP4/blob 播放列表）
- 胶囊透明、悬浮/占位、滑动自动隐藏、全屏模式
- 顶/底栏槽位自定义（长按按钮更换功能，最多 8 个）
- 地址栏网址 / 网页标题切换，网页字体缩放
- WebDAV 同步（书签、历史、主页、油猴脚本；支持自动同步）
- 油猴脚本（@match / @include / @exclude）
- 画中画（按视频真实比例，竖屏不变形）
- 无痕模式、深浅色跟随系统（不刷新网页）
- 打开上次关闭的网页、恢复最近关闭的标签
- 返回快照过渡（返回时先盖住上一页画面，避免白屏重刷）
- 剪贴板链接识别，回到浏览器自动提示打开

## 构建

环境：JDK 17、Android SDK 35。

```bash
./gradlew assembleRelease
```

产物：`app/build/outputs/apk/release/app-release.apk`

## 兼容性说明

- 内置 dvh 兼容垫片，老版本 WebView（<108）上 `100dvh` 布局的 H5 也能正常滚动
- WebDAV 备份文件固定放在 `<服务器地址>/OKBrowser/x_browser_backup.json`
