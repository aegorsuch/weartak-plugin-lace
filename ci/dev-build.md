# LACE Dev

The `dev` build type is a separate application, not an update to production:

| Field | Dev |
| --- | --- |
| Package / plugin ID | `com.weartak.plugin.lace.dev` |
| Launcher label | `WearTAK Plugin LACE Dev` |
| Host menu label | `LACE Dev` |
| Version | Production base version plus `-dev` |
| Host / return navigation | `com.weartak.wearos.dev` only |
| Service permission | `com.weartak.wearos.dev.permission.BIND_PLUGIN` |
| Signing certificate SHA-256 | `a3ed63aa088d53fcd0b5e3f2dabeda4cf06775bbaa0b5d29e4d4a286a16d4830` |

WearTAK Dev owns the signature-level service permission. LACE Dev does not
declare it. Install a matching signed Dev host before using the plugin.
Dev uses the same saved-report Binder contract as production and does not add
Internet permission. Separate Android package storage preserves production data;
no settings are migrated.

Debug and production release task names, package names, labels, permissions
and signing configuration are unchanged. Standard debug is not this Dev lane.

## Building

Use JDK 17, Android SDK 35, and the Gradle wrapper. Supply dedicated Dev signing
values through process-only environment variables:

- `WEARTAK_DEV_KEYSTORE_FILE`
- `WEARTAK_DEV_STORE_PASSWORD`
- `WEARTAK_DEV_KEY_ALIAS`
- `WEARTAK_DEV_KEY_PASSWORD`

Never put credentials in source, command-line arguments, logs, or plaintext
properties. Load local credentials from the existing Windows-user
DPAPI-protected Dev configuration where available. Builds fail if credentials
are absent or the keystore certificate does not match the pinned Dev signer;
there is no debug or production signing fallback.

```powershell
.\gradlew.bat --no-daemon -PweartakDevVersionCode=591 :app:testDebugUnitTest :app:testDevUnitTest :app:assembleDev
```

Replace `591` with a code greater than every previously published LACE Dev APK.
The value is required for Dev builds and must be an integer from 591 through
2100000000. Reusing a code for local tests is allowed; never republish it.
The APK is under `app/build/outputs/apk/dev/`. Verify its signature with Android
SDK `apksigner verify --print-certs`, then inspect its manifest, package, label,
version, and digest before distributing it. Host Binder interaction and
coinstallation still require physical-device validation with exclusive device
ownership; unit tests do not establish device compatibility.

## Exact SDK inputs and licensing

Current Dev builds use the release SDK AAR built by `scripts/fetch-sdk.ps1` or
`scripts/fetch-sdk.sh` from the canonical commit and tree in
`scripts/sdk-source.properties`. Those scripts run both SDK unit-test variants and print
the local AAR digests; preserve those digests with build provenance. Pinning source does
not imply byte-identical AARs across build environments.

The initial Dev build used unmodified SDK AARs rebuilt from public source
[`fc272bd6d55483c5196f008dd6ccbe924ea0aa2f`](https://github.com/aegorsuch/weartak-plugin-sdk/tree/fc272bd6d55483c5196f008dd6ccbe924ea0aa2f).
Its `classes.jar` contents were independently compared with the legacy SDK. Historical
local input SHA-256 values were:

```text
debug   ce5face796e46c57001ea9de5797da917d43e94503ef03c2b252c809888a45b2
release 9e9bdeb4c0b7ab3eab8564e9f890b9909c2dcc0b8299630060701053f7e9ec91
```

These are input digests, not promises of reproducible ZIP timestamps.
That SDK revision did not contain license files. The SDK's subsequently
published [GPL-3.0-or-later declaration](https://github.com/aegorsuch/weartak-plugin-sdk/commit/5d872045d331a3c807a117dc4301dba78456af6f)
provides the public license record; do not claim the old revision included it.
The [plugin template](https://github.com/aegorsuch/weartak-plugin-template)
also publishes GPL-3.0 licensing. Preserve these source references alongside
the LACE source revision and GPL text when distributing object code.

Dev assets include GPL and Apache license texts plus the resolved runtime
dependency inventory. Each listed Maven component's official POM declares
Apache-2.0, including Guava's inherited parent license. The graphics-path
native implementation also carries Android Open Source Project Apache-2.0
headers. No Google Play services component is in this resolved runtime.
Recheck the inventory, embedded notices, and source obligations whenever
SDK inputs or dependencies change; licenses do not transfer from other plugins.

## Publication boundary

Dev plugins publish source and prereleases directly to GitHub, not TAK.gov.
The TAK.gov-first workflow still applies to production releases. Push only
approved, verified changes to the GitHub repository. A Dev prerelease must use
an immutable tag identifying the actual build source, not a production rolling
tag. Publish only one Dev release at a time; the check and release creation are
not atomic across concurrent publishers. Commit and push the exact source to
GitHub, then use `ci/publish_dev.py APK --aapt PATH --apksigner PATH`. It checks
the APK package and signer and inspects existing release APKs, rejecting
missing history or a versionCode that is not strictly greater. It publishes only
the APK, with source, SDK, and build-instruction links in the release notes.
Inspect the resulting release and APK before catalog admission. Preserve the
bundled licenses and notices, and recheck source distribution obligations.
If publication fails after tag creation, inspect GitHub before retrying; do not
replace a tag or overwrite an existing asset.

Do not admit the prerelease to the Dev catalog until the catalog coordinator
confirms its exact source, identity, signature, digest, and asset URL. This lane
does not publish to the production catalog or install on any device.
