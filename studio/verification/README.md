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
