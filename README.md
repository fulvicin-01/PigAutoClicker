# 小猪自动点击 (Pig Auto Clicker)

一个轻量、纯本地运行的 Android 无障碍自动点击工具：自动识别屏幕上的小猪存钱罐（支持任意角度旋转、缩放及轻微重叠）并利用无障碍手势自动点击。

## 下载安装

**[点击直接下载 PigAutoClicker.apk（157 KB）](https://raw.githubusercontent.com/fulvicin-01/PigAutoClicker/main/PigAutoClicker.apk)**

支持 Android 7.0 – 16（`minSdk 24` / `targetSdk 35`），已通过 v1+v2+v3 签名。也可在 [Releases](../../releases/latest) 查看版本说明。

## 识别效果示例

![annotated](verify/annotated.png)

## 核心特性

- **纯 Java 视觉识别引擎**（[`PigDetector.java`](app/src/main/java/com/pigautoclicker/app/PigDetector.java)）：无 OpenCV 等原生 `.so` 依赖，单帧约 5–14 ms。
  - 以深色长条投币口做 8 连通域分析与 2D PCA 主轴提取，天然分离鼻尖/身体轻微重叠的小猪。
  - 多环粉色身体包围度 + 局部肤色相对眼白/瞳孔不对称性校验，兼容护眼模式偏色并过滤粉色按钮干扰。
  - 支持 `STRICT`（严格）/ `BALANCED`（标准）/ `SENSITIVE`（宽松）三档灵敏度。
- **无障碍截图与点击**（[`PigAccessibilityService.java`](app/src/main/java/com/pigautoclicker/app/PigAccessibilityService.java)）：
  - Android 11+ 默认使用 `AccessibilityService.takeScreenshot()` + `dispatchGesture()`，**仅需开启无障碍权限**即可运行，免投屏弹窗。
  - 使用 `TYPE_ACCESSIBILITY_OVERLAY` 渲染可拖动悬浮控制条与绿色 `#00E676` 识别框，**免悬浮窗权限**且不干扰下一帧识别。
  - 内置可选的高速投屏模式（`MediaProjection`），兼容 Android 7–10 或更低截图延迟场景。
- **实图自测**：内置示例图测试与相册选图测试。

## 使用步骤

1. 安装 `PigAutoClicker.apk`。
2. 打开 App，点击 **「前往开启无障碍权限」** → 找到 **「小猪自动点击」** 并开启。
   - Android 13–16 侧载若提示「受限设置」，请先前往：`系统设置 → 应用 → 小猪自动点击 → 右上角 ⋮ → 允许受限设置`。
3. 切回游戏画面，点击悬浮控制条上的 **「开始」** 即可自动识别并点击。

## 本地编译

依赖 JDK 21 与 Android SDK Build-Tools 35.0.0 / `android-35`：

```bash
chmod +x build.sh
./build.sh
```

构建产物位于 `PigAutoClicker.apk`。
