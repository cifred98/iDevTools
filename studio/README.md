# Developer Studio

Developer Studio is part of the iDevTools APK on ARM64 Android 14 and later. Open it from the dashboard. It shares the active iPhone connection and stays available offline after setup.

If you used the old standalone Studio, export any edited Swift files and IPAs you want to keep before removing it. Android isolates the two apps. Select your Xcode archive again in iDevTools and set up signing there. Projects, the extracted SDK and signing identities do not transfer automatically.

## Download an App Store IPA

Open **Developer Studio → App Store → Encrypted IPAs**. For catalog browsing and sharing, choose **Listing links**. No Xcode archive or connected iPhone is required. Sign in with the Apple Account that owns the app. If prompted, enter the current six-digit verification code. The first sign-in may fetch substantial runtime data from Apple. Use Wi-Fi and keep Studio open.

Choose **My apps** to browse the account library or **Search** for an iPhone app. Choose **Get free IPA** or **Download IPA**, then **Save IPA to Files** and select an Android destination. For an unlicensed app, Studio checks for an explicit zero price, requests the free license using the active Store account and retries once. Paid apps require an existing license. Review new agreements in Apple’s App Store if prompted. Studio never accepts them automatically. The original Apple protection remains intact. These files can contain account information. Keep them private.

The [ipatool](https://github.com/majd/ipatool) helper runs locally with an in-memory keychain and cookie jar. Studio's development profile does not authorize App Store downloads. Store credentials are passed over private pipes. **End App Store session** stops the helper and removes pending downloads. Runtime assets and a randomly generated installation identifier may persist. Ending the Store session leaves developer signing keys and exported files untouched.

## Build a SwiftUI app on Android

1. Pair the iPhone with iDevTools over USB, enable Developer Mode and open Developer Studio from the home screen. A previously paired wireless iPhone also works.
2. On the SDK tab, choose Download Xcode. Studio checks [Xcode Releases](https://xcodereleases.com/data.json) for the latest stable Apple XIP link. Apple handles downloads and any required sign-in in the browser. After downloading, return to Studio and choose the archive from Files. Only use Xcode archives obtained directly from Apple.
3. Keep Studio open while it extracts the SDK. It streams PBZX data, resolves shared CPIO entries and stages the iPhone SDK locally. It checks the feed's SHA-1 for a matching release when available. That checksum detects download errors and is not an Apple signature verification. Xcode 27.3 with Swift 6.4 and Clang 21 is the tested configuration. A newer toolchain may require an updated Studio.
4. In Source, edit the sample, open a Swift file or import a public GitHub project. Choose a unique bundle identifier and tap Build. The project is saved locally. This version targets ARM64 iOS 17 and later. Studio compiles Swift, Objective-C and C sources directly and ignores Xcode project settings.
5. In Signing, choose **Sign in with Apple Account** and complete verification. Choose the team to authorize registering the paired phone and bundle ID and creating a certificate if needed. Studio retrieves the profile and signs the current build. You can also sign in before building. Without an active iPhone, signing uses devices already registered with the team. Connect your iPhone to include it. Apple controls limits and expiration. No certificates are automatically revoked. Manual signing remains under Advanced.
6. Select **Install on iPhone**, confirm the destination iPhone and keep it unlocked. You can also export an IPA and use Install signed IPA in iDevTools. For subsequent builds, **Build & sign** reuses the saved identity and matching unexpired profile offline. Use **Refresh with Apple Account** when the profile expires, a new iPhone is added or Apple revokes a certificate.

## Add files to a project

In **Source → Add files**, enter a relative folder, choose the current Swift file’s folder, or leave the field empty for the project root. Select **Choose files** and pick one or more files from Android Files. The same dialog lists imported files and lets you remove local copies. Imports work in both the local workspace and the GitHub workspace.

Swift files are compiled together. C and Objective-C sources are compiled individually and linked with the Swift code. Open the filename menu to switch sources, replace the current Swift file or save a copy. Other files, such as JSON, PNG or a configuration plist, are copied verbatim into the app bundle at the chosen path. For example, importing `example.json` into `Data/Examples` makes it available via `Bundle.main.url(forResource: "example", withExtension: "json", subdirectory: "Data/Examples")`. Imported resources are visible to anyone with the IPA. Keep secrets out of the bundle.

Studio maintains its own project files on Android. It does not modify a GitHub repository or an Xcode project file. The generated Info.plist, provisioning and code signature paths are reserved. Build inputs requiring additional tools, such as asset catalogs and frameworks, are unsupported.

## C and Objective-C

Use **Source → Add files** or import a GitHub folder with one entry point. Studio detects `int main(...)` in a C or Objective-C source file or `@main` in Swift. A native entry point in a local project automatically excludes the unchanged Hello.swift sample. If you have edited that sample, keep only one entry point.

Clang 21 compiles `.c` and `.m` with GNU C17 and blocks enabled. Objective-C uses ARC and modules. Add `.h` files in their project folders. Each header directory is searched for quoted includes. To call native functions and Objective-C APIs from Swift, add one `BridgingHeader.h` or `Name-Bridging-Header.h` that imports the public declarations. Swift-to-Objective-C generated headers, C++, Objective-C++ and custom build phases are unsupported.

Foundation and UIKit are linked automatically. Studio recognizes SDK frameworks from angle-bracket includes and imports. Under **Signing → Additional SDK frameworks** enter extra names separated by commas or spaces, for example `CoreGraphics, MapKit`. This setting accepts SDK framework names only. Check it before building because changing linker inputs invalidates previous outputs.

## Export an IPA

After building, choose **Export** in Source or open **Signing**. Choose **Export unsigned IPA** to save a build for later signing. If you have a saved identity and want to skip signing, choose **Signing → Build unsigned IPA** before building. After signing, **Export signed IPA** and **Export unsigned IPA** are both available. Each opens Android Files with a distinct filename. Only the signed copy can be installed directly. Editing the sources or bundle ID clears the current outputs.

## Try a GitHub app

Choose **Source → GitHub → Try SwiftUI Calculator → Import**. The preset downloads [c12n’s MIT-licensed calculator](https://github.com/c12n/swiftui-calculator/tree/eb6097733c9d5191437508ce61f7f1af408e4cab) at a pinned revision. Tap the filename to review its 12 Swift files or switch back to your local project. Importing another repository replaces the GitHub workspace and its edits. Save any changed files first. Each project has separate build outputs. Signing and installation follow steps 5 and 6 above.

For another project, enter a public GitHub HTTPS URL or owner/repository, optionally a branch, tag or commit and the folder containing one app entry point. Pin a commit for reproducible downloads. Check the project's license and review the sources before building. Studio runs its bundled compiler and Observation macros. It does not execute repository build scripts or resolve Swift packages, CocoaPods, binary dependencies, custom capabilities, extensions or storyboards. For ordinary line-leading `@State var` declarations, Studio uses the SwiftUI State property wrapper through an alias in temporary build copies, since the Apple macro plugin is unavailable on Android. It converts basic 1024px PNG AppIcon sets and includes a root license file when present. General asset catalog processing is unsupported. Projects needing unavailable resources can still compile but fail at runtime.

Imports allow a 32 MiB compressed archive, 15,000 entries and 128 source files totaling 2 MB. Select a smaller source folder to exclude unrelated targets. The entire public archive is downloaded before filtering. The imported source remains available offline.

## Shared Apple Accounts

Select **Save for Store and Signing on this device** during sign-in to keep the Apple Account and password in a shared encrypted vault after successful authentication. Store and Signing use separate sessions. Select a saved account or choose **Use another account** before signing in. The Store shows the active account and offers **Switch account** after a pending download has been saved or discarded. Switching does not replace project signing profiles.

Apple may request verification again. Verification codes are never saved. The vault uses AES-GCM with a separate Android Keystore key. Anyone using the unlocked app can sign in with a saved account. Choose **Forget** to remove a saved password from both tools and end its Store session. Clearing signing keys is a separate action. Older profiles may lack an account label until refreshed.

## Account privacy

Apple Account signing uses the unofficial [isideload](https://github.com/nab138/isideload) client, including its remote V3 Anisette provider at ani.iloader.app. The provider exchanges provisioning data and a random identifier. The Anisette provider does not receive your password. Two-factor prompts and team selection are interactive. The local signing key, identity, provisioning profile and Anisette state are encrypted with an Android Keystore key. Clear local signing keys to discard these on Android. Clearing does not revoke the certificate at Apple. Exported IPAs contain a provisioning profile and can include device identifiers.

## Building iDevTools with Studio

Use Linux with JDK, the project Android SDK, NDK 28.2, cargo-ndk, the aarch64-linux-android Rust target, curl, dpkg-deb, readelf, Go 1.26.5 (or Go with automatic toolchain downloads) and Python 3. The pinned ipatool helper and Termux Unicorn runtime are built and packaged by studio/prepare.sh.

```sh
bash studio/prepare.sh
./gradlew :app:assembleRelease
```

Sign the single APK from app/build/outputs/apk/release. Studio builds as an Android library. Preparation verifies pinned [Termux](https://github.com/termux/termux-packages) packages, builds [zsign](https://github.com/zhlynn/zsign), the archive extractor and the provisioning helper. No Apple SDK, Apple keys, XIPs or pairing records are bundled. Do not commit generated files under build/. Android installation support in iDevTools is provided by the Rust idevice client. Rebuild the JNI libraries with build.sh when changing native code.

Build the isolated test app and test APK with `./gradlew -PstudioTests :app:assembleDebug :app:assembleDebugAndroidTest`. The app ID is `dev.idev.sandbox`. IntegratedStudioTest checks the private editor and embedded native tools with a prepared SDK. RepositoryTest builds the pinned calculator, signs it with a disposable fixture and verifies the internal IPA handoff. The opt-in BuildTest additionally tests SDK extraction. It expects archive.xip, test.p12 and test.mobileprovision in the test app's private files directory, a disposable fixture for dev.idev.Pocket and the fixture password studio-test. It replaces that test app’s SDK and builds a signed test IPA without registering a device. QuickTest checks feed access, encrypted storage and native client initialization. The Rust services example only reads public service metadata.

Use `bash studio/tools/test-identity.sh` to generate the disposable fixture, and `python3 studio/tools/verify-fixture.py Pocket.ipa test.mobileprovision` to verify its code pages, embedded profile and CMS signature. These checks do not prove Apple trusts the signer.
