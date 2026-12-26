# 本 Fork 说明（alearners/Sesame）

> 本文档描述本仓库的分支结构、出包流程与运维约定，`main` / `dev` / `mods` 三条分支内容一致。
> 上游项目：[Sesame-AG/Sesame-AG](https://github.com/Sesame-AG/Sesame-AG)。本仓是它的个人 Fork，与官方无关。

---

## 1. 两条出包线

两条线都是**仓库打包**：在仓库内由 GitHub Actions 跑 Gradle 出包并发布到本仓 Release，没有本机打包路径。`main` 不出包，只负责同步上游仓库。

| 出包线 | 分支 | 打包什么 | 包名 | 产物命名 |
| --- | --- | --- | --- | --- |
| 改造线（改造仓库打包） | `mods` | 本仓 `mods` 分支的代码：先并入上游，冲突保留改造侧 | `io.github.aoguai.sesameag`（与官方版同名） | `Mods-<ver>-<abi>.apk` |
| 官方线（遵循上游更新打包） | `dev` | 上游 `dev` 的最新原始提交，不改一行代码 | `io.github.aoguai.sesameag` | `Sesame-AG-<ver>-<abi>.apk` |

两条线的 versionName / versionCode 同源，同一轮出包版本号完全一致（例如 `0.2.9` / `4461`）。

> 2026-12-26 起改造线包名从 `com.mods` 恢复为 `io.github.aoguai.sesameag`：改名带来的通知渠道清理、偏好文件迁移等问题全部撤销，改造线与上游同包名、同一把 release keystore。代价是**改造包与官方包不能共存**，两者互装都必须先卸载。

### 1.1 升级路径（固定，不再变动）

从 `com.mods` 旧包迁到同包名改造包的顺序是写死的：

1. 备份需要的账号配置（设置 → 导出）；
2. **卸载 `com.mods` 旧包**；不想卸载则先进入其「账号设置 → 进程守护」把开关关掉并等常驻通知消失；
3. 安装新的 `Mods-<ver>-<abi>.apk`；
4. 打开应用，重新开启「进程守护」（配置与守护运行态（上次重启时刻 / 连续失败轮数）不跨包迁移，开关会回到关闭）；
5. 需要的话导入第 1 步的配置备份。

为什么不自动迁移：SharedPreferences、私有存储与 `config` 目录都挂在包名下，`com.mods` 与 `io.github.aoguai.sesameag` 是两个数据目录，应用无权读取对方；旧包的「进程守护」如果还在跑，会和新的守护互相 force-stop 同一个目标进程，表现为支付宝反复重启。

ABI 覆盖 `arm64-v8a`、`armeabi-v7a`、`x86`、`x86_64`、`universal`，每个 Release 附 `SHA256SUMS`。

---

## 2. 分支职责

| 分支 | 默认分支 | 职责 | 是否出包 |
| --- | --- | --- | --- |
| `main` | ✅ | 同步上游仓库：合并上游 `main` 并强推，同时承载定时任务注册（GitHub 仅从默认分支读取 `schedule`） | 否，无构建触发 |
| `dev` |  | 遵循上游更新打包：承载 `build-sesame-ag.yml` 与上游 `dev` 的合并结果 | 是 |
| `mods` |  | 改造仓库打包：承载 `build-mods.yml` 与改造代码 | 是 |

> 分支名 `dev-mods` 已于 2026-12-08 更名为 `mods`，旧分支已删除，工作流与脚本内的分支名同步更新。

---

## 3. 仓库打包工作流（GitHub Actions）

### 3.1 触发条件

**官方线自动出包**：push 到 `dev` 或每三天定时出包；需要时也可以在 Actions 里手动触发。**`mods` 线不自动出包**：该分支只用于上游功能改造的实现与测试，push 和定时都不触发构建，需要安装包时去 Actions 手动 Run workflow。本地只做同步与修改推送，不在本机打包，也不设本地自动打包。

| 工作流 | 文件 | 触发 | 说明 |
| --- | --- | --- | --- |
| Mods 构建（mods） | `build-mods.yml` | 仅手动 `workflow_dispatch` | 单 job，13 步；运行后先同步上游再出包 |
| Sesame-AG 第三方构建 | `build-sesame-ag.yml` | push 到 `dev`、push tag `[0-9]*-*`、手动、`cron 0 0 */3 * *` | 5 个 job |
| Release Build | `android.yml` | 仅手动 `workflow_dispatch` | 上游原版发布线；需要 `ANDROID_*` 等密钥，本仓没有，tag 触发已关闭 |
| Pull Request Check | `pull_request_check.yml` | PR opened / synchronize / reopened / ready_for_review，`branches: "**"` | 只做编译校验，不引用 secret |
| Issue Intake | `add_labels.yml` | issues / issue_comment 事件 | 本仓 Issues 已关闭，实际不会触发 |
| Issue Close Question | `issue_close_question.yml` | `cron 0 0 * * *`、手动 | 关闭带 `need info` 标签且 3 天未更新的 issue，Issues 关闭时空转 |

`cron` 走 UTC，`0 0 */3 * *` 即北京时间每三天 08:00 一轮。定时运行时先跑 `sync-dev` / `sync-main` 同步上游，`build-and-release` 只在 `needs.sync-dev.outputs.dev_updated == 'true'` 时进构建；上游没新提交就不出包，只发一封「无更新」邮件。

`mods` 分支的上游同步绑定在出包里：手动触发时会先并入上游再构建，随后把同步提交回推 `mods`。

### 3.2 改造线（`mods`）的 13 个步骤

1. 检出 mods
2. 安装 JDK 17
3. 安装 Android SDK
4. 安装构建工具（`platforms;android-37.0`、`build-tools;37.0.0`）
5. 同步上游到 mods
6. 解析上游版本号与提交数
7. 构建 release
8. 准备待签名 APK
9. 正式签名
10. 归集并改名
11. 校验包信息
12. 上传产物
13. 发布 Mods Release

关键约束：第 6 步的版本号取上游 `gradle.properties` 的 `appVersion` 与上游提交数，不取本仓 HEAD（本仓含 Merge 提交，会偏大）；第 11 步强制校验包名为 `io.github.aoguai.sesameag`、版本号与构建号匹配、证书不得是 debug 签名，任一项不符直接失败。

### 3.3 官方线（`dev`）的 5 个 job

- `sync-dev`：合并上游 `dev`（`-X theirs`），保护 `.github/workflows`，`push origin dev --force-with-lease`。仅 `schedule` / 手动触发。
- `sync-main`：同上，同步上游 `main`，`continue-on-error`。仅 `schedule` / 手动触发。
- `build-and-release`：条件 `always() && (dispatch || push || dev_updated == 'true')`；tag 事件检出该 tag，push / 定时检出 `dev`，随后强制切到上游原始提交构建，共 18 步；产物 `Sesame-AG-<ver>-<abi>.apk`，Release tag `<ver>-<YYYYMMDD>-<sha8>`，并清理旧版本只保留最近 3 个。
- `notify-email`：通过 `smtp.qq.com` 发送构建结果邮件。
- `notify-failure`：失败时输出摘要到 Job Summary。

---

## 4. 打包方式与产物

两条线都是仓库打包，出包动作全部在仓库的 GitHub Actions 里完成：官方线（`dev`）push 或每三天定时自动出包，改造线（`mods`）只在手动 Run workflow 时出包。本机只同步与修改代码，不打包、不设本地自动打包。

- 改造线：`build-mods.yml` 直接构建 `mods` 分支检出后的代码（上游 + 改造），产物 `Mods-<ver>-<abi>.apk`，Release tag `mods-<ver>`，同名 Release 覆盖发布。
- 官方线：`build-sesame-ag.yml` 先合并上游，再强制切到上游原始提交构建，产物 `Sesame-AG-<ver>-<abi>.apk`，Release tag `<ver>-<YYYYMMDD>-<sha8>`，并清理旧版本只保留最近 3 个。
- 打包配置：`release` 构建类型已开启 R8（`isMinifyEnabled = true`）与资源裁剪（`isShrinkResources = true`），`debug` 两者均为关闭；优化只针对体积，不改功能模块。
- 两条线共用同一把 release keystore 签名；包名相同，**不能同机共存**（互装需先卸载），升级路径见 1.1。

---

## 5. 版本号规则

- versionName = 上游 `gradle.properties` 的 `appVersion`。
- versionCode = 上游 `dev` 分支的提交数。
- 构建时通过 `-PappVersion=` / `-PappVersionCode=` 注入，`app/build.gradle.kts` 优先读取这两个参数，取不到才回退到本仓 `gitCommitCount`。

---

## 6. 密钥清单

| 名称 | 用途 |
| --- | --- |
| `KEYSTORE_BASE64`、`KEYSTORE_PASSWORD`、`KEY_ALIAS`、`KEY_PASSWORD` | 两条线共用的 release 签名（同一把证书） |
| `GH_PAT` | 跨分支强推、Release 清理 |
| `EMAIL_USERNAME`、`EMAIL_PASSWORD`、`EMAIL_RECEIVER` | 构建结果邮件 |
| `SESAME_KEYSTORE_*`、`DULI_KEYSTORE_*` | 早期多签名实验遗留，当前流程不再使用 |

本仓**没有** `ANDROID_SIGNING_KEY`、`ANDROID_KEY_ALIAS`、`ANDROID_KEYSTORE_PASSWORD`、`ANDROID_KEY_PASSWORD`、`TARGET_REPO_PAT`、`ARTIFACT_PASSWORD`，也没有 `OFFICIAL_SIGNING_CERT_SHA256` 变量。这正是 `android.yml` 必须关闭 tag 触发的原因：它的 preflight 会逐个校验上述密钥，缺一项就在正式发布前报错留红叉。

---

## 7. 上游同步机制

- 同步在 CI 内完成，不依赖本地：临时 `git remote add upstream https://github.com/Sesame-AG/Sesame-AG.git`。
- 冲突策略：`dev` / `main` 用 `-X theirs`（上游优先），`mods` 用 `-X ours`（改造优先），两条线互不污染。
- 工作流目录保护：合并前记录 `BEFORE_SHA`，合并后 `rm -rf .github/workflows` 再从 `BEFORE_SHA` 恢复，避免上游新增的 workflow 覆盖本仓配置。
- 推送方式：`dev` / `main` 用 `--force-with-lease` 强推，`mods` 普通推送 `HEAD:mods`。
- 已包含上游最新提交时直接跳过合并，不产生空提交。

---

## 8. 维护备忘

- 推送：本机到 `github.com` 的 git 通道偶发 `Recv failure: Connection was reset`，改用 `git -c http.version=HTTP/1.1 push` 并设置 `GIT_HTTP_LOW_SPEED_LIMIT=1`、`GIT_HTTP_LOW_SPEED_TIME=90` 通常可以推上去；同期 `gh api` 不受影响。
- 出包：默认自动——push 到 `mods` / `dev` 会出对应包，每三天定时也会（上游无新提交时跳过）。需要立刻出包时手动跑：改造线 `gh workflow run build-mods.yml --ref mods`，官方线 `gh workflow run build-sesame-ag.yml --ref dev`。
- 本机只做代码修改与同步（`git fetch` / `git push`），不打包，也不设本地定时打包任务。
- 只改文档或注释的提交在标题加 `[skip ci]`。
- 核对分支：`gh api repos/alearners/Sesame/branches/<分支> --jq .commit.sha`。
- 查看运行：`gh run list --limit 10`，或 `gh run list --workflow=build-mods.yml`。
- 仓库已关闭 Issues，`add_labels.yml` 与 `issue_close_question.yml` 属于空转，保留不影响构建。

---

## 9. 变更记录

- 2026-12-17：出包改为远端自动。`build-mods.yml` 恢复 push `mods` 与三日定时；`build-sesame-ag.yml` 恢复 push `dev`（含 tag `[0-9]*-*`）与三日定时，构建 job 条件恢复为 `always() && (dispatch || push || dev_updated == 'true')`；手动触发保留作兜底，本机不打包、不设本地自动打包。
- 2026-12-17：按实际口径修订文档——`mods` 改造仓库打包、`dev` 遵循上游更新打包，两条线都是仓库打包，`main` 只同步上游仓库；删除本机打包描述。
- 2026-12-16：新增本文件，并修订 `README.md` / `CONTRIBUTING.md`。
- 2026-12-12：`main` 压缩提交历史，保留最新代码快照。
- 2026-12-08：`dev-mods` 更名为 `mods`，构建脚本同步改名；`android.yml` 关闭 tag 触发，改为仅手动。
