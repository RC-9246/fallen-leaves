# 落叶

落叶是一款离线 Android 清理应用。打开首页就能看到可用运行内存，点「智能清理」即可按自己的选择整理。底部的「存储清理」可以查看哪些文件占空间。支持 Android 7.0 及以上，无需 Root 或 Shizuku。

**[下载落叶 2.0.1](https://github.com/RC-9246/fallen-leaves/releases/download/v2.0.1/Fallen-Leaves-2.0.1.apk)** · [下载落叶 Lite 2.0.0](https://github.com/RC-9246/fallen-leaves/releases/download/v2.0.0/Fallen-Leaves-Lite-2.0.0.apk) · [发行说明和源码包](https://github.com/RC-9246/fallen-leaves/releases/tag/v2.0.1) · [SHA-256 校验](https://github.com/RC-9246/fallen-leaves/releases/download/v2.0.1/SHA256SUMS) · [English](README.md)

## 我该装哪个？

| 应用 | 适合谁 | 旧版怎么升 |
| --- | --- | --- |
| **落叶** | 想一键整理运存、查看文件占用的人。第一次安装就选这个。 | 落叶 2.0.0 和带「智能清理」首页的 1.4.0 都可直接覆盖升级。包名为 `dev.pagetrim.everyday`。 |
| **落叶 Lite** | 想看详细运存指标、测应用切回或使用 Shizuku 工具的人。原有的可选 Root 工具也在这里。 | 原先从 GitHub 安装落叶 1.8.4 或更早的同包名版本，直接安装 Lite。包名为 `dev.pagetrim.app`。 |

两款应用可以并装。覆盖安装对应版本会沿用该应用的设置和记录。[Lite 使用手册](docs/LITE.zh-CN.md)

## 第一次使用落叶

1. **选择清理项目。** 首次打开可以直接用推荐设置，也可以逐项选择。推荐设置会整理落叶自己用完的运行内存，并在检查文件时预选旧临时文件。
2. **整理运行内存。** 首页的「清理范围」会列出系统当前能确认在后台、可参与整理的应用。「高级选项」里可以调整完整应用清单和文件预选。Android 14 及以上由系统管理其他应用的进程。两款落叶使用相同的可用运存口径，读数单位为 GiB。
3. **查看存储占用。** 在「存储清理 → 存储分析」选一个文件夹，即可按类型查看大小、数量和最大的三个文件，之后可以点「重新分析」更新。分析只需要读取权限。清理文件时可以另选文件夹，核对清单并确认后才会删除。页面还提供大文件、应用缓存和系统空间管理入口。

## 把落叶放到桌面

在「运行内存」或「存储清理」页点「添加桌面小组件」，即可添加对应的卡片。也可以长按桌面空白处，在小组件列表的「落叶」下选择。

- **运行内存**显示当前可用运存。点读数进入运存首页，点「智能清理」按已选范围整理。第一次使用时先在落叶里选好范围。
- **存储空间**显示内部存储剩余容量。点读数进入存储页，点「存储分析」可以查看自己选的文件夹。

卡片标有读数的更新时间，点右上角可立即刷新。把卡片拉宽还能看到总容量。

## 从源码构建

使用 JDK 17、Android SDK Platform 37.2、Build Tools 37.0.0 和 NDK r27c。以下命令在项目根目录运行。

```sh
./build.sh release
./build.sh release lite
python3 tests/test-apk-alignment.py build/Fallen-Leaves.apk
python3 tests/test-apk-alignment.py build/Fallen-Leaves-Lite.apk
```

安装包分别生成在 `build/Fallen-Leaves.apk` 和 `build/Fallen-Leaves-Lite.apk`。需要调试包时将 `release` 改为 `debug`。签名保存在项目外，使用 `FALLEN_LEAVES_SIGNING_DIR` 指定目录。自行构建的 APK 需要匹配的签名才能覆盖已有安装。[完整构建与测试说明](docs/LITE.zh-CN.md#构建和验证) · [MIT 许可证](LICENSE)
