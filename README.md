# iDevTools

Standalone Android developer tools for a paired iPhone. The app supports arm64 and x86-64 on Android 14 or newer. Release builds use the application ID `com.idevice.location`. Debug builds use dev.idev and have separate settings. It needs USB host support for initial pairing. Normal use requires neither root nor a computer.

## Install Nightly

[![Add iDevTools Nightly to Obtainium](https://img.shields.io/badge/Add_to_Obtainium-323D55?style=for-the-badge&logo=android&logoColor=white)](https://apps.obtainium.imranr.dev/redirect?r=obtainium://app/%7B%22id%22%3A%22com.idevice.location.nightly%22%2C%22url%22%3A%22https%3A%2F%2Fgithub.com%2Fcifred98%2FiDevTools%22%2C%22author%22%3A%22cifred98%22%2C%22name%22%3A%22iDevTools%20Nightly%22%2C%22additionalSettings%22%3A%22%7B%5C%22includePrereleases%5C%22%3Atrue%2C%5C%22fallbackToOlderReleases%5C%22%3Atrue%2C%5C%22verifyLatestTag%5C%22%3Afalse%2C%5C%22sortMethodChoice%5C%22%3A%5C%22date%5C%22%2C%5C%22versionDetection%5C%22%3Atrue%2C%5C%22releaseTitleAsVersion%5C%22%3Atrue%2C%5C%22versionExtractionRegEx%5C%22%3A%5C%22%5B0-9%5D%2B%5C%5C%5C%5C.%5B0-9%5D%2B%5C%5C%5C%5C.%5B0-9%5D%2B-nightly%5C%5C%5C%5C.%5B0-9%5D%2B%5C%22%2C%5C%22apkFilterRegEx%5C%22%3A%5C%22%5EiDevTools-nightly%5C%5C%5C%5C.apk%24%5C%22%7D%22%7D)

Open the button on Android with [Obtainium](https://github.com/ImranR98/Obtainium) installed, then confirm **Add**. For a private repository, first configure a GitHub token in Obtainium with read access to this repository’s contents.

You can also [download the full nightly APK](https://github.com/cifred98/iDevTools/releases/download/nightly/iDevTools-nightly.apk) directly. Nightly includes Developer Studio and installs alongside stable.

## Developer Studio

[Developer Studio](studio/README.md) is built into iDevTools. On ARM64 Android phones, open Developer Studio on the dashboard to import Swift, Objective-C and C projects from GitHub, edit, compile, sign and install them. You can also install an existing signed IPA on either supported architecture. The iPhone SDK is extracted locally from an Apple Xcode archive you provide.

## First connection

1. Unlock the iPhone and connect it to Android with a USB data cable. Grant Android USB access, accept Trust on the iPhone and follow setup. You can continue with limited tools and return to setup later.
2. Open **Developer Mode** and check its status. If needed, use **Reveal Developer Mode on iPhone**, then enable it under Settings → Privacy & Security on the iPhone. Complete any restart and confirmation prompts there.
3. For screen control, check the installed developer image. If missing, use **Prepare developer image** while online. The app caches the image from [doronz88/DeveloperDiskImage](https://github.com/doronz88/DeveloperDiskImage/tree/main/PersonalizedImages/Xcode_iOS_DDI_Cryptex) and requests personalization from Apple. A cached download may still need online personalization.
4. For existing legacy wireless access, put both devices on the same permitted local network, unplug USB, and choose the saved iPhone and **Legacy IP** or its Bonjour address in **Advanced**. Discovery uses Bonjour over IPv4. If discovery fails, check that the network allows multicast and communication between clients. A reachable VPN address does not guarantee iOS will accept the legacy wireless service. For a wired connection, plug in the cable and tap **Connect USB**. Pairings are encrypted locally using Android Keystore. Only one saved device is active at a time.
5. Open **Screen control → Start sharing**. Tap or drag on the live view. Use Keyboard for basic US text, Rotate for orientation and Stop to end sharing. Tap the fullscreen icon during playback to hide the controls. Use Back or the upper-right exit icon to return. The viewer uses Apple's DisplayService, HEVC over RTP and Android MediaCodec. Still capture is a separate action. There is no audio, multitouch or Microsoft RDP endpoint.

After you select a paired iPhone over Wi-Fi, a foreground service monitors the connection even when the app is in the background. If the iPhone sleeps, the app keeps retrying transient transport failures at the selected address with delays of up to eight seconds between attempts. Pairing, permission and non-transport failures pause automatic retry rather than invoking a new pairing or changing routes. Tap **Stop reconnecting** while offline or **Disconnect and stop Wi-Fi monitoring** while connected. If the iPhone changes IP, select its new address. USB retries remain limited and require Android USB permission. Reconnection uses the saved pairing and checks the device identity. Interrupted file writes are never replayed.

### Connection transport and diagnostics

The existing USB and legacy wireless paths still authenticate a saved pairing and verify device identity before enabling tools. Developer services that support CoreDevice use an in-process RSD tunnel over the established connection; other device operations still use their original service providers. The app does not open a new VPN, bypass Android VPN settings, route around iOS policy, or establish new trust over legacy IP.

Direct modern RemotePairing is deliberately shown as unavailable: the pinned dependency's mutual device authentication has not been verified to the standard required for this app. A future implementation needs a distinct, explicitly approved enrollment and durable peer verification, with capability checks for the services actually offered by the device. It is not a drop-in replacement for older Lockdown services such as backup, AFC and diagnostics. Do not infer full compatibility from an iOS version or from a reachable VPN IP.

See the [RemotePairing readiness and capability matrix](docs/remote-pairing-readiness.md) for the remaining enrollment and peer-authentication requirements.

The dashboard shows the last basic connection and developer-service stages separately, including the selected endpoint, actual local socket address when available, current Android default-network transport and advertised matching route, elapsed time, and the heartbeat state. No pairing records, credentials, or protocol payloads are added to these diagnostics. Initial TCP refusal, timeout, reset and trust/TLS failures are shown distinctly. A completed basic information request can coexist with an unavailable dynamic heartbeat or developer service. This does not claim that a physically untested VPN path is supported.

Started GPS routes repeat back and forth over the same saved or drafted path until you stop them. Playback reverses at each endpoint without jumping to the start; progress shows time to the next turnaround. After an unexpected disconnect, only previously running GPS routes resume at the last confirmed point on the same trusted iPhone, in the same direction. Time offline does not advance the route. Manually paused routes stay paused, and a manual disconnect does not authorize automatic resume. Single-pin simulation restores the last confirmed position. Use **Stop route** or **Reset** to end simulation.

Device information, battery, diagnostics, apps, performance, location, files and power tools share the active connection. GPS simulation affects other apps on the iPhone. Clear it when finished and verify restoration after a disconnect. Map tiles are fetched from OpenStreetMap and cached locally. Viewing a map sends the visible tile coordinates to that provider. Coordinate entry and GPX playback work without map connectivity.

## Temporary screenshot mode

The viewer reserves the Android side and bottom gesture areas even in fullscreen. Start sharing and tap the screenshot icon in the toolbar or fullscreen corner. The viewer shows refreshing stills while the native HEVC stream stays active. Tap the video camera or press Back to return to live video. Switching is manual. Temporary frames stay in viewer memory and do not enter the separate Capture export flow.

Screenshot updates have more latency than video. Touch stays active throughout. Live video remains visible until the first screenshot arrives. If a refresh fails, the last screenshot stays visible while capture retries silently, so the iPhone may have moved on from the displayed frame. iOS determines what each service can display. Review any obscured security prompts on the iPhone.

## Using the tools

- In GPS simulator choose Single pin or Waypoints. Tap the map to place a pin or add each stop. Choose Roads for public OSRM driving routes or Direct to stay offline. Undo removes the newest stop. The framing icon fits the route. Open Stops to reorder or remove points and Speed to select a pace. The bookmark button saves and loads named routes and pins. More opens coordinate entry and GPX import for routes. For **Single pin → Joystick**, select a pin, then drag and hold the stick to keep moving. Farther from center means faster movement up to the selected maximum speed. Release to hold the new position. Landscape places the controls beside the map.
- Follow roads uses OpenStreetMap driving directions from the public OSRM demo server. This sends up to 80 waypoint coordinates to router.project-osrm.org after you pause editing. Switch it off before placing stops for private, direct routing. Speed changes playback speed only. GPX imports start in direct mode and ignore track timestamps. Playback targets one update per second. Stop or completion requests restoration.
- The map checks for a CurrentLocation dictionary in device information. The tested developer service supports simulation but has no verified live GPS readout. Without coordinates the app uses the last selected point or a world view.
- Device and battery summaries refresh on opening. Performance collects samples while visible. Availability varies with the counters iOS exposes. Developer status, diagnostics, apps and media listings load automatically. Tap an app for its version, minimum iOS, file sharing flag and reported disk usage. Only some apps report sizes. The Performance panel derives transfer rates from successive samples. Diagnostics groups checks by component and identifies common crash fields. Freeze the log view to inspect a filtered snapshot while capture continues. Technical details previews the current section and can export its full report.
- Files & media browses the AFC media area. Use breadcrumbs or Back to go up, search the current folder, filter media, reverse name order or switch layouts. Transfers use disk staging and chunked reads and writes. Tap **+** to create a folder, create a blank file or upload under a name you choose. The overflow menu next to an entry offers **Rename**, **Move** (navigate to a new folder, then **Move here**) and **Delete**. Deletion is permanent and limited to individual files or empty folders. Existing destination names are rejected. AFC provides no atomic no-replace guarantee here, so avoid concurrent changes from other clients. If interrupted, refresh before retrying.

For the scope of the file-operation model checks and Android workflow tests, see [verification](verification/README.md).

## Editing files

Open Files → On iPhone for the live AFC media area. There is no configured file-size ceiling. Available storage and memory still matter. The text editor pages through UTF-8 without splitting multibyte characters. Large property lists still need enough memory for parsing. Binary property lists are converted to XML for editing and converted back before saving. For binary plists containing object references, the app falls back to a read-only keyed archive viewer. It lists object numbers, class names and bounded previews without instantiating archived classes. Unsupported plist types may still fail to open. Use Fields for supported JSON and plist values, or edit the source with syntax highlighting, find and replace, and page-level undo and redo. JSON is validated before saving. Save to iPhone asks before replacing a live file. The app compares the original bytes with the current file, writes and verifies a temporary sibling, then requests a rename. Export a copy first if you need the original.

Property lists open in Fields when supported. Nested paths include array indices. Inspect a data value to see its decoded format and size, a text or hex preview, or XML for a supported embedded binary plist. Edit text re-encodes UTF-8 data as Base64. Edit Base64 accepts encoded bytes directly. Detected Base64 strings keep their string type. A multi-page plist has a searchable Original overview with an optional Data only filter. This overview reads the original file, so use Edit pages to view pending changes. SQLite tables expose column types and key constraints under Columns. Core Data metadata tables are grouped last. Check database integrity runs SQLite quick_check on the working copy. Binary cells open a read-only preview. Large binary payloads are kept outside the result grid.

Open **Files → Backups → Read from iPhone** to build a searchable temporary workspace over USB or Wi-Fi. Unlock the iPhone and approve the backup prompt there. Stop cancels the session. The default filter discards recognizable photo and video payloads on arrival, then removes media and camera-roll domains, media extensions, missing files and empty placeholders from the local index. This can omit app-specific media too. Switch off filtering before starting to retain those files. iOS controls what is transferred, so this may still take as long as a full backup.

The transfer card shows iPhone preparation, bytes transferred, recent speed and indexing. Percentages and total sizes are estimates from DeviceLink batches when available. They can change during transfer. The app opens local manifests read-only without duplicating them.

The backup library has shortcuts for property lists, SQLite files, JSON and text. Open File information for the path, stored size and available timestamps. The checklist icon next to Close compares the saved files with the manifest, including file lengths. This does not verify hashes. A difference is flagged for review.

For repeated access, enable **Keep for incremental updates**. This stores a complete, unencrypted copy including available media in private Android storage excluded from Android backup. Open the saved copy offline or connect the same iPhone and select **Update cache**. A fresh unfiltered cache requests ForceFullBackup in an empty directory. The cache list reports the snapshot flag from Status.plist, which can still be incremental. Update cache reuses the device directory and original manifest without forcing a full transfer, following [idevicebackup2](https://github.com/libimobiledevice/libimobiledevice/blob/master/tools/idevicebackup2.c). iOS decides what to send. Filtered workspaces omit payloads and modify the index, so they cannot be used for updates. Updates run in place to avoid duplicating a potentially large cache. If interrupted after transfer setup, the cache is discarded. Close keeps a completed cache across restarts. The trash icon removes it.

Temporary workspaces are private to the app and excluded from Android backup. Use Clear temporary files when finished. Remaining temporary workspaces are removed when the app process next starts. For existing backups use Open existing backup and choose the directory containing Manifest.db and the hashed file folders. Browse by app or system domain, follow the folder breadcrumbs, or switch search to All file paths. Editing leaves the source backup unchanged.

For an app file, **Save to iPhone** requests access to the matching Documents folder through File Sharing or to an app container when iOS permits it. The live file must still match the original. If access is denied, the file has changed, or the domain is shared or system-owned, use **Export copy** to keep the edit. The app does not restore data, decrypt encrypted backups or change encryption settings.

The browser takes design cues from [Material Files](https://github.com/zhanghai/MaterialFiles) for path navigation and type-specific icons. The source editor adapts interaction patterns from [Squircle CE](https://github.com/massivemadness/Squircle-CE/releases), including a read-only switch, go-to-line dialog and editing shortcuts. These are native Compose implementations. Line navigation, search and undo operate on the current page. Leave full screen to save or export edits. Keyboard shortcuts: Ctrl+F for search, Ctrl+G for a line number, Ctrl+Z to undo and Ctrl+Shift+Z or Ctrl+Y to redo. Replace All is literal and page-scoped.

SQLite editing uses an app-private temporary copy. Choose a table, search or sort its rows, then edit a text, integer or real value. Save or export before leaving the editor. Editing requires a standard row ID. BLOB and NULL cells are read-only. Files from an active database may omit changes in separate WAL files. Close the iPhone app before saving a database. The editor refuses replacement when live WAL, shared memory or journal files are detected. The app prompts before discarding edited documents during normal navigation. Drafts are in memory: save or export before disconnecting or closing the app.

## Build and test

Use Bash, a Gradle-compatible JDK (tested with JDK 26), Android SDK platform 37.1, build tools 36.0.0, NDK 28.2.13676358 and Rust with rustup. Set `ANDROID_HOME` to your Android SDK directory. Set `ANDROID_NDK_HOME` if the NDK is installed outside the SDK. Install the [Studio build dependencies](studio/README.md) before running the build on Linux. The first build downloads and verifies third-party dependencies.

```sh
rustup target add aarch64-linux-android x86_64-linux-android
cargo install cargo-ndk --version 4.1.2 --locked
./build.sh
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Run `./build.sh` on a clean checkout before assembling a release. Native libraries are generated locally and excluded from version control. Run number N produces version 2.0.N and Android version code 20000 + N. For a local unsigned release run `./gradlew :app:assembleRelease -PreleaseNumber=1`. Production upgrades require the same signing certificate as the installed app.

Run build.sh before using Android Studio and after changing Rust. It generates the JNI libraries from native/, prepares Studio, runs JVM tests and assembles the unified debug APK and instrumentation tests. Kotlin code under app/src/main/java/dev/idev/ owns USB multiplexing, discovery, session policy, UI and decoding. Rust owns the iPhone service clients and media transport.

To run the Android bridge tests with a connected Android device, use the following commands. Other hardware tests require a prepared iPhone. Review their opt-in flags before running them, especially NoteTest, which sends real input.

```sh
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell am instrument -w -e class dev.idev.BridgeTest dev.idev.test/androidx.test.runner.AndroidJUnitRunner
```

## GitHub Actions and releases

| Trigger | Result |
| --- | --- |
| Pull request or ordinary feature branch push | Tests and a debug APK artifact. No signing secrets. |
| Manual dispatch on `experimental/ui-files` only | Tests and a separate, numbered experimental prerelease. |
| Push to main or manual run on main | Tests and a rolling `nightly` prerelease with `iDevTools-nightly.apk`. |
| Push a tag such as `v2.1.0` | Tests and a stable GitHub Release with `iDevTools-2.1.0.apk`, generated notes and a SHA-256 checksum. |

Nightly installs alongside stable and uses separate app storage. Android version codes increase with the workflow run number. Each stable tag must point to a commit on main with a successful push build. Published stable releases are never replaced. Before signing is configured, main produces an unsigned workflow artifact and stable publication is blocked.

### Experimental UI builds

Pushing to `experimental/ui-files` never starts a build. When a build is wanted, choose **Actions → Build and release iDevTools → Run workflow → experimental/ui-files**, or run `gh workflow run release.yml --ref experimental/ui-files` with repository permission. A pull request involving that branch does not run its build jobs.

The experimental channel uses `com.idevice.location.experimental` and the label **iDevTools Experimental**. Install it alongside stable and nightly; each installation has separate app data and requires its own pairing. A published test run N has tag `experimental-N` and assets `iDevTools-2.0.0-experimental.N.apk` and its `.sha256`. It never uses the rolling nightly tag or becomes the latest stable release. Do not use a `v` tag for this channel.

Run `bash scripts/verify-channels.sh` to check channel selection and simulated release guards offline. After preparing the native libraries and Studio, build an unsigned local experimental APK with `./gradlew :app:assembleRelease -Pexperimental -PreleaseNumber=1`. The usual signing configuration is required for CI to publish. Do not combine `-Pexperimental` with `-Pnightly` or `-PstudioPreview`.

### Set up signing once

Keep the original signing key if you need to update existing installations. A different signing certificate requires reinstalling the stable app. Back up your private key and password outside the repository. Never share them in an issue, commit or chat.

From a trusted checkout, install the JDK and [GitHub CLI](https://cli.github.com/) and run the following locally. Replace OWNER/REPO with the target repository. The helper validates the key, asks for confirmation and sends the four secrets to GitHub. It can generate a new key if you do not already have one.

```bash
gh auth login
./scripts/configure-signing.sh OWNER/REPO
```

Alternatively use **Settings → Secrets and variables → Actions → New repository secret**. Set `SIGNING_KEYSTORE_BASE64` to the base64-encoded keystore, `KEYSTORE_PASSWORD` to the store password and `KEY_ALIAS` to the alias. Set `KEY_PASSWORD` if it differs from the store password. See [GitHub's secrets guide](https://docs.github.com/en/actions/how-tos/write-workflows/choose-what-workflows-do/use-secrets).

### Publish

Choose **Actions → Build and release iDevTools → Run workflow → main** to publish a nightly after adding secrets. For a stable release, choose a new version, verify the main push passed, and tag that commit. For example, from a checkout of the tested main commit:

```bash
git tag -a v2.1.0 -m "iDevTools 2.1.0"
git push origin v2.1.0
```

Only maintainers should have permission to change workflows or push release tags. Verify downloaded APKs with the accompanying checksum using `sha256sum -c iDevTools-2.1.0.apk.sha256`.
