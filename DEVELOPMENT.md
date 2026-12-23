# Development

## Make targets

Tasks are driven by make, from the repo root, with the same names as in the server's repo. You need JDK 21, the Android SDK with platform 36 (`ANDROID_HOME`, or `sdk.dir` in `local.properties`), and [goreleaser](https://goreleaser.com) for `make build` only. Gradle finds JDK 21 by itself when another JDK is your default.

```sh
make help       # list all targets
make test       # unit tests
make lint       # detekt and Android lint
make coverage   # line coverage of each package
make verify     # full suite (test, license-check, lint, coverage)
make run        # build, install and open the debug app on a device or emulator
make build      # release files in dist/, without publishing
```

From the emulator, a server on your own machine is at `http://10.0.2.2:<port>`.

## Tests and checks

`make verify` is the definition of done. CI runs the same targets on pull requests (`.github/workflows/android.yml`), plus the minified build. After a merge it runs on `main` only when the libraries or the build setup changed, to refill the download caches.

- **Coverage.** Each package needs 70% of its lines covered, as in the server. `ui` and the wiring in `AetherApp.kt` are outside this gate. Write tests for a package below the limit; do not lower `COVERAGE_THRESHOLD`. `make coverage-report` shows the missing lines.
- **Real parts, not mocks.** Tests extend `AppTest`: the app's own container under Robolectric, with a real database, player and song store, against `FakeServer` on a real socket. The test is the main thread, so use `until`, `pass` and `run` to let the app work.
- **Lint.** `detekt.yml` has the server's limits for complexity (20) and nesting. Android lint treats every warning as an error, except notices about newer versions.
- **Licenses.** Everything the app ships must have a license in `allowedLicenses.json`.

## Release

GitHub Actions publishes a release when a version tag is pushed:

```sh
make tag version="v0.1.0"
```

It needs a clean `main`; run `make verify` first. CI builds the signed APK and attaches it to the GitHub release with its checksum and a changelog. The tag sets the version name and the version code.

CI needs the signing key in these repository secrets, and stops without it. Add them on GitHub under **Settings → Secrets and variables → Actions**:

| Secret | Content |
| --- | --- |
| `AETHER_KEYSTORE_BASE64` | the keystore file, from `base64 -w0 ~/keys/aether-release.keystore` |
| `AETHER_KEYSTORE_PASSWORD` | its password |
| `AETHER_KEY_ALIAS` | the name of the key in it, `aether` below |
| `AETHER_KEY_PASSWORD` | the same password: keytool's default format has one for both |

Create the key once, outside the repo, and keep a backup of the file and its password: Android accepts an update only when the same key signed it.

```sh
mkdir -p ~/keys && chmod 700 ~/keys
keytool -genkeypair -keystore ~/keys/aether-release.keystore -alias aether -keyalg RSA -keysize 4096 -validity 10000
keytool -list -keystore ~/keys/aether-release.keystore   # check: one entry, aether
```

The name and organization that keytool asks for become public in every APK. "Aether" as the name is enough; leave the rest empty.

Locally, `make apk` and `make build` sign when `AETHER_KEYSTORE` holds the path of the keystore and the other three variables are set. Without them the APK is unsigned.

## Layout

- `libs/opensubsonic`: client for the OpenSubsonic API and Aether's extensions. Plain Kotlin, knows nothing about the app.
- `app`: the app. `AetherApp.kt` builds the parts and connects them.
  - `session`: signing in, credentials, the interceptor that adds and renews the API key.
  - `core`: settings, connectivity, messages.
  - `data`: catalog, remembered answers, covers, database, Aether's `/api/v0`.
  - `offline`: which songs to keep, the song store, the background sync.
  - `player`: the player, the queue, the media session.
  - `ui`: theme, shared components, screens.

## How offline works

- **Storage.** `OfflineStore` is a Media3 cache. The player reads through it, so a song that is streamed is also stored. The limit is enforced on every write.
- **Ranking.** `CachePlan.kt` orders songs. Plays on this phone count per song. The server only reports recent and frequent *albums*, so those fill the space that is left.
- **Sync.** `OfflineSync` runs in WorkManager every six hours and after a play. It downloads the best-ranked songs that fit.
- **Pages.** Answers from the server are remembered in files and shown first, then refreshed.
- **Reachability.** `Connectivity` learns from the requests themselves whether the server answers. While it does not, requests fail at once and a probe looks for it.
- **Changes made offline.** Plays and favorites wait in the database and are sent in order when the server is back. Other changes need the server.

## Look

Colors and sizes come from the web UI (`webui/src/assets/scss/_variables.scss` in the server repository). Icons are generated from the same Material Symbols package with `make icons`, which reads `../aether-server/webui`.
