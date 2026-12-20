# 构建与测试星账本

[项目首页](../README.md) · [使用指南](GUIDE.md) · [数据与权限](PRIVACY.md)

## 本地构建

使用 JDK 17、Android SDK Platform 35 和仓库自带的 Gradle 8.9 Wrapper。在 Android Studio 打开项目根目录，或用 `ANDROID_HOME` 指向 SDK 目录。首次构建需要联网下载依赖。Windows PowerShell 将下列命令的 `./gradlew` 换成 `.\gradlew.bat`。

```sh
./gradlew testDebugUnitTest
./gradlew lintDebug
./gradlew assembleDebug
```

调试包位于 `app/build/outputs/apk/debug/app-debug.apk`。两种安装方式共用输出目录，连续构建时请先复制要保留的文件。

| 版本 | 构建参数 | Android 应用 ID |
| --- | --- | --- |
| 星账本 | 默认 | `com.autoledger.wechat` |
| 星账本·新版 | `-PparallelInstall=true` | `com.autoledger.wechat.next` |

应用 ID 沿用旧版，以便同签名的用户覆盖升级。两版的数据库、设置和系统权限相互独立。开发测试请使用独立设备或模拟器，避免覆盖个人账本。

## 代码入口

- [界面与状态](../app/src/main/java/com/autoledger/wechat/ui/)使用 Kotlin 和 Jetpack Compose。[关于页面](../app/src/main/java/com/autoledger/wechat/ui/screens/AboutPage.kt)从构建配置读取版本和安装类型。
- [后台服务](../app/src/main/java/com/autoledger/wechat/service/)接收通知和微信窗口事件。扩展识别前，先确认来源、金额、交易方向以及是否已入账。
- [权限清单](../app/src/main/AndroidManifest.xml)和[构建配置](../app/build.gradle.kts)决定可访问的系统能力和模型依赖。变更权限或保存内容时，请同步更新[隐私说明](PRIVACY.md)。

## 验证修改

[本地单元测试](../app/src/test/)覆盖交易解析、金额计算、账单导入和去重等逻辑。修改识别规则时，请同时给出一个应识别的虚构样例和一个应忽略的样例。例如，红包详情显示本人已领取的金额时才计收入，未拆开的红包和群红包总额不能直接入账。

在独立测试模拟器上运行[设备测试](../app/src/androidTest/)。

```sh
./gradlew connectedDebugAndroidTest
```

[GitHub Actions](../.github/workflows/build-apk.yml) 在主分支的应用或构建配置变更时运行单元测试并生成调试包。手动运行时，按目标选择一个模式。

| 输入 | 运行内容 |
| --- | --- |
| 保持默认 | 单元测试和调试包 |
| `device_tests` | 在临时 Android 15 模拟器运行设备测试 |
| `upgrade_to` | 填写已发布版本号，如 `3.2.2`，检查两个版本从 3.0.0 覆盖升级的情况 |
| `unsigned_release` | 运行单元测试，生成两份未签名的正式包及 SHA-256 摘要，保留一天 |

## 发布构建

```sh
./gradlew assembleRelease
./gradlew assembleRelease -PparallelInstall=true
```

每次构建都会写入 `app/build/outputs/apk/release/app-release-unsigned.apk`。发布前分别保存两份产物，在本地签名，并用 Android SDK Build Tools 的 `apksigner verify --print-certs` 和 `aapt dump badging` 检查签名、应用 ID、版本、名称及权限。若要覆盖已有安装，必须核实签名与已分发的对应版本一致。

请勿提交签名文件、口令、真实账单、聊天截图或设备日志。提交公开问题时，请使用[虚构样表](statement-example.csv)或替换所有个人信息后的最小示例。
