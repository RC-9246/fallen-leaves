<h1 align="center">
  <img src="readme/fallen-leaves-icon.svg" alt="Fallen Leaves app icon" width="52" height="52"> Fallen Leaves Lite · 落叶 Lite
</h1>
<p align="center">
  <sub>See where your Android memory goes before deciding what to reclaim.</sub>
</p>
<hr>
<p align="center">
  Fallen Leaves Lite continues the Shizuku edition as an offline RAM diagnostic tool. Read available memory, file cache, swap and memory pressure where the kernel exposes it. Start without root; grant extra access only for the specific tools you need.
</p>
<p align="center">
  <a><b>Android 7.0+</b> for the basic app · <b>Simplified Chinese UI</b></a>
</p>
<p align="center">
  <a>[</a><a href="https://github.com/RC-9246/fallen-leaves/releases/download/v2.0.0/Fallen-Leaves-Lite-2.0.0.apk">Download Lite APK · 2.0.0</a>] ·
  [<a href="https://github.com/RC-9246/fallen-leaves/releases/tag/v2.0.0">Release notes and source</a>] ·
  [<a href="https://github.com/RC-9246/fallen-leaves/releases/download/v2.0.0/SHA256SUMS">SHA-256</a>]
  <br><br>
  [<a><ins>English</ins></a>] [<a href="LITE.zh-CN.md">简体中文</a>]
</p>

<p align="center">
  <a href="https://github.com/RC-9246/fallen-leaves/blob/main/LICENSE"><img src="https://img.shields.io/badge/license-MITNC--1.0-red?style=flat" alt="MITNC-1.0"></a>
  <a><img src="https://img.shields.io/badge/ui_language-Simplified_Chinese-red?style=flat" alt="UI LANGUAGE"></a>
  <a><img src="https://img.shields.io/badge/Android%207.0%2B-blue?style=flat" alt="Android 7.0+"></a>
</p>
<br><br>

**Jump to:** [Why Fallen Leaves?](#why) · [Permissions](#access) · [First run](#first-run) · [Device evidence](#device-evidence) · [Build and test](#build-and-test)

<br>

<a id="why"></a>

## Why Fallen Leaves?

**Start with the question “Is the phone under memory pressure?” rather than “How much RAM can I free?”** High RAM usage by itself can reflect useful cached data. Compare available memory and, where readable, PSI (time tasks spend waiting on memory) before changing anything.

| If you already use… | What Fallen Leaves adds |
| --- | --- |
| **Android's memory screen or a RAM widget** | A live trend and more context: file cache, reclaimable kernel objects, logical swap, and available PSI. Record and export a short trace to compare the same workload across phases. |
| **[SD Maid SE](https://sdmse.darken.eu/setup)** | A different focus. SD Maid SE is a better fit if cleaning files and app disk caches is the main goal. Fallen Leaves distinguishes **disk space, resident file pages and process RAM**, so a reduction in one is not presented as a gain in another. |
| **[Perfetto](https://perfetto.dev/docs/case-studies/memory)** | A convenient on-device first check, with quick trends and selected readbacks. Use Perfetto instead for detailed system or allocation traces; Fallen Leaves is not a heap profiler or a leak detector. |

On supported devices, Fallen Leaves can request scoped reclaim and show what changed afterward. **A larger free-RAM number is not proof that apps got faster.** [Detailed comparison and test methods (Chinese)](COMPARISON.zh-CN.md)

<a id="access"></a>

## What works with each level of access?

| Access | Use it for | Main limitation |
| --- | --- | --- |
| **No root, no Shizuku** | RAM/swap dashboard and short trend, optional background reminders, local CSV export, and opening Android app settings. | Missing system counters stay missing. Per-app storage statistics require Android 8+ and optional Usage Access. |
| **Optional ADB-mode Shizuku** | On Android 8+, explicitly authorize targeted app-memory reads and HWUI window-frame measurements. | Android and the selected app decide which process data and frame history are actually available. |
| **Optional root** | Manually request supported reclaim operations, such as selected file pages or eligible kernel objects, and inspect before/after results. | Root cannot add a missing kernel interface. Re-reading evicted pages or returning to an ended app can cost time. |

<a id="first-run"></a>

## First run: a useful test without root

1. Open **运存** (Memory) and look at **available RAM**, not just the used percentage. Check swap and memory pressure if the phone supplies them.
2. Open the trend, start a short recording, and mark a baseline. Repeat an everyday action that feels slow, then return to compare the samples and export CSV if you want to keep them. Gaps while the dashboard is away are not measured data.
3. If you want background monitoring, begin with **alerts only**. Use a targeted action only if you know which resource you intend to reclaim. Compare recovery or app-return behavior, not just the immediate RAM number.

<a id="device-evidence"></a>

## What has actually been tested?

| Environment | Evidence | Limit |
| --- | --- | --- |
| **OnePlus 8T · HydrogenOS 11 · Horizon 4.19, slot B** | The [1.8.0 test record](VALIDATION-1.8.0.md) reports five repeated reads of Fallen Leaves process and zRAM metrics and five trials on temporary files in the real Download backend, with content verification. | This kernel lacks a memory cgroup controller. Anonymous reclaim via a memory cgroup was unavailable there. These are previous-version tests, not a blanket 1.8.4 device certification. |
| **Android 7 and Android 17 emulators** | The [1.8.0 tests](VALIDATION-1.8.0.md) exercised file-range reclaim on 4 KiB and 16 KiB page setups. In five trials per emulator, the selected 1 MiB dropped to zero resident pages, the other 3 MiB stayed resident and file contents matched. | Controlled test files in emulators, not a claim of a fixed reclaim amount or speedup on any physical phone. |

For an [issue report](https://github.com/RC-9246/fallen-leaves/issues/new), include your phone, exact ROM/Android and kernel, Fallen Leaves version, access mode, and which reading or action was missing. Redact private file paths and device IDs.

## Themes and home-screen widgets in 1.8.4

Open **运存 → 主题包** to select one of six built-in layouts. The app saves the selection and updates the widget colors. **设置 → 界面与提示** also lets you choose the light or dark appearance independently.

Add **可用运存与监控** (available memory) or **文件页与 Root 回收** (file cache) from the memory page or your launcher. Tap the reading for the dashboard, refresh for a fresh sample, or resize for more detail. The memory widget opens monitor settings on any supported phone. The root widget opens a confirmation before requesting file-page reclaim.

The ADB Shizuku integration can measure the selected app’s HWUI window frames. The **运存监控** Quick Settings tile opens monitor settings. Install directly over 1.8.0 to retain measurement history, monitoring preferences and individual feature switches.

## Using the app

Requires Android 7.0 or newer. Open **运存** to see the dashboard. You can read it and open Android's per-app settings without granting root. Grant access through a compatible root manager, such as KernelSU, only if you want the privileged actions below.

Tap **设置** at the top of any tab to open appearance and prompt settings. Choose System, Light or Dark and tap Save. You can also turn off success dialogs for manual memory reclaim, per-process trim requests and diagnostic cleanup. Results remain in **记录** (History). Errors and partial results still appear.

| Control | What it does | Access |
| --- | --- | --- |
| Memory dashboard | Three independently collapsible groups remember their layout. RAM and swap show used, available, total and percentage. The cache section shows estimated file cache, reclaimable slab, their share of total RAM and memory pressure if exposed. RAM and swap change color at 70% and 90%. The blue cache indicator reflects size. | No root |
| Available RAM trend | Samples every second while the memory page is visible. Shows up to two minutes of local readings, a graph and a text summary. Sampling gaps are visible. | No root |
| Storage ranking | In **存储 → 应用占用排行**, grant Usage Access in Android settings to rank eligible user apps by cache size or total disk usage. Tap an entry to open system settings. Total includes cache once. Unavailable values are labeled. | No root, optional Usage Access |
| Memory monitor tile | Add **运存监控** in Quick Settings to see whether the monitor is running. Tap to configure alerts or reclaim memory in Fallen Leaves itself. | No root |
| Memory reclaim | Save a combination of clean file pages and reclaimable filesystem objects for the main button. The single-action menu runs one area without changing the combination. Select “Do not ask again” and confirm to skip future file-page prompts, including for the tile. The memory tab can turn the prompt back on. Operations that include kernel objects always show a pause warning. Results show before and after readings. | Root |
| Quick Settings tile | Add **回收文件页** in the system tile editor. Tapping it requests file-page reclaim. | Root |
| Background apps | Select an eligible cached user process and send a memory-trim request. The app rechecks its identity and cached state before sending. The recipient decides what to release. Android 14 and later may ignore the request. | Root |
| Automatic monitoring | Enable any combination of RAM usage (1–99%, preset 90%), sustained PSI (1–99%, preset 10%, where readable) and an interval (1–1440 minutes, preset 30). All start off. Conditions met on the same check produce one action in the selected mode. Use the ongoing notification to edit or stop monitoring. | No root for alerts or local reclaim. Root required for system file-page reclaim. |
| App cache | Open the selected app's Android details page. To remove temporary files, choose **Storage → Clear cache** there. **Clear storage/data** erases that app's data. | No root |
| Old diagnostics | Preview eligible files, select individual entries and confirm permanent deletion. The preview reports allocated disk space. | Root |

The usage threshold requires three qualifying 30-second samples and has a 30-minute cooldown. Re-arming normally requires usage to fall three percentage points below the threshold. For settings of 1–3%, falling below the threshold is sufficient. The interval operates independently of this cooldown. If Android suspends the service, missed intervals are coalesced into one at the next opportunity. Changing active settings restarts the interval. Monitoring requires enabled notifications.

**Background monitoring (1.4.2 and later).** Enable monitoring under **运存 → 自动监控**. A foreground-service notification stays visible while using other apps, after removing the Fallen Leaves task from Recents, and while the screen is locked. If Android recreates the service after terminating its process, it restores the active mode and interval deadline. Sleep can delay checks, and missed intervals coalesce into one. Explicitly stopping the service, force-stopping the app, or losing power requires a new manual start. An independent, default-off switch can resume a session that was active at an orderly system shutdown. Android must deliver its shutdown broadcast in time for the active service to save its state. If delivery times out, start monitoring manually. On first unlock the app starts a fresh interval if monitoring and notifications are permitted. [Android service restart behavior](https://developer.android.com/reference/android/app/Service#START_STICKY)

On a OnePlus 8T running HydrogenOS 11, if the monitoring notification stays visible but scheduled actions stop appearing in History while the screen is locked, choose **Settings → Battery → Battery optimization → 落叶 (Fallen Leaves) → Don’t optimize**.

## New in 1.8.0

Each manual feature has its own switch, initially off.

| Entry on the memory tab | What you can measure or reclaim |
| --- | --- |
| App usage and background management | Inspect a process’s memory breakdown, read Android’s existing process history by app and version, and compare a target before reclaim, after reclaim and on return. The app can read its own breakdown without root. Cross-app measurements depend on authorization and on the fields exposed by Android. |
| App usage and background management → HWUI frame times | Select a user app with ADB-mode Shizuku on Android 8 or later, or with root. Read the median and P95 for completed frames in its main process. To measure a particular interaction, mark a start, use the app, then return and read frames since the marker. The system keeps a limited history for each window. |
| Advanced → File cache | Preview resident pages by file interval. On supported kernels and file descriptors, the report can also include dirty and writeback pages. |
| Advanced → Kernel and drivers | Request a byte budget of anonymous-page reclaim for an eligible cached app with its own memory cgroup. The kernel controls the result. The tested OnePlus 8T B kernel lacks the memory controller. |
| Advanced → Device review | Read original, compressed and allocated bytes per zRAM device alongside the two compression ratios. An independent game-frame control samples presentation intervals for the selected layer when SurfaceFlinger exposes timestamps. |

[1.8.0 device validation](VALIDATION-1.8.0.md) · [Android memory reports](https://developer.android.com/tools/dumpsys) · [zRAM statistics](https://docs.kernel.org/admin-guide/blockdev/zram.html) · [Linux memory cgroups](https://docs.kernel.org/admin-guide/cgroup-v2.html)

## New in 1.7.0

All four groups below are opt-in. The two file operations have separate switches and run only on manual confirmation.

| Where | What you can measure or change |
| --- | --- |
| Memory → Advanced → File cache | Choose one local document, or use the separate **Root** switch for one file in the real Download directory. Enter a starting offset and length in KiB, up to 128 MiB per request. The app rechecks file identity, rounds inward to whole system pages and reports the effective byte interval and its resident pages before and after. Shared storage can accept the advice while hiding the backing inode’s residency. |
| Memory → Automatic monitoring | On kernels where the app can read memory PSI, you can trigger your chosen monitoring mode on sustained memory stalls. The service checks the kernel’s ten-second average every 30 seconds. Three consecutive readings at or above the configured percentage trigger the action. The trigger re-arms at half the threshold and shares a 30-minute cooldown with the RAM-usage threshold. A missing reading interrupts the sequence. [Linux PSI](https://docs.kernel.org/accounting/psi.html) |
| Memory → Seven-day memory history | While your monitor runs, save at most one system sample per 15-minute slot, up to 672 slots over seven days. See each day’s observed low and high available RAM, export timestamped RAM, logical swap use and available PSI to CSV, or clear the local history. Sleep gaps remain visible. Disabling recording stops new writes. |
| Memory → Root-free diagnostics → Monitor mode and process exits | On Android 11+, optionally attach the latest monitor mode and its timestamp to this app’s own Android process-exit records. Review up to 15 records with the reported reason, process importance and last sampled PSS/RSS where available. Android controls retention and can throttle marker updates. A marker helps reconstruct the session. It cannot establish what caused an exit. [Android process exit information](https://developer.android.com/reference/android/app/ApplicationExitInfo) |

In five trials on each emulator, evicting the 1 MiB interval starting at offset 1 MiB in a 4 MiB test file removed all 256 selected pages on Android 7 and all 64 on Android 17. The other 3 MiB stayed resident and each file checksum matched. [Release tests and conditions (Chinese)](VALIDATION-1.7.0.md) · [Comparison with other tools (Chinese)](COMPARISON.zh-CN.md)

## New in 1.6.0

| Where | Controls and measurements |
| --- | --- |
| Memory → Trend | Start a two-minute foreground recording, mark segments and export CSV using the system document picker. Up to 121 samples include elapsed time and sample spacing in milliseconds, RAM and swap in bytes, and available PSI percentages. Returning to the page starts a new segment. Stopping freezes the samples for export. Starting again opens a new trace. |
| Memory → Root-free diagnostics | Independently enable the app's own resident and proportional memory readings, ART garbage-collection counters, and system working-set refault and direct-reclaim counters where available. Compare two samples within the same process. ART object-byte counts and physical RAM measure different things. |
| Memory → App usage and background management | On Android 8+, optionally connect to Shizuku 13+ running as the ADB shell with explicit manager authorization. Separate switches and per-target confirmation cover reading one app’s identifiable main and private processes, and asking Android to end eligible background processes. The latter may cause a cold launch. These actions are manual. [Shizuku client documentation](https://github.com/RikkaApps/Shizuku-API) |
| Advanced → Kernel and drivers | Separate root-only manual actions target a named DMA-BUF idle page pool or a deferred-free queue when the kernel exposes the matching driver interface. The scan budget is approximately 1 MiB in base pages. Compound pages and concurrent activity can affect the driver counters. The tested OnePlus 8T kernel exposes neither interface. |

Android 7 supports the dashboard, volume capacity, usage history and background reminders. Per-app storage statistics require Android 8+. On the main screen, controls expose button semantics and keyboard navigation preserves tab focus. [Comparison with other tools and Android mechanisms (Chinese)](COMPARISON.zh-CN.md)

[Release test results and reproduction steps (Chinese)](VALIDATION-1.6.0.md)

## Root-free tools in 1.5.0

| Open | What it does |
| --- | --- |
| Memory → Automatic monitoring | Select cleanup of Fallen Leaves itself and independently enable Java GC, SQLite memory release, or a native allocator purge (Android 9+). Use a timer or an occupancy threshold and optionally require Android’s low-memory signal. History records the SQLite byte count and the outcome of the other requests. Reminder and root modes are still available. |
| Memory → Root-free diagnostics | Inspect Android’s low-memory threshold and headroom, swap usage, major faults and memory-stall counters. Mark a baseline, run a workload in another app, then refresh for device-wide deltas. On Android 11+, recent exit reasons cover Fallen Leaves’ own processes. Unavailable counters are labeled. |
| Memory → App usage and background management | With optional Usage Access, compare cache and storage usage with last use, filter by 7 or 30 days or no record in 90 days, and check cache size again after visiting system settings. On Android 7–13, a separate switch lets you request that Android end one selected user app’s eligible background processes. Its next launch may be cold. The API returns no process count or reclaimed bytes. Android 14+ restricts the call to the caller’s own processes. [Android process management](https://developer.android.com/reference/android/app/ActivityManager#killBackgroundProcesses(java.lang.String)) |
| Memory → File pages and app cooperation | Use the file and cooperation switches from one root-free menu. Inspect or advise clean-page eviction for up to 32 selected local documents, with a result per file. File contents are preserved. A shared storage view can conceal backing-page residency. |
| Storage → Review a folder | Choose a local folder using the system picker, see its largest files, and optionally list old temporary files or cache files. Deletion requires individual selection and confirmation. Eligible files have a single configured extension (`.tmp`, `.temp`, or `.cache`), are at least seven days old and lie under a recognized cache or temporary directory. APKs and recognized ZIP archives are excluded. Reported bytes are file lengths. [Android directory access](https://developer.android.com/training/data-storage/shared/documents-files) |
| Storage → Volumes and storage management | Inspect available and total space on the data partition and each accessible shared volume, then open the system storage manager. Shared views can refer to the same disk and are displayed separately. |

Android 11 tests used ordinary app UIDs and synthetic files. A confirmed background-process request ended the selected test process. A cache comparison measured a 2 MiB decrease after a fixture cleared its own cache. Folder cleanup removed one selected 10-byte file, skipped a file changed after preview, and preserved disguised ZIPs and APKs.

## Extended reclaim scopes

Open **运存 → 扩展回收范围**. Each of the five new scopes has its own saved switch, initially off. Turn on a scope and use its individual action. The app asks you to pick a cached app each time a target is needed. The tile and automatic monitor retain their file-page scope. Four further switches control the original global file pages, kernel objects, voluntary app trim and old diagnostics, including their existing entry points. These four start enabled on upgrade.

| Scope | Action and measurement |
| --- | --- |
| Anonymous pages of one cached app | Asks the kernel to reclaim eligible anonymous mappings through each selected process's `/proc/PID/reclaim`. Java and native heaps may contain eligible pages. The operation requires an accessible per-process interface and at least one active swap device. All active swap devices must be zRAM. Returning to the app may fault pages back in. |
| File mappings of one cached app | Requests reclaim of eligible file-backed pages belonging to the selected app. Mapped resources and shared libraries can be read again. Shared pages may remain resident elsewhere. Drivers that select by mapping type may also page out private copy-on-write pages in those mappings. |
| Accept a cold launch | With a separate switch and confirmation, Android may terminate the selected app's eligible cached processes through `am kill --user`. The result records how many original processes exited and whether processes remain or restart. Unsaved in-memory state may be lost. Apps retain their installed files and data. |
| Compact zRAM | Moves compressed objects within an initialized zRAM device to make whole allocator pages available. Reports physical allocator memory before and after and the kernel's compacted-page counter when exposed. Zero is a valid result. |
| Discardable ashmem | Probes the legacy ashmem driver's unpin behavior using a private test region. A supported privileged request covers purgeable ranges system-wide. Apps decide which ranges may be discarded. Kernels with a compatibility stub or only memfd cannot perform this operation. |

For target reclaim, the report separates the change in summed **resident set size (RSS)** for the same surviving processes from the change in **physical memory used by zRAM** (`mm_stat.mem_used_total`). A 300 MiB RSS decrease and 110 MiB zRAM increase give a rough 190 MiB difference. Other system activity and shared mappings affect both readings. A partial operation, changed process group or missing counter limits what can be compared. Requested pageout may leave some or all pages resident. [Android 11 cached-process optimizer](https://android.googlesource.com/platform/frameworks/base/+/android-11.0.0_r1/services/core/java/com/android/server/am/CachedAppOptimizer.java) · [zRAM statistics](https://docs.kernel.org/admin-guide/blockdev/zram.html) · [Legacy ashmem implementation](https://android.googlesource.com/kernel/common/+/e515b9902f5fa362ca66db9b01e7b2161c324c06/drivers/staging/android/ashmem.c)

## Advanced controls in 1.4.1

Open **运存 → 高级回收与设备复核**. The independent switches in this screen start off. Enabling one allows its manual action. Opening a category, the Quick Settings tile or the automatic monitor does not execute these actions. Advanced actions that can change state require a choice or confirmation. Results stay in local history.

| Category | Controls and their scope |
| --- | --- |
| File cache (8) | Inspect one selected local document, advise eviction of its clean pages, sync one selected write-authorized document, or use a separate root picker for a regular file under the current user's real Download directory. Whole-file actions sample at most the first 128 MiB. Both pickers also offer a separate action to evict and measure an explicit interval of up to 128 MiB. Android's shared-storage view can accept eviction without evicting the underlying pages. The root picker verifies the backing file's identity. File contents are preserved. |
| Cached apps (6) | Select one eligible mapping and request anonymous or file-backed range reclaim, mark the range cold, or request pageout. Choose a 4, 16, 32 or 64 MiB budget. Also available are the Android 11 detailed-memory-report GC request and a read-only LazyFree tally. The range operations require a compatible kernel path. |
| Kernel and drivers (22) | Probe dentry, generic inode, F2FS inode and ext4 inode allocators, ION, DMA-BUF idle pools and deferred-free queues, Binder, KGSL, per-app GPU accounting, per-app memory cgroups, MGLRU, DAMON, KSM, zRAM idle marking, recompression, writeback and deduplication, Android mmd, physical memory compaction, and locked/CMA accounting. Controls offer an operation only with sufficient interfaces and prerequisites. GPU counters, mmd policy, deduplication settings and locked/CMA are observations. Idle marking releases zero bytes by itself. |
| Owner cooperation (14) | The owner can offer managed GC, native allocator purge, object pools, image caches, idle ImageReader buffers (Android 9+), GPU resources, SQLite, discardable private pages, off-screen activities, tabs, WebView renderers, a private worker, or session save and restore. Fallen Leaves implements GC, allocator purge on compatible devices and SQLite for its own process. Other apps must explicitly implement their own operations. Opening an owner's UI can start it. [Cooperation protocol](COOPERATION.md) |
| Device review (5) | Probe all 22 kernel features, compare before/after/return samples within one boot, or inspect recent HWUI frame times for a selected app’s main process (median and P95). You can mark a starting point and include only completed frames drawn since then; the system retains a bounded frame history. The comparison includes available RAM, zRAM physical use, swap and fault counters, and PSI when available. HWUI may not capture a native game's frames. |
| Lifecycle (4) | Force-stop a selected cached package, temporarily freeze one cached process through Android when supported, set a rare standby bucket, or suspend an eligible app. Force-stop or suspension can interrupt notifications. Standby and suspension have separate restore actions that remain accessible with their switches off. Restore a suspended app before uninstalling Fallen Leaves so its local recovery record is available. |

On a OnePlus 8T with Android 11 and the Horizon 4.19 kernel, selecting 2 MiB of an 8 MiB synthetic anonymous mapping reduced resident memory by 2 MiB. Data was intact when read back. The root picker evicted the 1,024 resident pages of a 4 MiB disposable download with identical file contents afterward. Those observations apply to the test files and mappings. This device exposed six actionable interfaces among the 19 kernel probes, plus per-app GPU accounting. It did not expose the MGLRU, DAMON or zRAM writeback controls used here. An additional read-only check found no per-buffer DMA-BUF statistics interface or transparent huge-page split control on this build. The integration and safety boundaries follow the [kernel zRAM documentation](https://docs.kernel.org/admin-guide/blockdev/zram.html), [DMA-BUF ownership rules](https://docs.kernel.org/driver-api/dma-buf.html) and [Android mmd lifecycle](https://source.android.com/docs/core/perf/mmd).

The optional **仅在 Android 报告低内存时自动回收** switch in **自动监控** gates automatic root reclaim on Android’s current low-memory signal. An expired interval with no confirmed low-memory state skips the action. A high-usage threshold remains armed while waiting for that signal. Alerts and manual actions keep their own behavior. [Android MemoryInfo](https://developer.android.com/reference/android/app/ActivityManager.MemoryInfo#lowMemory)

**Interpreting the results.** A file range with anonymous copies, dirty pages, swapped pages or an unlinked backing file is excluded from scoped file reclaim. Range reports separate the selected mapping’s RSS and logical swap from physical zRAM use across the device. A partial-range request cannot be assigned the entire mapping’s measured gain. On the 8T, the F2FS/ext4 probes confirmed dedicated, unaliased allocators with writable shrink interfaces. The device did not provide an isolated measure of physical RAM that those allocators would return. The ImageReader owner test retained the acquired frame, queued frame and subsequent output; the Android API does not report released bytes. [Linux process accounting](https://docs.kernel.org/filesystems/proc.html) · [ImageReader.discardFreeBuffers](https://developer.android.com/reference/android/media/ImageReader#discardFreeBuffers())

## What gets touched

**Memory.** The cold-launch and force-stop actions can end cached processes. Process selection excludes system apps, itself, detectable VPN service apps and shared app identities. Target reclaim compares the selected process group. Pool and dashboard readings are system-wide. A change in available RAM cannot be attributed solely to a reclaim request. Frequently discarding useful file pages can make the next launch slower. Swap usage is logical space and does not measure the physical RAM consumed by compressed swap.

**Root diagnostic cleanup.** Eligible files have recognized filenames in Android native crash dumps, ANR traces, vendor WLAN dumps and numbered OnePlus diagnostic directories. Candidates must be regular files with one hard link and a modification time at least seven days old. Before removal, the app rechecks the canonical path, file type, age and file metadata against the preview and skips entries that fail those checks. Removing a report also removes evidence that could help diagnose a crash. The exact filename rules are in [Diagnostics.java](../app/src/main/java/dev/pagetrim/app/Diagnostics.java).

Downloads, saved APKs, photos, chats and other apps' private data are outside the diagnostic cleaner's scope. It does not recursively empty app caches. The app requests package visibility to build local app lists. It has no Internet permission or ads. The bundled Shizuku client libraries and their licenses are listed in the [third-party notices](../app/src/main/assets/licenses/NOTICE.txt). The last 30 actions are kept locally.

## Android versions and display

Version 1.8.0 builds with the Android 17 SDK 37.2, targets API 37 and supports Android 7.0 (API 24) and later. On edge-to-edge systems, each screen uses window insets to place controls clear of system bars, cutouts and the keyboard. The toolbar can wrap on narrow screens and scroll in short landscape windows. System Back returns from an advanced category to the category list. On Android 14 and later, user-started monitoring declares the special-use foreground service type with a persistent Stop action. [Android edge-to-edge layouts](https://developer.android.com/develop/ui/views/layout/edge-to-edge) · [Foreground service types](https://developer.android.com/develop/background-work/services/fgs/service-types#special-use)

Version 1.5.1 was tested on these official Android emulator images.

| Android image | Checks that passed |
| --- | --- |
| 8.0 (API 26) | In-place upgrade, all three tabs, all four screens, settings and monitor dialogs. Repeated in narrow landscape with 200% text size. |
| 15 (API 35) | Cold start and edge-to-edge layouts with gesture and three-button navigation. In narrow landscape with 200% text, the entered number stayed visible with both docked and full-screen keyboards. Rotating the screen preserved the unsaved monitor settings. |
| 17 stable (API 37.2, 16 KiB pages) | Phone and tablet layouts, large text, light and dark themes, and keyboard input. User-started monitoring delivered a scheduled notification in the background and stopped on request. The Quick Settings tile opened the confirmation dialog. |
| Canary preview (20261104, 16 KiB pages) | Monitor notifications, notification permission denial, and confirmation from the Quick Settings tile. |

On both 16 KiB images, an unprivileged test app ran the release's arm64 native helpers on its own 4 MiB file. Resident file pages fell from 256 to zero and its SHA-256 hash stayed the same. The native allocator accepted the request to return unused pages without providing a byte count.

## Build and test

Use JDK 17, Android SDK Platform 37.2, Build Tools 37.0.0, Android NDK r27c (27.2.12479018), Bash, zip and OpenSSL. Set `ANDROID_NDK_HOME` if the NDK is outside the SDK’s `ndk/27.2.12479018` directory. The NDK builds the native helpers for arm64-v8a, armeabi-v7a, x86_64 and x86. The first build uses curl and unzip to fetch and verify the [pinned dependencies](../dependencies.lock). Verified archives are cached in build/dependencies for subsequent offline builds. For the test suite, export `ANDROID_HOME` to your SDK directory and install Python 3 and a host C compiler. Run from the project root:

```sh
./tests/test-policy.sh
python3 tests/test-public-memory.py
python3 tests/test-target.py
python3 tests/test-kernel-scopes.py
python3 tests/test-suspension.py
python3 tests/test-frames.py
python3 tests/test-game-frames.py
python3 tests/test-app-measurements.py
./tests/test-pools.sh
./build.sh release lite
python3 tests/test-apk-alignment.py build/Fallen-Leaves-Lite.apk
```

The release build produces `build/Fallen-Leaves-Lite.apk`. Use `./build.sh debug lite` for a debug build. The script keeps signing material outside the project. Set `FALLEN_LEAVES_SIGNING_DIR` to reuse your own signing identity across builds. Published builds retain PageTrim's application ID, `dev.pagetrim.app`, and signing identity for in-place upgrades. An independent build needs the matching key to update an existing installation. Version 2.0.0 has minimum SDK 24 and target SDK 37.

The policy tests cover path and filename limits, age, link count, disk block accounting, empty selection and invalid reclaim modes. The 1.0.1 to 1.1.0 upgrade, foreground memory trend, notification-only monitor start/stop, usage-access round trip, both ranking orders and app settings navigation were exercised on an Android 11 emulator. Two test apps had different data and cache footprints. Alert thresholds, cooldown and mode isolation were also checked with simulated readings. The underlying controls were also exercised on an Android 11 AOSP emulator, including all three kernel modes and selected diagnostic-file deletion.

For 1.3.0, the target tests exercise process identity, changing foreground state, missing interfaces and RSS/zRAM reporting. Pool tests cover driver behavior, zero gains, counter resets and partial results. On an Android 11 AOSP emulator, upgrading 1.2.1 preserved the original defaults. UI tests verified all nine switches, persistence after restart, the manual combination guard and both system themes. The unprivileged app showed a root access error. A privileged test runner exercised cold launch, zRAM compaction and the legacy ashmem driver. On a OnePlus 8T running a 4.19.160 kernel, disposable processes exercised both per-process reclaim modes and read back their data. The phone's ashmem driver reported the test range as pinned even after an unpin request. Those 1.3.0 physical tests used a root shell. The signed 1.4.0 APK was subsequently installed and opened on the 8T. Android 11 emulator tests covered an in-place upgrade from 1.3.0, persistence of all 47 switches across process restarts in both positions, owner receipts and suspension rollback with a second suspender still active.

## Development and license

GPT led development in OpenAI Codex. It wrote the native interface, memory controls, diagnostic-file safeguards, build scripts, tests and documentation. The project owner set the goals, including a lightweight GUI and preservation of saved installers, and requested this public release. The Android app runs entirely on the device and does not call an AI service.

[MITNC-1.0](../LICENSE) covers RC-9246’s original code and documentation. Earlier contributions by others, including qianchen321’s README edits, remain under the [original MIT license](../LICENSES/MIT.txt). Third-party components retain their own licenses.
