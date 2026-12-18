# Files and editor verification

Run `bash scripts/verify-files.sh` with Kotlin/JVM 2.2.10 and Java 21 on PATH.
Alternatively run `./gradlew :app:testDebugUnitTest --tests dev.idev.FileActionModelTest`.
Both entry points run the same checks against the production Kotlin rules.

## Scope of the bounded proof

* FileActionModel starts empty and explores the transition graph to a fixed point.
  The state is occupancy of three names (a, B.txt, é) under each of two immutable
  directories (/ and /nested). All 64 states must be reachable. For each absent
  slot there are three insertion operations (create, mkdir, push); each present
  slot admits deletion and a rename/move to every absent slot. Hence
  6 × 32 × 4 + 6 × 5 × 16 = 1,248 successful edges.
* For every listing the production browser collision gate is checked against
  membership, including one case or Unicode normalization alias per leaf.
  For every legal transition the production command validator must return exactly
  the specified absolute path. Under the model's atomic mutation semantics no
  occupied destination may be overwritten, the occupancy delta must match the
  operation, and no unrelated slot may change. Additional negative examples
  exercise malformed paths, recursive moves and invalid action shapes.
* DocumentSearchModel enumerates all 127 texts of length 0–6 and 15 queries
  of length 0–3 over {a, B}, including all cursor positions. It compares
  literal match spans to a regex oracle, wrapped navigation to a linear scan
  and replacement to literal string substitution. An extra growth test checks
  rejection above the insertion budget.

This is not a proof over arbitrary names, directory trees, concurrent updates,
symlinks, external filesystem behavior, byte preservation or Compose rendering.
The file state is abstract; only the validators and search implementation are
production code in the host checks.

## Android UI workflows

With the project SDK setup and a connected Android device, run:

```sh
./gradlew -PstudioTests :app:connectedDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=dev.idev.FileWorkflowTest
```

The tests drive production Compose panes via their semantics: busy gating,
invalid names, creation, rename, cancellation and deletion; folder-to-folder
move; filter → open → edit → replace → undo → redo; and dirty exit cancellation
versus explicit discard. A synthetic listing and callback store replace the
transport. These tests do not launch the full app, exercise physical-device I/O
or establish persistence after reconnecting.

For the additional real-`MainActivity` smoke path, use an unpaired Android device
in portrait orientation with no iPhone attached. Keep saved connections out of
the sandbox and leave local network access disabled. Grant notifications so a
system dialog cannot cover the UI:

```sh
./gradlew -PstudioTests :app:installDebug
adb shell pm grant dev.idev.sandbox android.permission.POST_NOTIFICATIONS
./gradlew -PstudioTests :app:connectedDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=dev.idev.MainFilesSmokeTest
```

This launches the actual activity with its normal Compose content, injects a
synthetic directory report, selects Files, checks that the two expected entries
are visible, and returns to Home. It restores the prior state on exit. The
injected state has no transport link; actual device actions belong to separate
device integration testing.
