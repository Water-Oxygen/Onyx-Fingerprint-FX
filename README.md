# Water（原 Fingerprint FX）

**Water** 是一个面向 Android 的实验性视觉效果模块，基于现代 **libxposed API 102**，通过 LSPosed 在 SystemUI 与 Launcher3 中提供可配置的界面动画和视觉反馈。

> 当前项目仍处于 Dev 开发阶段。不同 Android ROM、桌面版本和设备之间可能存在兼容性差异；构建成功不代表所有功能都已在真实设备上验证。

## 项目功能

- **指纹视觉反馈**：锁屏界面上的指纹呼吸提示与相关视觉效果。
- **解锁后桌面动画**：尝试为 Launcher3 桌面图标提供解锁后的入场动画，并支持动画样式、时长、距离、延迟和曲线等参数。
- **手势侧边栏**：实验性的侧栏与应用快捷入口。
- **设置面板**：通过 Water 设置应用调整已接入的功能参数。
- **模块诊断**：显示作用域加载与 Hook 数量等诊断信息；这些信息不是安全认证，也不保证功能在设备上正常工作。

功能是否可用取决于 Android 版本、ROM、Launcher3 实现和 LSPosed 环境。尚未在目标设备验证的功能会继续标注为开发中，不应视为已完成。

## 动画模糊设置

动画模糊采用各功能独立的小开关与独立强度调节；功能本身是否启用，仍由对应页面原有的「启用」总开关控制。关闭某项模糊不会关闭该动画功能。

## 兼容性与运行环境

- Android：项目以 Android 11 / API 30 及以上为主要开发基线。
- 注入框架：LSPosed，现代 libxposed API 102。
- 作用域：com.android.systemui、com.android.launcher3。
- 构建环境：GitHub Actions、JDK 17、Android SDK。

## 安全说明

Water 是**视觉效果模块**，不用于绕过锁屏，不修改生物识别认证结果，也不读取或导出指纹模板及 HAL 数据。

SystemUI 和 Launcher3 都是系统关键进程。安装或测试前请确认能够通过 LSPosed 禁用模块，并准备好恢复方案。如果出现 SystemUI 或桌面反复崩溃，请先禁用模块并重启设备。

## 获取构建版本

开发分支 water-1.7-dev 的每次成功构建都会自动创建一个 GitHub Pre-release，并附上对应 APK。请优先从仓库的 **Releases** 页面获取最新构建：

- [查看所有 Releases](https://github.com/Water-Oxygen/Onyx-Fingerprint-FX/releases)
- [查看源码与提交记录](https://github.com/Water-Oxygen/Onyx-Fingerprint-FX)

开发版可能包含未完成或尚未验证的功能。安装前请检查版本说明，并自行备份重要数据。

## 构建说明

将代码推送到 water-1.7-dev 分支，或在 GitHub Actions 中手动运行构建工作流。工作流会检查现代 libxposed 模块元数据、作用域声明和 APK 包结构；仅当构建与检查成功后，才会为该分支创建 Release。

## 免责声明

本项目仅供学习、测试和个人定制使用。请在了解风险后自行决定是否安装。开发者不保证所有设备、ROM 或桌面环境均兼容。
