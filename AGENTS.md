# AGENTS.md

## Cursor Cloud specific instructions

Legado (开源阅读) is primarily a **native Android app** (`io.legado.app`, Kotlin/Gradle) plus an
**optional companion web frontend** (`modules/web`, Vue 3 + Vite). The app embeds its own SQLite/Room
DB and a NanoHTTPD web service; there is no standalone backend, database, cache, or queue to provision.

### Services

| Service | Path | Build / Test / Run | Notes |
| --- | --- | --- | --- |
| Android app | `app` (+ `modules/book`, `modules/rhino`) | Build: `./gradlew :app:assembleAppDebug` · Test (JVM): `./gradlew :app:testAppDebugUnitTest` | Core product. `release` build needs a signing keystore (`RELEASE_STORE_FILE`); `debug` auto-signs. |
| Web frontend | `modules/web` | `pnpm install`, then `pnpm dev` (Vite :8080), `pnpm type-check`, `pnpm build-only`, `pnpm exec eslint .` | Companion bookshelf / source editor. Pure client — needs a running app instance with its web service enabled for real data. |

### Environment (already provisioned in the VM snapshot)

- **JDK 17 is required** for the Gradle build (`jvmToolchain(17)` / `sourceCompatibility 17`), even though
  JDK 21 is also installed. `JAVA_HOME` is set to `/usr/lib/jvm/java-17-openjdk-amd64` in `~/.bashrc`.
  Building with JDK 21 as the toolchain will fail.
- **Android SDK** lives at `~/android-sdk` (`platform-tools`, `platforms;android-35`, `build-tools;35.0.0`).
  `ANDROID_HOME` / `ANDROID_SDK_ROOT` are exported in `~/.bashrc`, and `/workspace/local.properties`
  contains `sdk.dir`. `local.properties` is gitignored — recreate it if missing.
- **Cronet** jars are already committed under `app/cronetlib`, so no Cronet download is needed to build.
- **pnpm must be v9** (matches CI). pnpm 10/11 (e.g. via a newer corepack) blocks unapproved build
  scripts (esbuild/@parcel/watcher/vue-demi) and then errors its pre-run dependency check; pnpm 9 runs
  them automatically. The update script pins `pnpm@9` via corepack.

### Non-obvious gotchas

- **No emulator / no GUI app run.** `/dev/kvm` is unavailable in this VM, so the Android emulator cannot
  run and the app's on-device GUI cannot be exercised here. Validate the app via the debug APK build and
  the JVM unit tests (`testAppDebugUnitTest`, e.g. `JsTest` which exercises the Rhino JS book-source rule
  engine — the core scraping logic). Instrumented `androidTest` tests require a device/emulator and cannot run here.
- **Web `/#/source` (source editor) and book data require the app backend.** With no running app web
  service, the bookshelf renders but shows a "后端连接产生错误" banner and the source editor route is blank
  ("前端源码内容格式错误" toast). This is expected without a backend, not a setup failure.
- **Pre-existing lint error:** `pnpm exec eslint .` reports one error in `src/source.d.ts`
  (`'RuleSearch' is defined but never used`). It exists in upstream code and is unrelated to setup.
- First Gradle build downloads the full Android dependency tree and takes a few minutes; subsequent
  builds are cached.
