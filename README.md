# Fallen Leaves · 落叶

Fallen Leaves is an offline Android cleaner. Open the app to see available RAM and tap **智能清理** (Smart cleanup) to run your selected actions. The **存储清理** (Storage) tab shows where your files take up space. The app runs on Android 7.0 or later without root or Shizuku. Its interface is in Simplified Chinese.

**[Download Fallen Leaves 2.1.0](https://github.com/RC-9246/fallen-leaves/releases/download/v2.1.0/Fallen-Leaves-2.1.0.apk)** · [Download Fallen Leaves Lite 2.0.0](https://github.com/RC-9246/fallen-leaves/releases/download/v2.0.0/Fallen-Leaves-Lite-2.0.0.apk) · [Release notes and source](https://github.com/RC-9246/fallen-leaves/releases/tag/v2.1.0) · [SHA-256 checksums](https://github.com/RC-9246/fallen-leaves/releases/download/v2.1.0/SHA256SUMS) · [简体中文](README.zh-CN.md)

## Which APK should I install?

| App | Choose it for | Updating an existing installation |
| --- | --- | --- |
| **落叶 · Fallen Leaves** | One-tap RAM cleanup and folder analysis. Start here for everyday use. | Install over Fallen Leaves 2.0.x or the 1.4.0 app with Smart cleanup on its home screen. Its application ID is `dev.pagetrim.everyday`. |
| **落叶 Lite · Fallen Leaves Lite** | Detailed RAM diagnostics, app-return measurements and optional Shizuku or root tools. | Install over the previous GitHub APK, including 1.8.4. Its application ID is `dev.pagetrim.app`. |

Both editions can be installed side by side. Updating the matching edition preserves its settings and history. [Lite user guide](docs/LITE.md)

## Getting started

1. **Choose a cleanup plan.** Accept the recommended settings on first launch or choose individual actions. The recommended plan reclaims the app’s own unused memory and preselects old temporary files during file review.
2. **Review memory cleanup.** The home screen’s cleanup scope lists eligible apps that Android currently reports in the background. Advanced options keep the full selection list and file preferences. On Android 14 and newer, Android manages other apps’ processes. Both editions use the same available-memory reading in GiB.
3. **Explore storage.** Select a folder in Storage analysis to see sizes by file type, counts and the three largest files. The analysis needs read access and can be refreshed. To clean files, choose a folder, review the selections and confirm deletion. Storage also offers large-file review, app cache settings and the system space manager.

## App organizer

The **应用整理** tab groups three tools. Open a tool to enable the access it needs.

- **Notification review** groups active notifications by app and available channel. Select individual notifications to dismiss, or open the channel’s system settings. Ongoing notifications and group summaries are protected. Notification contents are viewed locally.
- **Idle apps** uses up to one year of system usage records. Filter for at least 30 or 90 days since last use, mark an app to keep, review its permissions, or open its Android details to review or uninstall it. The full list also shows apps with no readable usage record.
- **Permission manager** shows requested sensitive permissions and grant states for visible launcher apps. Filter by category, open an app’s system settings to change a permission, and return to see its updated state.

## Home screen widgets

On the Memory or Storage tab, tap **添加桌面小组件** to add that tab’s widget. You can also long-press the home screen and look under **落叶** in the widget picker.

- **运行内存 (Memory)** shows available RAM. Tap the reading to open Memory, or tap Smart cleanup to run the same plan as the home screen. On first use, open the app and choose your plan.
- **存储空间 (Storage)** shows available internal storage. Tap the reading to open Storage, or tap Storage analysis to inspect a folder you choose.

Each widget shows when its reading was taken. Tap the refresh icon to update it. A wider widget also shows total capacity.

## Build from source

Use JDK 17, Android SDK Platform 37.2, Build Tools 37.0.0 and Android NDK r27c. Run these commands from the project root.

```sh
./build.sh release
./build.sh release lite
python3 tests/test-apk-alignment.py build/Fallen-Leaves.apk
python3 tests/test-apk-alignment.py build/Fallen-Leaves-Lite.apk
```

The APKs are written to `build/Fallen-Leaves.apk` and `build/Fallen-Leaves-Lite.apk`. Use `debug` in place of `release` for a debug build. The build keeps signing material outside the project. Set `FALLEN_LEAVES_SIGNING_DIR` to reuse your signing identity. An in-place upgrade requires the same signer as the installed copy. [Full build and test instructions](docs/LITE.md#build-and-test) · [MIT license](LICENSE)
