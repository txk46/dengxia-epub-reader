# 灯下

<img src="app/src/main/res/drawable-xxxhdpi/banner.png" width="420" alt="灯下">

给当贝 D5X Pro 投影仪（安卓 9）写的 EPUB 阅读器，装好以后只用遥控器就能操作。

当前版本 **1.0**：[下载安装包](https://github.com/txk46/dengxia-epub-reader/releases/latest)。怎么安装、按哪个键，见 [使用说明.pdf](使用说明.pdf)。

个人作品，和当贝公司无关。只在这款投影仪和两台安卓模拟器（安卓 9、Android TV 14）上测过，别的设备不保证能用。

## 能做什么

- **放书**：手机扫码传书，在电脑浏览器里拖进去，或者从 U 盘导入
- **看书**：中英文排版，单页或双页，六套配色，按时间切换日夜；字号、行距、边距、字体都能调
- **找地方**：目录、进度、搜索、书签，跳走以后可以回到原处
- **做记号**：选句划线，写批注，直接看这一页的注释
- **其他**：自动翻页、定时休息、阅读统计、备份和恢复

## 不支持的和已知问题

- 加密（DRM）的书打不开，竖排的书按横排显示，固定版式的图文书文字会比较零散。
- 应用刚启动就切走，再从文件管理器点开一本书，会自己退出一次，再点一次就好。展卷 1.0.1 已经改好这个问题，这里还没改。

## 测试情况

- 331 本 EPUB 批量解析和排版，没有失败。
- 投影仪实测（2026-12-21）：翻页从按键到出画面，中位 11 毫秒；连续看 30 分钟，没有弹出屏保。

## 隐私

不访问外网，没有广告和统计上报。传书服务只在「传书」页打开时运行，只接受局域网里的连接。

## 编译

需要 JDK 17 以上和 Android SDK 36。

```bash
echo "sdk.dir=$HOME/Library/Android/sdk" > local.properties
./gradlew :core:test :app:assembleDebug
```

- 编译结果：macOS 在 `~/Library/Caches/dengxia-build/app/outputs/apk/`，其他系统在 `app/build/outputs/apk/`。
- 正式包用 `./gradlew :app:assembleRelease`。签名密钥不在仓库里，缺了它，编出来的正式包没有签名，装不上。
- 调试包和正式版签名不同，不能互相覆盖。别为了装调试包去卸载正式版，书和进度会一起删掉。

| 目录 | 内容 |
| --- | --- |
| `core/` | 解析 EPUB、分段断行、排版，纯 Kotlin，可以在电脑上测试 |
| `app/` | 安卓部分：书架、阅读界面、传书 |
| `tools/` | 生成内置指南、拼音表、测试样书的脚本，说明书的源文件 |

## 许可

代码按 [MIT 许可](LICENSE) 开源，可以自由使用、修改和分发，保留版权声明就行。用到的组件各按自己的许可：

| 组件 | 许可 |
| --- | --- |
| 思源黑体、思源宋体、霞鹜文楷屏幕版、Literata | SIL OFL 1.1 |
| ZXing 3.5.4（二维码） | Apache-2.0 |
| 英文断词表 hyph-en-us | 保留版权声明即可使用 |

组件的许可全文在 `app/src/main/assets/licenses/`。

同一台投影仪上的另外两个应用：[展卷](https://github.com/txk46/zhanjuan-pdf-reader)（PDF）、[对白](https://github.com/txk46/duibai-video-player)（视频）。
