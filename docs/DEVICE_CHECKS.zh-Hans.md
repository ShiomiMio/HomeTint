# 真机核对清单（ColorOS）

[English](DEVICE_CHECKS.md) · **简体中文** · [繁體中文](DEVICE_CHECKS.zh-Hant.md) · [日本語](DEVICE_CHECKS.ja.md)

模拟器（Pixel 桌面）测不到 ColorOS 专属的路径。每次修改挂钩代码或手机桌面更新后，按下面的顺序核对。日志能确认的项目只看日志，不在手机上操作。

## 0. 准备

```sh
adb connect <手机地址>
python -I tools/hook_precheck.py <从手机拉下的 OplusLauncher.apk>   # 重启桌面之前先跑，见 RELEASING.md
```

模块日志在 `/data/adb/lspd/log/modules_*.log`（需要 root）。ColorOS 上 HomeTint 的日志不会进 logcat。

```sh
adb shell su -c "grep -h 'moe.shiomi.hometint' /data/adb/lspd/log/modules_*.log | grep -v 'Loading\|Loaded' | tail -40"
```

## 1. 只看日志就能确认的

| 项目 | 日志里应有 | 不应有 |
|---|---|---|
| 挂钩全部装上 | `hooks installed for com.android.launcher, v… (<版本号>…)` | `install failed`、`skip hook` |
| 启动成功 | `launcher started, crash streak cleared` | `crash counted` |
| 动画中的莫奈图标 | `themed bitmaps active for animations`、`themed bitmaps: N built in M ms` | `themed bitmap failed` |
| 按应用记录图标状态 | `icon cache state: per app (…)` | `whole config`、`no config stamp` |
| 彩色图标（有图标库带彩色图标时） | `colour icons active (…)` | `colour icon failed`、`colour file … missing` |
| 改了设置后刷新 | `config changed (stamp …), refreshing icons` | `icon refresh failed` |
| 设置应用能连上模块 | （无 `status bridge unavailable`） | `status bridge unavailable` |

首页状态卡：`已激活` 表示状态通道正常。若显示“HomeTint 无法在桌面中启动”，状态卡上的“导出日志”会带上错误详情。

## 2. 需要看一眼的（几分钟）

1. 主屏幕：改一个应用的莫奈图标（应用图标 › 某应用），返回桌面，只有这个应用的图标变化，其他图标不闪。
2. 抽屉和搜索：彩色图标（如果用了带彩色图标的图标库）在抽屉、搜索、最近任务里显示，"裁剪为系统图标形状"时形状和系统图标一致。
3. 系统界面彩色图标（图标效果 › 在系统界面使用彩色图标，已开启时）：设置的应用列表、分享菜单里显示彩色图标。
4. 应用图标 › 网格视图：切到"彩色图标"，没有彩色图标的应用显示桌面上原本的图标（ART+），形状和桌面一致。
5. 图标包：新建一个图标包，在它的页面里"在桌面中使用"有"系统桌面"，点它进入主题编辑器，桌面 › 图标里能选到这个包（只预览，不必应用）。
6. 首页状态卡在桌面重启后几秒内变为"已激活"。

## 3. 出问题时

- 先导出日志（设置 › 故障排查 › 导出日志，或状态卡上的按钮）。
- `install failed` 后面的异常指明了挂钩；用 `tools/hook_precheck.py` 对照桌面的安装包，确认目标是缺失还是抽象方法。
- 不要删除 `app_icons.db`；`/data/oplus/uxicons` 只在确认后、先备份再写。

## 4. HyperOS（以主题图标的形式写入系统图标）

1. LSPosed：HomeTint 的作用域包含“系统框架”（打开开关时会申请）；重启后 logcat 有 `theme guard: N check(s) in system_server`，N ≥ 1。
2. 图标效果 › 在系统界面使用彩色图标：说明行没有提示问题；`/data/system/theme/icons` 中有 `META-INF/hometint.properties` 和 `res/drawable-xxhdpi/<包名>.png`；桌面和设置显示这些图标。
3. 等过主题校验（开机 30 分钟后，之后每 8 小时）：图标保持不变。
4. 更换壁纸：图标在一分钟内跟着变化。切换深色模式：图标重新写入后几秒内变化（HyperOS 4 的桌面本身没有深色图标）。正在使用其他应用时，图标在离开该应用后 15 秒内变化（最晚一小时后），该应用不会被重建。
5. 使用带时钟或日历的图标库或桌面图标包：图标随时间走动（图标文件中的 `layer_animating_icons/<包名>/`）；HomeTint 没有接管的应用保留主题的动态图标。
6. 图标为分层图片的主题（`res/drawable-xxhdpi/<包名>/0.png`、`1.png`）：HomeTint 没有绘制图标的应用保留主题的图标。
7. 重启手机且不打开 HomeTint：图标仍跟随深色模式。国行系统上，开关打开期间 HomeTint 的“自启动”权限为开启状态。
8. 关闭开关：恢复原来的图标，`/data/system/theme/.runtime/hometint` 被删除。
