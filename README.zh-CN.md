# FlipDuo

[English](README.md)

FlipDuo 是面向小米 MIX Flip 系列外屏的 LSPosed 模块及配套设置应用。本仓库提供 **0.7.21（189）** 的公开生产源码与必要构建文件，应用现有界面文案保留。

## 功能

- 自定义外屏导航控件、状态指示及通知／活动显示。
- 外屏原生应用列表可选三列或四列；“编辑”旁的搜索支持点击触感和左滑退出，并可开启双击空白处锁屏。
- 三合一与时钟的点按动作可分别设置，双行时钟支持自定义格式和预览。
- 支持应用旁侧的纯黑或实时模糊背景。
- 在「外屏应用显示」中按应用选择显示模式和内容大小。开启最近任务卡片长按功能后，也可以从外屏纵向最近任务中的单应用卡片直达该应用的显示设置。
- 「隐藏外屏状态」可为日历、通讯录与拨号、时钟、短信、录音机、计算器和兼容版本的相册选择普通布局，默认全关。
- 「跟随系统」也可按应用调整外屏内容大小（70%–110%）；100% 是系统原大小，与全屏模式的缩放分别保存。
- 可选通知全宽、已解锁外屏的原生通知长按菜单与带壳外屏截图。
- 外屏控制中心保留原生长按和避让镜头的横屏面板，另有独立开关修正转回竖屏后的卡片偏移。
- 可命名的本机外观方案，以及按Android用户选择已启用的外屏输入法。
- 可选重启截图、搜狗输入法小米版、外屏桌面和系统界面，由用户确认后通过Root执行。
- 关于页提供仓库入口，获取更新可选择蓝奏云或最新GitHub Release。

具体功能取决于系统固件和已启用的模块作用域。全屏内容可能延伸至物理镜头遮挡区域。

## 兼容目标

目标环境为初代 MIX Flip（`ruyi`）HyperOS 3，以及 MIX Flip 2（`bixi`）HyperOS 3／4。固件相关行为需要在对应设备上验证，兼容目标不代表每项功能已在所有固件上通过验收。

「设置 → 外屏行为 → 系统入口 → 恢复外屏通知长按菜单」默认关闭。升级后重载系统界面（SystemUI），开启此项后可在已解锁并展开的外屏通知列表长按。开启「通知全宽」时，长按的通知卡片也会加宽，菜单按钮沿用原来的镜头避让。已核对三种目标 ROM 的菜单和布局调用链。

在「设置 → 隐藏外屏状态」选中应用，授权对应的 LSPosed 作用域，再重新打开应用。Rust 相册使用单独的实验开关，默认关闭；现在按应用包类型和框架能力识别，不再限定机型、固件、相册版本或分包方式。实验保留实际窗口大小和缩放，普通首页能否完整显示仍待实机确认。旧版 Java 相册继续使用应用作用域。Rust 实验与「跟随系统」缩放都需要系统框架加载新版模块，升级后请手动重启手机再使用。

「设置 → 外屏行为 → 修正外屏控制中心旋转偏移」默认关闭，无需同时开启「外屏横屏适配」。横屏状态图标和通知清除按钮的位置已在 MIX Flip 2／HyperOS 4 获得用户确认；两款 HyperOS 3 目标分别核对了各自的 ROM，尚无这些改动的实机验收。升级后重载系统界面（SystemUI）以加载面板修正，重载外屏桌面（FlipHome）以加载搜索改动。

初代 MIX Flip 的 HyperOS 3 上，从外屏铃铛打开通知列表后，直接收起即可继续使用侧边按钮，不必先点进一条通知。更新后请重载系统界面（SystemUI）以加载此修复。

0.7.4 的“搜索”和“编辑”按钮外观已获用户验收。新版搜索手势和触感已经过主机与固件核对，实际手感仍以设备为准。实时模糊仍属试验功能，表现可能随视频内容和固件变化。

长按详情沿用原生操作和滚动，按显示器挖孔安全区紧凑排布，返回后恢复主面板透明度；需重载SystemUI加载这些改动。“解除外屏应用限制”开启时会重新判断已有拦截缓存，相关修正已核对ROM及逻辑，其他固件上的受影响应用仍待实机验证。该系统框架策略需要用户手动重启手机后加载。

应用停稳时，圆角和侧栏共用一层实时模糊。切换页面、上滑进入最近任务或展开通知时，模糊收回侧栏，转场结束后恢复。系统支持四角图层事务时保留不同圆角半径，其余固件沿用原有兼容路径。更新后请重载外屏桌面（FlipHome）和系统界面（SystemUI），使两宿主加载同一版本。

带壳截图适配已核对的系统截图1.6.3.44和1.6.3.47，同时保留旧现代管线与一代旧版流程；未知后续截图版本可能仍需单独适配。快速重启发送结束进程请求，由系统按需重新创建宿主；请求已发送不代表新版模块已加载。

快速重启使用最低支持版本（Android API 35）已有的接口读取结果。运行状态会区分宿主加载失败、正在重载和更新后仍需重载。

当前不包含微信输入法专项适配。旧微信选择保留，系统框架加载新版策略后交回原生或其他模块；仅更新APK不会替换旧宿主内已加载的Hook，也不会自动撤销框架已有作用域。

运行模块需要兼容的已 Root 设备，以及支持 libxposed API 101 或更新版本的 LSPosed 实现。管理应用使用 libxposed service API 102，并对需要较新框架的能力进行检查。

## 构建

需要JDK 17或随仓库Gradle版本支持的更高版本、Android SDK Platform 37（Android 17）、SDK Command-line Tools，以及Android Gradle插件要求的Build-Tools。首次构建需访问Google Maven、Maven Central和Gradle分发服务器。

将 `ANDROID_HOME` 指向自己的 Android SDK；也可以新建不提交的 `local.properties`，填写 `sdk.dir=<自己的SDK目录>`。

Gradle Wrapper固定使用9.6.1并校验分发包摘要；依赖版本见Gradle构建文件。

`lint.xml`仅对列明的LSPosed宿主接入类中有意使用的非SDK反射豁免`BlockedPrivateApi`检查，其他Lint检查继续启用。

```sh
./gradlew :app:assembleRelease --no-daemon --max-workers=1
```

生成的未签名APK位于：

```text
app/build/outputs/apk/release/app-release-unsigned.apk
```

默认 release 使用 R8 瘦身，保留 LSPosed 模块入口和通过反射读取的配置字段。本地构建需自行签名；如要覆盖安装 GitHub 版本，请使用 [Releases](https://github.com/lilyzhaun/flipduo/releases) 中的原签名 APK。

如需由本机调试密钥签名的开发包：

```sh
./gradlew :app:assembleDebug --no-daemon --max-workers=1
```

本源码发行不包含私有签名材料、测试源码、设备转储或开发日志；构建应用不需要这些文件。

## 目录

| 路径 | 内容 |
| --- | --- |
| `app/src/main/` | 管理应用、Android资源、清单及随包许可证 |
| `native-hook/src/` | Java模块实现及共享运行时代码 |
| `native-hook/resources/` | 模块入口与作用域声明 |
| `gradle/wrapper/` | 官方Gradle Wrapper与固定版本配置 |
| `licenses/` | 补充许可证全文 |

## 对应版本源码

**0.7.21（189）** 对应[完整源码标签 `v0.7.21`](https://github.com/lilyzhaun/flipduo/tree/v0.7.21)。自 0.7.19 起的变更见[更新日志](CHANGELOG.md#0721)，签名 APK 见[本版 Release](https://github.com/lilyzhaun/flipduo/releases/tag/v0.7.21)。

查阅旧版 0.7.9（177）请使用 [`v0.7.9-full`](https://github.com/lilyzhaun/flipduo/releases/tag/v0.7.9-full)；较早的 `v0.7.9` 标签只包含在 0.7.4 上补入的通知修复。

升级时使用覆盖安装以保留应用设置。通过ADB安装时，明确使用非增量方式：

```sh
adb install --no-incremental -r flipduo-0.7.21.apk
```

公开构建配置移除了私有仪器测试依赖和本机SDK路径，提供构建该版本所需的生产源码；它不承诺逐字节复现发布者签名后的APK。

## 许可证与来源

本项目包含GPL-3.0-only代码，以及从 [parallelcc/MixFlipMod](https://github.com/parallelcc/MixFlipMod) 和 [HyperCeiler](https://github.com/ReChronoRain/HyperCeiler) 适配的AGPL-3.0-only代码。两部分保留各自许可证，按两份许可证第13条组合。完整条款和来源见 [LICENSE](LICENSE)、[AGPL-3.0-only](licenses/AGPL-3.0-only.txt) 和 [NOTICE.md](NOTICE.md)。

分发受这些许可证覆盖的APK，需要履行对应源码及版权声明义务；应提供修改后应用的对应源码，仅提供上游项目链接并不充分。
