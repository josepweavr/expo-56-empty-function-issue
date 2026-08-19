# expo-modules-core reified-crash repro

See [BUG_REPORT.md](./BUG_REPORT.md) for the full writeup — **read the "IMPORTANT" section on
build cache state before building**, a full clean is required to reproduce reliably. Also **fully
uninstall the app and confirm it's gone** (`adb shell pm list packages | grep <package>`) before
reinstalling — `adb uninstall` can silently fail while still reporting success.

Trigger code: [`modules/reified-bug-generic/android/src/main/java/com/genericbug/GenericBugModule.kt`](./modules/reified-bug-generic/android/src/main/java/com/genericbug/GenericBugModule.kt)

```bash
yarn install
npx expo prebuild --platform android
cd android
pkill -9 -f KotlinCompileDaemon
./gradlew --stop
rm -rf ~/.gradle/caches/build-cache-1 ~/.gradle/caches/*/kotlin-dsl
rm -rf .kotlin app/build build
find ../node_modules -maxdepth 4 -type d -name build   -path '*/android/build'   -exec rm -rf {} +
find ../node_modules -maxdepth 4 -type d -name .kotlin -path '*/android/.kotlin' -exec rm -rf {} +
find ../modules      -maxdepth 4 -type d -name build   -path '*/android/build'   -exec rm -rf {} +
find ../modules      -maxdepth 4 -type d -name .kotlin -path '*/android/.kotlin' -exec rm -rf {} +
./gradlew :app:assembleRelease
adb uninstall <your.package.name>   # confirm it's actually gone before reinstalling
adb install app/build/outputs/apk/release/app-release.apk
# launch — crashes at startup, before any JS runs
```

Confirmed crashing on repeated fully-clean builds, across multiple independent project
directories.

## Workaround

Add an explicit `return@Function <value>` (e.g. `return@Function Unit`) as the last line of the
`doSomething` function body in `GenericBugModule.kt`, repeat the full clean sequence, and rebuild —
the crash no longer occurs. See BUG_REPORT.md for the confirmed before/after pair and the working
theory on why.
