# Sesame-AG（个人自动构建 Fork）

> ⚠️ **本仓库为个人学习研究用途的 Fork，非官方维护版本。** 与上游 [Sesame-AG/Sesame-AG](https://github.com/Sesame-AG/Sesame-AG) 无关。

本仓同时维护两条出包线：`dev` 构建上游原样代码，`mods` 在上游基础上做 Mods 改造（包名 `com.mods`，可与官方版共存）。分支职责、工作流清单、密钥与维护备忘的完整说明见 **[FORK.md](FORK.md)**。

---

## 🌿 分支

| 分支 | 定位 | 产物 |
| --- | --- | --- |
| `main` | 同步上游仓库，默认分支 | 不出包 |
| `dev` | 遵循上游更新打包，构建上游原样代码 | `Sesame-AG-<ver>-<abi>.apk` |
| `mods` | 改造仓库打包，构建 Mods 版（包名 `com.mods`，可与官方版共存） | `Mods-<ver>-<abi>.apk` |

> 原 `dev-mods` 分支已于 2026-12-08 更名为 `mods`，构建脚本内的分支名同步更新。

---

## 📦 出包方式

两条线都在仓库内打包，**只在手动触发时出包**——push、tag、定时都不自动打包。

| 项目 | 说明 |
| --- | --- |
| 触发方式 | GitHub Actions 手动 `workflow_dispatch`（Actions → 选工作流 → Run workflow） |
| 改造线 | `build-mods.yml`，产物 `Mods-<ver>-<abi>.apk`，Release tag `mods-<ver>` |
| 官方线 | `build-sesame-ag.yml`，产物 `Sesame-AG-<ver>-<abi>.apk`，Release tag `<ver>-<YYYYMMDD>-<sha8>` |
| 定时任务 | `cron 0 0 */3 * *`（UTC，北京时间每三天 08:00）只同步上游 `main` / `dev`，不出包 |

- **版本号同源**：versionName 取上游 `gradle.properties` 的 `appVersion`，versionCode 取上游 `dev` 分支提交数（例如 `0.2.9` / `4447`），两条线同一轮出包版本号完全一致。
- **ABI 覆盖**：`arm64-v8a`、`armeabi-v7a`、`x86`、`x86_64`、`universal`，每个 Release 附 `SHA256SUMS`。
- **构建环境**：Ubuntu Latest + JDK 17 + Android SDK 37（`platforms;android-37.0`、`build-tools;37.0.0`）。
- **签名**：两条线共用同一把 release keystore，非 debug 签名。
- **打包配置**：`release` 已开启 R8 与资源裁剪，只优化体积，不改功能模块。
- **通知**：官方线手动出包完成后自动发送邮件。

---

## 🤖 AI 辅助构建声明

本仓库的 **CI/CD 工作流、签名配置、自动化脚本** 均由 AI 助手（豆包）协助编写与配置：

- 自动同步上游代码 → 自动签名构建 → 自动发布 Release → 邮件通知
- 自定义签名证书由 AI 协助生成
- 流水线在 GitHub Actions 上运行：定时只同步上游，出包需手动触发

**AI 写码不保证构建产物的安全性、稳定性或适用性。**

---

## ⚖️ 责任声明

1. **本仓库与上游项目 [Sesame-AG/Sesame-AG](https://github.com/Sesame-AG/Sesame-AG) 无关**，仅为个人同步构建用途。
2. 构建产物（APK）由 AI 辅助配置的流水线生成，**未经人工逐条审核**，可能包含上游最新但未经测试的代码。
3. 使用本仓库 Releases 中的 APK 所产生的一切后果（包括但不限于数据丢失、设备异常、功能故障），由使用者自行承担。
4. 本仓库不提供任何技术支持、Bug 修复或功能承诺。
5. 如对应用本身有疑问，请前往 [上游项目](https://github.com/Sesame-AG/Sesame-AG) 反馈。

---

## 🙏 致谢

- 上游项目：[Sesame-AG/Sesame-AG](https://github.com/Sesame-AG/Sesame-AG)
- 感谢上游开发者的开源贡献

---
