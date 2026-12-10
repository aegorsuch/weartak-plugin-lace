#!/usr/bin/env bash
# Build the exact canonical SDK revision; APK signing remains the plugin's responsibility.
set -euo pipefail
if [ "$#" -ne 0 ]; then
    echo "SDK revision is pinned in scripts/sdk-source.properties; no ref argument is accepted." >&2
    exit 1
fi
root="$(cd "$(dirname "$0")/.." && pwd)"
revision="$(sed -n 's/^revision=//p' "$root/scripts/sdk-source.properties")"
tree="$(sed -n 's/^tree=//p' "$root/scripts/sdk-source.properties")"
if ! [[ "$revision" =~ ^[0-9a-f]{40}$ && "$tree" =~ ^[0-9a-f]{40}$ ]]; then
    echo "Invalid SDK revision or tree pin." >&2
    exit 1
fi
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
repo="https://git.tak.gov/weartak-plugins/weartak-plugin-sdk.git"
git init --quiet "$tmp/sdk"
git -C "$tmp/sdk" remote add origin "$repo"
(
    if [ -n "${SDK_READ_TOKEN:-}" ]; then
        token="$SDK_READ_TOKEN"
        username=oauth2
    elif [ -n "${CI_JOB_TOKEN:-}" ]; then
        token="$CI_JOB_TOKEN"
        username=gitlab-ci-token
    else
        token=""
    fi
    if [ -n "$token" ]; then
        export GIT_CONFIG_COUNT=1
        export GIT_CONFIG_KEY_0="http.${repo}.extraheader"
        export GIT_CONFIG_VALUE_0="Authorization: Basic $(printf '%s:%s' "$username" "$token" | base64 | tr -d '\r\n')"
    fi
    git -C "$tmp/sdk" fetch --quiet --depth 1 origin "$revision"
)
git -C "$tmp/sdk" checkout --quiet --detach FETCH_HEAD
actual_revision="$(git -C "$tmp/sdk" rev-parse HEAD)"
actual_tree="$(git -C "$tmp/sdk" rev-parse 'HEAD^{tree}')"
if [ "$actual_revision" != "$revision" ] || [ "$actual_tree" != "$tree" ]; then
    echo "SDK source revision or tree does not match pin." >&2
    exit 1
fi
echo "Building SDK commit $actual_revision tree $actual_tree"
(cd "$tmp/sdk" && ./gradlew --no-daemon --console=plain testDebugUnitTest testReleaseUnitTest assembleDebug assembleRelease)
for variant in debug release; do
    if [ ! -s "$tmp/sdk/build/outputs/aar/weartak-plugin-sdk-$variant.aar" ]; then
        echo "SDK $variant AAR missing or empty." >&2
        exit 1
    fi
done
mkdir -p "$root/app/libs"
for variant in debug release; do
    source="$tmp/sdk/build/outputs/aar/weartak-plugin-sdk-$variant.aar"
    destination="$root/app/libs/weartak-plugin-sdk-$variant.aar"
    expected="$(sha256sum "$source" | cut -d ' ' -f 1)"
    cp "$source" "$destination"
    actual="$(sha256sum "$destination" | cut -d ' ' -f 1)"
    if [ "$actual" != "$expected" ]; then
        echo "SDK $variant AAR copy verification failed." >&2
        exit 1
    fi
    echo "$actual  $destination"
done
