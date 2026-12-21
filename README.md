<h1 align="center">
  <img src="docs/readme/fallen-leaves-icon.svg" alt="Fallen Leaves app icon" width="52" height="52"> Fallen Leaves · 落叶
</h1>
<p align="center">
  <sub>See what your Android phone is using before deciding what to clear.</sub>
</p>
<hr>
<p align="center">
  Fallen Leaves is an offline Android cleaner. Open the app to see available RAM and tap <b>智能清理</b> (Smart cleanup) to run your selected actions. The <b>存储清理</b> (Storage) tab shows where your files take up space. The app runs on Android 7.0 or later without root or Shizuku. Its interface is in Simplified Chinese.
</p>
<p align="center">
  <a><b>Android 7.0+</b> for the basic app · <b>Simplified Chinese UI</b></a>
</p>
<p align="center">
  <a>[</a><a href="https://github.com/RC-9246/fallen-leaves/releases/download/v2.1.0/Fallen-Leaves-2.1.0.apk">Download Fallen Leaves 2.1.0</a>] ·
  [<a href="https://github.com/RC-9246/fallen-leaves/releases/download/v2.0.0/Fallen-Leaves-Lite-2.0.0.apk">Download Fallen Leaves Lite 2.0.0</a>] ·
  [<a href="https://github.com/RC-9246/fallen-leaves/releases/tag/v2.1.0">Release notes and source</a>] ·
  [<a href="https://github.com/RC-9246/fallen-leaves/releases/download/v2.1.0/SHA256SUMS">SHA-256 checksums</a>]
  <br><br>
  [<a><ins>English</ins></a>] [<a href="README.zh-CN.md">简体中文</a>]
</p>

<p align="center">
  <a href="https://github.com/RC-9246/fallen-leaves/blob/main/LICENSE"><img src="https://img.shields.io/badge/license-MITNC--1.0-red?style=flat" alt="MITNC-1.0"></a>
  <a><img src="https://img.shields.io/badge/ui_language-Simplified_Chinese-red?style=flat" alt="UI LANGUAGE"></a>
  <a><img src="https://img.shields.io/badge/Android%207.0%2B-blue?style=flat" alt="Android 7.0+"></a>
</p>
<br><br>

**Jump to:** [2.5.0 in development](#250-in-development) · [Which APK should I install?](#which-apk-should-i-install) · [Getting started](#getting-started) · [App organizer](#app-organizer) · [Home screen widgets](#home-screen-widgets) · [Build from source](#build-from-source)

<br>

## 2.5.0 in development

The download above is the published 2.1.0 release. The standard edition in this source tree keeps the three tabs and both home screen widgets.

- **Memory** adds a seven-day trend, before-and-after readings when switching apps, a weekly review and a one-time skip for selected apps on supported systems.
- **Storage** adds multi-folder review, duplicate checks, space targets and album review. Folder deletion is permanent. Supported media can go to the system trash after confirmation.
- **App organizer** adds storage changes, large idle apps, cache growth after a measured drop, optional notification counts and a permission review.

Pull down from the header of Cleanup scope or History. A short pull springs back. Leaving a changed scope offers Save, Discard or Keep editing. Done saves immediately. On Android 7 through 13, Advanced options can filter apps by name, package or selection. Clearing matches leaves other choices intact. Android 14 and later manage other apps’ background processes.

You can undo the last batch of deselections in Advanced options. A deliberate upward drag keeps the sheet open even after a pause. The memory chart has screen reader actions to switch days, jump to today and return to the week.

Searching files keeps existing selections. If a selection is hidden, show all selected items before reviewing them. Leaving the app dismisses the deletion prompt. Returning checks folder access again. On Android 13 and later, photos and videos request access separately.

Notification rankings now show today, yesterday or the last seven calendar days. If recording started today, yesterday is marked as unavailable. Unreadable counts are kept for a retry. Stopping and deleting the counts requires confirmation and leaves system notifications intact. The pinned tool appears first the next time you open the finder.

Tap or scrub the memory plot to inspect a day's retained samples. Select two readings to compare them. The difference reflects the entire device.

In duplicate review, you can ask to keep the earliest or latest modified copy in each group. Review the suggested selection and the paths before confirming permanent deletion. Album review adds large videos. On Android 11 and later, request restoration of visible trashed photos or videos through the system. The album trash cannot recover permanently deleted folder items. Storage history shows up to 30 recent file and album operations.

Use the magnifier on any tab to find 28 tools and pin one below Smart cleanup. Search app lists by app name or package and folder results by file name or path. Settings on the Memory tab lets you manage suggestions, automatic RAM sampling, reduced motion, folder access and local history. The Memory trend screen exports a CSV to a location you choose.

Path protection applies to folder and temporary-file review. Protect a file from its detail view, or add a folder to the protection list. Reapply protection after moving or renaming it. Album review is separate.

[2.5.0 local candidate notes in Chinese](docs/RELEASE-2.5.0.zh-CN.md) · [2.5.0 first review in Chinese](docs/REVIEW-2.5.0.zh-CN.md) · [2.4.0 feature and validation report in Chinese](docs/REVIEW-2.4.0.zh-CN.md) · [2.3.0 feature and validation report in Chinese](docs/REVIEW-2.3.0.zh-CN.md) · [2.2.0 guide to 20 earlier features](docs/REVIEW-2.2.0.zh-CN.md)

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

The **应用整理** tab keeps three everyday tools. Open a tool to enable the access it needs.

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
bash tests/test-everyday.sh
python3 tests/test-apk-alignment.py build/Fallen-Leaves.apk
python3 tests/test-apk-alignment.py build/Fallen-Leaves-Lite.apk
```

The APKs are written to `build/Fallen-Leaves.apk` and `build/Fallen-Leaves-Lite.apk`. Use `debug` in place of `release` for a debug build. The build keeps signing material outside the project. Set `FALLEN_LEAVES_SIGNING_DIR` to reuse your signing identity. An in-place upgrade requires the same signer as the installed copy. [Full build and test instructions](docs/LITE.md#build-and-test)

## License

[MITNC-1.0](LICENSE) covers RC-9246’s original code and documentation. Earlier contributions by others, including qianchen321’s README edits, remain under the [original MIT license](LICENSES/MIT.txt). Third-party components retain their own licenses.
