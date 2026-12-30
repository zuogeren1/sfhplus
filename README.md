# SlimeFunHelper+

[SlimeFunHelper-26.x](https://github.com/zuogeren1/SlimefunHelper-26.x) 的官方客户端扩展插件（`mod_id`: `slimefunhelper-plus`）。

> **注意**：本插件**不是独立模组**，必须与宿主 `SlimeFunHelper` 一起放在客户端的 `mods/` 目录中使用；它是纯客户端插件，**请勿放进服务端**。

---

## 环境与版本支持

| 项目 | 要求 / 说明 |
| --- | --- |
| Minecraft | `26.1.2` / `26.2` / `26.3` / `26.4(.1)`（按游戏版本选择对应 jar，`26.4.1` 包同时兼容 `26.4` 与 `26.4.1`） |
| 运行环境 | Fabric Client（`Fabric Loader >= 0.19.5`，`Java >= 25`，需安装 `Fabric API`） |
| 必装前置 | `SlimefunHelper` 宿主（需搭配宿主 `1.2.3.1` 及以上；`26.4 / 26.4.1` 需搭配 `1.2.3.1-fix2` 及以上；如需配套官方 `SlimefunHelper-Backport`，请查看本仓库 [`official-backport`](https://github.com/zuogeren1/sfhplus/tree/official-backport) 分支） |
| 可选联动 | `conflux-map`（`0.2.0`）、`Litematica` + `MaLiLib`、`Litematica-Printer`（Hana/Yur1Ca 分支，兼容 RC10 / RC14）、`QuickShulker`、`JEI`、`Baritone`、`Quick Menu (Renewed)`（均未安装时对应联动自动跳过） |

---

## 安装与上手

1. 从 [Releases](https://github.com/zuogeren1/sfhplus/releases) 下载对应 Minecraft 版本的插件 jar：
   - `SlimeFunHelper+-26.1.2-<版本>.jar`
   - `SlimeFunHelper+-26.2-<版本>.jar`
   - `SlimeFunHelper+-26.3-<版本>.jar`
   - `SlimeFunHelper+-26.4.1-<版本>.jar`（同时兼容 `26.4` 与 `26.4.1`）
2. 与同 MC 版本的 `SlimeFunHelper` 宿主 jar、`Fabric API` 一起放进客户端 `mods/` 目录。
3. **升级插件版本时请删除旧版 `SlimeFunHelper+*.jar`**，避免 Fabric Loader 因重复 `mod_id` 报错。
4. 进入游戏后，插件模块会自动并入宿主模块列表（同时聚合展示在 `SlimeFunHelper+` 分组下）：
   - 可在宿主 ClickGui 或自绘 `NewClickGui` 中查看并配置所有模块；
   - `CarbonRender`、`CustomModel`、`FriendWine`、`LocatorTrack` 支持在配置里绑定热键，也支持通过 `/sfh toggle <模块名>` 开关与 Tab 补全；
   - 若想让插件模块名显示为中文，可在 `Tasks` 分组的 `Settings` 中将「模块语言」从 `ENGLISH` 切到 `CHINESE`（仅切换插件模块显示名称，`NewClickGui` 保持英文，模块介绍、tooltip 与配置项保持中文）。

---

## 功能模块一览

| 模块 | 所属分组 | 默认状态 | 说明 |
| --- | --- | --- | --- |
| `LitematicaHelper` | `Tasks` | 关闭 | 投影助手（仅安装 `Litematica` + `MaLiLib` 时注册），配置页分「自动收集」「投影商店补全」「打印远程补货（装打印机时显示）」三个折叠分类：复用宿主 `ChestHistory` 与木棍选区白名单（支持锁定起点的范围半径、Baritone/包传送、未记录容器扫描、已破坏或单双箱形态变化容器自动清理、箱内潜影盒借出精确拆取并放回原箱/整盒取货、4 层递归合成树、工作台/2×2 自动合成、按需取盒与优先续装未满收集盒、收尾自动全装箱、开局暂存原背包至卸货箱并在结束后原槽位归位、QuickShulker 双模式、指定卸货容器、仍缺跳转商店补全），并整合原 `RemoteRestock` 打印机远程补货（`!!lh` / `!!litematicahelper`） |
| `PacketLimiter` | `Tasks` | 关闭 | 数据包限流器：在多人服务器中将客户端出站数据包速率控制在设定上限以内（自动跳过单人存档），防止打印秒破或高频连点触发服务器 `rate-limit` 被踢；支持排队保活优先 / 严格排队 / 丢弃三种策略、自定义优先或豁免包名、按服务器地址覆盖上限、限流告警以及抗锯齿实时速率曲线 HUD |
| `ShopHelper` | `Tasks` | 关闭 | 多商店全静默快捷买/卖、仅主动扫描写入目录缓存（防误录）、拼音/ID 搜索交易面板（`!!sh`，支持右键删除条目与价格悬浮提示）、投影材料列表商店补全引擎（JEI 递归买料/库存复用自动合成、缺上游原料物展开合成树、空潜影盒暂存/估盒/现合、Baritone 自动收盒存箱、周围箱子排除与缺失材料 Markdown 导出） |
| `AutoBeeydFarm` | `Survival` | 关闭 | 自动蜂场：在密闭蜂房或 Litematica 木棍选区内通过 Baritone 自动巡逻采集蜂蜜瓶/蜜脾，支持营火防蛰、掉落捡取与箱子存取补给循环 |
| `AfkBot` | `Tasks` | 关闭 | 后台挂机小号：在同进程支持多个轻量独立协议小号同时在线，提供独立多小号管理界面（`/!!afkbot gui` / 热键 / QuickMenu）与 `bots.json` 独立档案持久化（旧配置自动迁移）、离线 / IAS 正版账号与内嵌选择器、独立启停与错峰一键全启、总开关一键全停总闸、多号登录弹窗（`DialogScreen`）排队路由、独立带色聊天日志与代发消息 |
| `FastStonecutter` | `Inv` | 默认关闭 | 快捷切石：切石机界面内置「喷射」「锁」「切石」按钮与成品预览，支持历史配方记忆、单击补料选配方、`Shift + 点击` / 快捷键批量切 1 组或连续切完背包全部同类方块、自动喷射丢出，并严格校验物品组件防误切粘液物品 |
| `Hotbar` | `Inv` | 默认关闭 | 扩展快捷栏：同时展示多条背包快捷栏（支持纵向与横向超长排版）、滚轮防抖切栏换手，并提供视觉固定整行交换、单格借位、单格交换与仅预选模式 |
| `NewClickGui` | `Tasks` | 触发打开 | 全新自绘界面，含模块化开关列表（左侧分组栏支持小窗口滚轮滚动）、`ALL` 全局分组与「收藏」分组（全分组收藏模块置顶，原版 ClickGui 同步支持收藏分组与配置页右上角收藏星）、全配置页 `ALL` 跨文件全局搜索、所有配置页行尾重置按钮非默认高亮、搜索（含 Baritone 分类搜索框）、快捷键行右侧「运行一次」按钮与多种自绘控件；支持调节背景不透明度、界面动效、字体排版优化，也可开启「接管多人游戏界面的 ClickGui」用多人游戏右上角按钮打开 |
| `Settings` | `Tasks` | 全局配置 | 集中管理插件统一设置，提供「模块语言」（`ENGLISH` / `CHINESE`）、「JEI 纯客户端配方填充」（仅安装 JEI 时显示）、「MaLiLib 列表快捷填充」（在 Tweakeroo / Litematica 等文本列表编辑窗右上角提供物品/方块/生物网格选择器，仅安装 MaLiLib 时显示）以及 Hana/Yur1Ca 分支 `Litematica-Printer` 的数据包放置与宿主双挖联动开关 |
| `HostPatches` | `Tasks` | 按项独立开关 | 宿主补丁：集中控制插件侧对宿主与运行环境的全部修补开关，包含单次挖掘防误挖修复、双挖顺延下一刻起挖、容器缓存持久化修复、退出同步保存容器缓存、重写宿主创造飞行（自动迁移旧设置）、飞行挖掘修复最大离地高度限制防坠机、输入框右键快速清空与 26.3+ 越界键码崩溃兜底 |
| `CustomModel` | `Render` | 默认关闭 | 加载本地 `.ysm` 自定义玩家模型替换自身外观（**仅本地自己可见，不向服务端或他人同步**）；内置模型选择页、动作预览与动画轮盘（当前仍在持续打磨中） |
| `CarbonRender` | `Render` | 默认关闭 | 物品模型 GPU 实例化渲染（移植自 Carbon，以世界掉落物为主）：重复物品几何只上传一次并合并绘制；仅在 OpenGL 3.3 及以上启用，不支持或出错时自动退回原版，关闭后完全交还原版 |
| `ConfluxMapHelper` | `Survival` | 按需启用 | 与 `conflux-map` 联动的地图增强模块：支持全屏地图右键菜单（自定义指令、自动补全、复制坐标、`/!!travel to`、种子预测结构标点「已完成」红叉标记）、已加载区块边界绘制、旅行目标点同步、小地图连续缩放（`0.1` ~ `8`）、全屏地图内聊天输入框，以及将宿主标点显示或同步写入 Conflux 的 `SFH` 路径点分组 |
| `LocatorTrack` | `Render` | 默认开启 | 利用原版定位栏方位角与自身移动视差反推本地未加载实体的玩家大致坐标，作为附加行挂入宿主 `NameList` |
| `FriendWine` | `Render` | 默认关闭 | 纯客户端趣味渲染：让生物像果冻一样按节拍伸缩并原地旋转（不影响坐标、碰撞箱与实际判定），支持生物黑白名单、振幅/转速调整与内置/本地 `.ogg` 音频播放 |

---

## 配置文件与资源目录

- **插件主配置**：`config/slimefunhelper-plus/config.yml`
  - 统一存放插件各模块与 `NewClickGui` 的配置，不占用宿主配置目录。
  - 若升级自早期的独立配置（`conflux.yml` / `locator.yml`）或未拆仓前宿主配置中的 Conflux/定位栏配置，首次启动会自动迁移一次到 `config.yml`。
- **自定义玩家模型目录**：`config/slimefunhelper-plus/models/`
  - 将本地模型放入该目录（支持按子目录分类放置）后，在 `CustomModel` 配置页或模型选择界面即可浏览与切换。
- **商店助手缓存与导出目录**：
  - `config/slimefunhelper-plus/shophelper/servers/`：按服务器地址隔离缓存商品目录与价格信息；
  - `config/slimefunhelper-plus/shophelper/exports/`：投影缺失且不可补全材料的一键 Markdown 导出文件。
- **收藏、小号档案、白名单与地图标记持久化文件**：
  - `config/slimefunhelper-plus/favorites.json`：ClickGui / `NewClickGui` 收藏模块列表；
  - `config/slimefunhelper-plus/afkbot/bots.json`：`AfkBot` 多小号档案列表（首次升级自动从旧单号配置迁移）；
  - `config/slimefunhelper-plus/litematica-helper-whitelist.json`：投影助手白名单容器与指定卸货容器（按服务器与维度隔离，自动兼容读取旧 `litefetch-whitelist.json`）；
  - `config/slimefunhelper-plus/conflux/completed-structures.json`：Conflux 种子预测结构标点的已完成标记（按服务器/世界与维度隔离）。

---

## 反馈与开发构建

- 涉及本插件功能的问题或建议，请直接在本仓库提交 Issue，**不要向原版 `SlimeFunHelper` 作者反馈插件分支的问题**。
- **源码构建位置**：本仓库没有独立的 Gradle Wrapper，必须作为 `plugin/` 目录放到宿主仓库 [`SlimefunHelper-26.x`](https://github.com/zuogeren1/SlimefunHelper-26.x) 下，由宿主 `settings.gradle` 通过复合构建接入；单独 clone 本仓库无法编译。

```text
SlimefunHelper-26.x/
├── build/release/  ← 宿主四版本 jar（插件编译期依赖）
├── src/            ← 宿主源码
└── plugin/         ← 本仓库
```

在宿主仓库根目录执行（需配置 JDK 25）：

```bash
# 四版本编译检查
./gradlew -p plugin :26.2:compileJava :26.1.2:compileJava :26.3:compileJava :26.4.1:compileJava --console=plain

# 四版本打包并汇总到 plugin/build/libs/
./gradlew -p plugin :26.2:build :26.1.2:build :26.3:build :26.4.1:build --console=plain

# 启动宿主客户端联动调试（会自动构建并同步最新插件 jar 到宿主 run/26.2/mods）
./gradlew :26.2:runClient --console=plain
```

> 请勿对插件内的 `.java` 源码执行任何自动格式化器，否则会破坏多版本预处理器（`//#if` / `//$$`）注释标记。
>
> 若你在开发环境启动26.3遇到随机崩溃问题，请更新你的[JDK25](https://learn.microsoft.com/en-us/java/openjdk/download)至最新版本以修复[这个](https://mail.openjdk.org/archives/list/hotspot-runtime-dev@openjdk.org/thread/3YNXUW247GLMW6ZCOFUEGDGHNWIYT347/)问题

---

## 许可与第三方声明

- 本项目原创代码与资源采用 [GNU General Public License v3.0 或更高版本（GPL-3.0-or-later）](LICENSE) 协议开源（按“现状”提供，不作任何担保）。
- 本项目可能包含借用或移植自第三方项目的代码与资源，它们保留各自原始许可与版权归属，不因位于本仓库而改为 GPL-3.0（完整资产声明见 [`src/main/resources/NOTICE`](src/main/resources/NOTICE)）：
  - **Carbon**（[CHUJIAN-afk/Carbon](https://github.com/CHUJIAN-afk/Carbon)，Copyright (c) 2026 FirstSight，MIT License）：`CarbonRender` 物品实例化核心与着色器移植自其 `26.1.2-neoforge` 分支。
  - **YesSteveModel / YSM**（Apache License 2.0；内置默认模型动画资产按原项目声明为 CC0）：用作自定义模型缺失动画时的内置默认动作兜底。
  - **YSM 格式读取、加密与 Zstd 解压工具代码**（Copyright (c) 2026 Marciken，MIT License；内含 Apache-2.0 Zstd 派生实现）：各自源码文件头部均保留原始版权与许可声明。
  - **ImageStream**（`com.github.TartaricAlkaline:ImageStream`）：用于模型贴图解码，打包时直接打入插件 jar。

