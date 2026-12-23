# Studio release guide verification

From the checkout, using Kotlin/JVM and Java:

```sh
kotlinc studio/src/main/java/dev/idev/studio/ReleaseStep.kt \
  studio/verification/ReleaseStepCheck.kt -include-runtime -d /tmp/studio-release-check.jar
java -jar /tmp/studio-release-check.jar
```

This checks all 32 input combinations against the expected next step. It
does not exercise the Compose UI, real accounts, signing, or installation.

Android smoke check: launch Developer Studio, choose Signing (or Release
options from Source), and verify the numbered heading and next action.
Without an SDK, Open SDK setup should return to SDK. With an SDK and no
build, Go to source and build should return to Source. With a local
authorized build fixture, verify signing guidance for the unsigned state
and export guidance for the signed state with no iPhone paired. With
TalkBack, check that the step is a heading and status changes are announced.
No installation or account activity is needed for this smoke check.

## App Store downloads and listing links

```sh
kotlinc studio/src/main/java/dev/idev/studio/AppStoreLink.kt \
  studio/verification/AppStoreLinkCheck.kt -include-runtime -d /tmp/studio-store-check.jar
java -jar /tmp/studio-store-check.jar
```

In Developer Studio, open App Store and check that Encrypted IPAs opens
by default without an imported SDK. Confirm that the download sign-in form
is visible. Switch to Listing links and back to verify both views.

In Listing links, confirm Browse opens Apple's catalog. Paste a direct Apple listing and confirm Preview opens
the listing and Share offers the Android share sheet. Paste a lookalike domain
and confirm both actions are disabled and the field explains the error. Listing
links can be shared without signing in to Studio.

## Source editor display

Android smoke check: in Studio > Source, verify TalkBack can identify Source
editor and File options. Open File options, choose Use larger editor text, then
enter Focus editor. Text should remain larger while focused and show the
standard size again after toggling the setting off. Edit a harmless local test
file, switch away and back, and verify the edit is retained. Choose Export a
source copy and verify the Android file picker opens; canceling should leave
the source unchanged. During a Studio job the editor should report that editing
is paused and not accept edits.

## SDK setup screen

Android smoke check: Start Studio with no SDK. The SDK tab should explain the
prerequisite, offer an archive picker, and always show the tested download,
even if the latest-release lookup fails. Cancel the picker to verify setup is
unchanged. With an installed SDK, verify Open source editor returns to Source
and the archive picker is described as replacement. With TalkBack, navigate
by heading and check that release lookup results are announced. This check
does not require fetching or replacing a real SDK.
