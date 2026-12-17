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

## App Store handoff

```sh
kotlinc studio/src/main/java/dev/idev/studio/AppStoreLink.kt \
  studio/verification/AppStoreLinkCheck.kt -include-runtime -d /tmp/studio-store-check.jar
java -jar /tmp/studio-store-check.jar
```

Android smoke check: in Developer Studio, choose App Store. Confirm Browse
opens Apple's catalog. Paste a direct Apple listing and confirm Preview opens
the listing and Share offers the Android share sheet. Paste a lookalike domain
and confirm both actions are disabled and the field explains the error. The
handoff shares a link only; complete any download on the iPhone in Apple's App
Store. This screen does not use an Apple account or transfer app packages.

## Source editor display

Android smoke check: in Studio > Source, verify TalkBack can identify Source
editor and File options. Open File options, choose Use larger editor text, then
enter Focus editor. Text should remain larger while focused and show the
standard size again after toggling the setting off. Edit a harmless local test
file, switch away and back, and verify the edit is retained. Choose Export a
source copy and verify the Android file picker opens; canceling should leave
the source unchanged. During a Studio job the editor should report that editing
is paused and not accept edits.
