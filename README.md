# 葡萄糖传感器蓝牙上位机 (Android BLE 版)

本工程由原 Windows 版 `GlucoseMonitor-BLE-v5.exe` 移植而来，保留了核心功能与协议：
- **BLE 直连**：自动扫描 `HC-05` 广播或 `FFE0` 服务 (`0000ffe0-0000-1000-8000-00805f9b34fb`)，订阅 `FFE1` (`0000ffe1-0000-1000-8000-00805f9b34fb`) 特征通知。
- **实时监测**：显示当前 A0 电压 (`0.0000 V`)、接收样本数、采集时长及最近 30 秒实时电压波形。
- **演示模式**：内置「演示」按钮，无需硬件即可测试波形和导出。
- **CSV 导出**：导出 `电压采集_yyyyMMdd_HHmmss.csv`（含 UTF-8 BOM，`时间,电压(V),来源`）。

## 如何生成可安装的 APK

### 方法一：GitHub Actions 云端自动打包（无需本地装 Android Studio）
1. 在 GitHub 新建一个仓库，把本文件夹中的所有文件上传进去。
2. 打开仓库顶部的 **Actions** 标签页，运行 **Build Android APK** 工作流。
3. 构建完成后，在底部 **Artifacts** 下载 `GlucoseMonitor-BLE-Android-debug`，解压即可得到 `app-debug.apk`，传到安卓手机安装即可。

### 方法二：本地 Android Studio 编译
1. 用 Android Studio 打开本文件夹。
2. 等待 Gradle 同步完成。
3. 菜单选择 **Build > Build Bundle(s) / APK(s) > Build APK(s)**，即可生成 `app-debug.apk`。
