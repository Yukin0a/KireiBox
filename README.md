<p align="center">
  <img src="./assets/readme/hero-dark.webp" width="100%" alt="KireiBox 运行在平板、折叠屏与翻盖手机上" />
</p>

<h1 align="center">KireiBox</h1>

<p align="center">
  为 Android 打造的视觉小说启动器。多引擎原生整合，封面自动匹配，横竖屏都好看。
</p>

<p align="center">
  <a href="https://github.com/Yukin0a/KireiBox/releases"><img src="https://img.shields.io/badge/下载-GitHub_Releases-1d1d1f?logo=github&logoColor=white" alt="从 GitHub Releases 下载" /></a>
  <a href="https://gitcode.com/Yukin0a/KireiBox/releases"><img src="https://img.shields.io/badge/国内镜像-GitCode-1d1d1f" alt="从 GitCode 镜像下载" /></a>
</p>

<p align="center">
  <img src="https://img.shields.io/badge/版本-0.5.0--alpha.20-8B5CF6" alt="版本 0.5.0-alpha.20" />
  <img src="https://img.shields.io/badge/Android-8.0%2B-3DDC84?logo=android&logoColor=white" alt="Android 8.0+" />
  <a href="./LICENSE"><img src="https://img.shields.io/badge/License-GPL--3.0-E11D48" alt="GPL-3.0" /></a>
</p>

<p align="center">
  <sub>KRKR · ONScripter · Tyrano · Artemis · Siglus · FVP · Winlator</sub>
</p>

<br/>

> [!NOTE]
> KireiBox 目前处于 Alpha 测试阶段，部分功能、界面细节和游戏兼容性仍在完善中。遇到问题欢迎通过 [GitHub Issues](https://github.com/Yukin0a/KireiBox/issues) 反馈。

<br/>

<p align="center">
  <img src="./assets/readme/looks-dark.webp" width="100%" alt="首页与外观：沉浸画廊、浅色书架、组件看板与主题强调色设置" />
</p>

<p align="center">
  <img src="./assets/readme/library-dark.webp" width="100%" alt="游戏库与封面：游戏库、启动面板、封面设置与封面来源排序" />
</p>

<p align="center">
  <img src="./assets/readme/engines-dark.webp" width="100%" alt="引擎与记录：全局引擎、KRKR 单作设置、游玩记录与设置页" />
</p>

<p align="center"><sub>界面均为 KireiBox 实机截图，演示用《9-nine-》系列封面版权归 PALETTE 所有。</sub></p>

<br/>

## 功能一览

<table>
  <tr>
    <td width="50%" valign="top">
      <h4>界面与外观</h4>
      <ul>
        <li>沉浸画廊、拟物书架、组件看板三种首页与效果预设</li>
        <li>跟随系统 / 浅色 / 深色主题，可选强调色</li>
        <li>竖屏、横屏与大屏布局，支持减少动态效果</li>
      </ul>
    </td>
    <td width="50%" valign="top">
      <h4>游戏库与封面</h4>
      <ul>
        <li>单个或批量扫描添加，自动识别引擎与启动入口</li>
        <li>搜索、收藏、状态标记与资料编辑</li>
        <li>四源混合封面匹配，可按置信度自动绑定，可限制仅 Wi‑Fi</li>
        <li>封面下载进度、取消与失败重试</li>
      </ul>
    </td>
  </tr>
  <tr>
    <td width="50%" valign="top">
      <h4>引擎与启动</h4>
      <ul>
        <li>内置 KRKR、ONScripter、Tyrano、Artemis、Siglus、FVP</li>
        <li>KRKR 单作设置渲染、性能与字体大小</li>
        <li>ONScripter、Artemis、Tyrano 全局设置屏幕方向</li>
        <li>经外置 Winlator 运行 PC 游戏，也可添加 Android 应用</li>
      </ul>
    </td>
    <td width="50%" valign="top">
      <h4>记录与同步</h4>
      <ul>
        <li>启动记录与游玩时长统计</li>
        <li>同步 NextMoe 游玩时长</li>
        <li>游戏内菜单「攻略」：按角色查看进线选项</li>
        <li>应用内检查、下载并校验新版本，每日最多自动检查一次</li>
      </ul>
    </td>
  </tr>
</table>

除封面搜索、元数据获取和版本检查等主动使用的功能外，KireiBox 主要围绕本地游戏库运行。

<br/>

## 支持的启动方式

| 类型 | 自动识别特征 | 启动方式 |
| --- | --- | --- |
| Kirikiri / KRKR | `.xp3`、`startup.tjs`、`config.tjs` | 使用内置 KRKR 引擎启动，可手动选择 XP3 入口 |
| ONScripter | `0.txt`、`nscript.dat`、`onscript.nt*`、`.nsa`、`.sar` | 使用内置 ONScripter 引擎启动 |
| Tyrano | `index.html` 及 Tyrano / Electron 目录特征 | 使用内置 Tyrano 引擎启动 |
| Artemis | `system.ini`、`system/first.iet`、`.pfs` | 使用内置 Artemis 引擎启动 |
| SiglusEngine | `Scene.pck` + `Gameexe.dat`；汉化补丁改名的 `scene.chs` + `Gameexe.chs` | 使用内置 Siglus 引擎（[siglus_rs](https://github.com/xmoezzz/siglus_rs)）启动；补丁放在根目录、原版数据在子目录（如 `StartData/GameData/data`）时自动叠加 |
| FVP（Favorite） | 根目录 `.hcb` 脚本 + `graph.bin`、`voice.bin` 等资源包 | 使用内置 FVP 引擎（[rfvp](https://github.com/xmoezzz/rfvp)）启动，按脚本内容自动区分 Shift-JIS / GBK 汉化 |
| PC（手动添加） | 添加游戏「Winlator 外置启动」选择游戏目录，自动选择启动程序 exe | 外置 Winlator（winlator-cn），首次使用需先创建容器 |
| Android 应用 | 应用包名与 Activity | 通过手动添加的应用条目启动 |

Android 应用目前不参与游戏目录自动扫描，需要通过应用内入口手动添加。

PC 游戏不内置运行环境，需要自行安装含外置启动功能的 [winlator-cn](https://github.com/hostei33/winlator-cn/releases)（v0.4.2.11.2 或更新版本）。

<br/>

## 下载与安装

前往 [GitHub Releases](https://github.com/Yukin0a/KireiBox/releases) 或国内的 [GitCode 发布镜像](https://gitcode.com/Yukin0a/KireiBox/releases) 下载最新测试版本。

**系统要求**

- Android 8.0（API 26）及以上
- 当前发布版本主要面向 `arm64-v8a` 设备
- 扫描游戏目录需要授予相应的文件访问权限
- KRKR 原生引擎在部分系统上可能需要“所有文件访问权限”
- 运行 PC 游戏需要另外安装 [Winlator-CN（hostei33 的 GitHub 项目）](https://github.com/hostei33/winlator-cn)
- 不同游戏和设备的兼容情况可能有所差异

<br/>

## 开发者

<details>
<summary><b>项目结构</b></summary>

```text
KireiBox/
├── app/
│   └── src/main/java/com/kireibox/
│       ├── LauncherActivity.kt  # 系统入口
│       ├── KireiBoxApp.kt       # Compose 根界面
│       ├── CoverLoginActivity.kt # 来源账号登录入口
│       ├── YukiHubApp.kt        # Application 初始化
│       ├── ui/
│       │   ├── home/           # 首页、画廊、首页几何与状态
│       │   ├── library/        # 游戏库、导入、详情、封面选择
│       │   ├── settings/       # 五个设置分组与页面状态
│       │   └── common/         # 共享控件、主题、颜色、动效
│       ├── data/               # 模型、数据库、扫描、封面、账号/同步、更新
│       └── launch/             # 权限、启动、会话、外部应用接入
├── engine/                     # 内置引擎的 Activity、JNI、原生库与资源
├── gradle/                     # Wrapper、版本目录、源码与发布 APK 检查
├── build.gradle
└── settings.gradle
```

KireiBox 使用 Kotlin、Jetpack Compose、Coroutines / Flow。页面调用具体数据对象，`data` 不依赖 UI，`engine` 不依赖应用页面。来源缓存仍按来源键分区，数据库、偏好文件和账号加密标识保持兼容。

封面导入链路

```text
选择目录 → GameScanner 检测引擎与目录封面
         → YukiCoreFacade 导入 → GameRepository 写入游戏库
         → 游戏库刷新 → CoverTaskQueue 为缺少封面的游戏查找在线来源
```

Gradle namespace 保留 `com.yuki.yukihub` 以稳定资源和构建配置访问；引擎类名、AIDL Binder 描述符与桌面入口 alias 保留系统兼容标识，自有源码实现集中在上述三个目录。`verifyFileSize` 对超过 600 行的源码提示职责检查，超过 800 行需说明原因；`./gradlew :app:verifyReleaseApk` 检查正式包的引擎文件与 arm64 ELF/ABI。

</details>

<details>
<summary><b>构建信息</b></summary>

- Application ID：`com.kireibox.app`
- 当前版本：`0.5.0-alpha.20`
- Version Code：`27`
- Min SDK：`26`
- Target SDK：`29`
- Compile SDK：`36`
- 主要发布 ABI：`arm64-v8a`

使用 JDK 17 或 21，并安装 Android SDK Platform 36、Build Tools 36.0.0、NDK 27.0.12077973 和 CMake 3.22.1。以仓库的 Gradle Wrapper 执行构建。

```sh
./gradlew test :app:lintDebug :app:assembleDebug
```

`gradle/libs.versions.toml` 统一管理模块共用的 Compile SDK、Min SDK 和依赖版本。应用版本、Target SDK 与签名配置位于 `app/build.gradle`。

账号功能使用用户自己的授权。Bangumi 可匿名搜索，也可在 App 内连接个人 Token；NextMoe 和 Hikarinagi 使用系统浏览器与 PKCE。构建时通过环境变量或不提交的 `local.properties` 提供公开的 `KIREIBOX_NEXTMOE_CLIENT_ID`、`KIREIBOX_HIKARINAGI_CLIENT_ID`，不要配置客户端密钥。

- NextMoe：注册公共原生客户端，回调为 `http://127.0.0.1/callback`；App 在运行时选择随机端口。
- Hikarinagi：注册公共移动客户端，回调为 `kireibox://oauth/hikarinagi`，允许 `openid profile catalog:read catalog:full offline_access`。
- 未配置客户端的来源会提示暂不能登录，不影响本地游戏库；配置 ID 本身不代表真实授权测试通过。
- 图片默认直接访问来源地址；来源被网络或 DNS 阻断时，可重试、切换来源或导入本地图片。已保存的封面与资料可离线使用。


</details>

<details>
<summary><b>发布流程</b></summary>

发布时只构建和签名一次，然后把同一个 APK 原件及已有的 `kireibox-update.json` 和 `.sha256` 附件上传到两个仓库的同名标签 Release，确保两边的 APK 字节一致。

</details>

<br/>

## 项目来源与致谢

KireiBox 基于 YukiHub 的 RinneMobile 分支开发。

本项目参考、学习或使用了以下开源项目：

- [RinneMobile](https://github.com/Weiss-UltimateSavior/RinneMobile)
- [YukiHub](https://gitcode.com/xm486/YukiHub)
- [KAMiGAL](https://github.com/ruizhishenri-commits/KamiGAL)
- [LunaBox](https://github.com/Saramanda9988/LunaBox)
- [ReinaManager](https://github.com/huoshen80/ReinaManager)
- Kirikiroid2 / Kirikiroid2Yuri
- OnscripterYuri
- Tyrano
- Artemis

感谢相关项目的作者、贡献者，以及所有参与测试和反馈的用户。

第三方源码、组件和原生引擎仍遵循各自的开源协议与版权声明，详细信息请参阅 [THIRD_PARTY_NOTICES.md](./THIRD_PARTY_NOTICES.md)。

<br/>

## 使用前说明

请仅使用本项目管理和启动你有权使用的游戏、应用或资源。本项目不提供游戏本体、破解资源、绕过授权的能力，也不支持任何违规用途。

## 反馈与贡献

欢迎通过 Issue 或 Pull Request 参与项目改进。反馈问题时，建议附上设备型号、Android 版本、KireiBox 版本、游戏引擎类型、问题截图、复现步骤和相关日志。

## 开源协议

KireiBox 采用 [GNU General Public License v3.0](./LICENSE) 开源。项目中包含的第三方组件和内置引擎仍遵循各自的许可证及版权声明。
