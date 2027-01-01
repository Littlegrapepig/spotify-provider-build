# AM 媒体增强 · Bridge 测试版

目标为 Android 版 Apple Music 7.1.0 (1635) 和 AM++ 1.7.6 系列独立播放器。未经手机实测。分支只使用 bridge/ 和 .github/workflows/media-bridge.yml，根目录旧工程不参与编译。

## 安装和回退

1. 保留原插件 ZIP，截屏记录设置。若安装了其他续播工具，测试时先停用，避免双重跳转。停用 Tcrrry 歌词增强，保留 AM++ 的替换播放器和歌词源。
2. 解开 GitHub Actions 下载的外层包一次，找到 ampp-media-integrations-1.5.0-bridge.1.zip。插件管理中导入该内层 ZIP，确认替换 dev.kifranei.ampp.media，开启下次启动启用，彻底停止并重开 Apple Music。不要删掉旧插件数据。
3. 首次载入尝试开启词幕、玻璃、iOS 设备控件和封面取色，关闭旧自动过渡。按需在设置调整，重新启动生效。词幕需原有接收端正常运行。状态页 clock、icon、menuRed 只表示注册或赋值情况，不能确认实际画面。旧版音量条仍遵循上游 ColorOS 限制。
4. 若异常，停用本插件重启，或用保留的原版包同 ID 覆盖并核对配置。无需清除 Apple Music 数据。

## 设备验收

- 有逐行歌词的原生曲和 AM++ 补全曲各试一次。检查词幕切歌、暂停、快进。若原生成功而补全失败，请区分歌词源并记录版本。
- 选择主色不同的两张专辑，切歌后看播放、暂停、前后切换图标。查看搜索页选中项、清除和光标。保留封面原色。Compose 自绘或自定义着色可能不匹配。
- 依次打开播放页更多、专辑更多、分享、简介、睡眠定时，核对可点、滚动、返回。专辑菜单和睡眠沿用旧玻璃实现。标准底部弹窗另尝试圆角与模糊，系统禁用模糊时使用半透明材质。
- 在睡眠定时标题点“自定义”，设置 1 分钟，再测试取消、切歌和锁屏。使用系统播放控制暂停，不终止宿主进程。强停期间不会运行定时任务。
- 切换扬声器、蓝牙、有线设备，核对输出图标和名称。系统未提供蓝牙名称时只能显示路由名。点按继续使用 AM++ 的输出选择器。
- 同一首播放至 00:45、01:15 和拖动后各强停一次，冷启动记录恢复误差。再测手动回拖、切换不同歌曲、接近曲终。仅在宿主恢复同曲且时长相近时尝试向前纠偏，最多两次。每半秒采样，保存最近一条本地记录，时长和曲目标识用于校验，24 小时后忽略。没有自动播放或自动重建队列。

## 来源和构建

[媒体增强 1.4.9](https://github.com/Kifranei/AM-plus-plus-media-plugin/tree/f7ce2de97f00664980c28e61002a2cd3bd34cdc5) 为基线，重新使用 [移除功能前的入口和设置页](https://github.com/Kifranei/AM-plus-plus-media-plugin/tree/2ab5d8f9cdce8c27e2654c9763f8eebf2e98adcf)。原工程与修改按 GPL-3.0 提供，保留原作者及第三方声明。适配参考 [AM++](https://github.com/Zennmn/AM-plus-plus) 和 [Tcrrry 的 SleepTimer 契约](https://github.com/tcrrry/Tcrrry-Lyrics-Plugin/blob/main/engine/src/main/java/com/tcrrry/playlisttools/SleepTimerHostContract.java)。独立实现，未打包 Tcrrry 的歌词菜单。

按工作流将上述媒体增强基线完整克隆到与 bridge 同级的 media 目录。进入 media，执行 python3 ../bridge/apply.py 和 ./gradlew :media-plugin:pluginZip :media-plugin:testDebugUnitTest。脚本必须从干净的固定基线运行一次。插件源码、测试和工作流均可在此分支获取。