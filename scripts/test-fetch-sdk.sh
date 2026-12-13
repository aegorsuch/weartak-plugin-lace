#!/usr/bin/env bash
set -euo pipefail
root="$(cd "$(dirname "$0")/.." && pwd)"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
home="$tmp/home"
mkdir -p "$home"
if command -v cygpath >/dev/null 2>&1; then
    home="$(cygpath -m "$home")"
fi
export HOME="$home"
export XDG_CONFIG_HOME="$home/xdg"
export GIT_CONFIG_GLOBAL="$home/.gitconfig"
export GIT_CONFIG_NOSYSTEM=1
export GIT_ALLOW_PROTOCOL=file
export GIT_TERMINAL_PROMPT=0
unset GIT_CONFIG_PARAMETERS GIT_CONFIG_COUNT SDK_READ_TOKEN CI_JOB_TOKEN
mkdir -p "$tmp/origin" "$tmp/consumer/scripts"
git init --quiet "$tmp/origin"
cat > "$tmp/origin/gradlew" <<'EOF'
#!/usr/bin/env bash
set -euo pipefail
mkdir -p build/outputs/aar
printf 'debug' > build/outputs/aar/weartak-plugin-sdk-debug.aar
if [ "${TEST_MISSING_RELEASE:-0}" != 1 ]; then
    printf 'release' > build/outputs/aar/weartak-plugin-sdk-release.aar
fi
EOF
git -C "$tmp/origin" add gradlew
git -C "$tmp/origin" update-index --chmod=+x gradlew
git -C "$tmp/origin" -c user.name=test -c user.email=test@example.invalid commit --quiet -m fixture
revision="$(git -C "$tmp/origin" rev-parse HEAD)"
tree="$(git -C "$tmp/origin" rev-parse 'HEAD^{tree}')"
printf 'revision=%s\ntree=%s\n' "$revision" "$tree" > "$tmp/consumer/scripts/sdk-source.properties"
cp "$root/scripts/fetch-sdk.sh" "$tmp/consumer/scripts/fetch-sdk.sh"
local_path="$tmp/origin"
if command -v cygpath >/dev/null 2>&1; then
    local_path="/$(cygpath -m "$local_path")"
fi
git config --global "url.file://$local_path.insteadOf" "https://git.tak.gov/weartak-plugins/weartak-plugin-sdk.git"
bash "$tmp/consumer/scripts/fetch-sdk.sh"
test "$(cat "$tmp/consumer/app/libs/weartak-plugin-sdk-debug.aar")" = debug
test "$(cat "$tmp/consumer/app/libs/weartak-plugin-sdk-release.aar")" = release
if bash "$tmp/consumer/scripts/fetch-sdk.sh" main; then
    echo "Mutable ref unexpectedly accepted." >&2
    exit 1
fi
printf 'revision=%s\ntree=%040d\n' "$revision" 0 > "$tmp/consumer/scripts/sdk-source.properties"
if bash "$tmp/consumer/scripts/fetch-sdk.sh"; then
    echo "Incorrect tree unexpectedly accepted." >&2
    exit 1
fi
printf 'revision=%s\ntree=%s\n' "$revision" "$tree" > "$tmp/consumer/scripts/sdk-source.properties"
if TEST_MISSING_RELEASE=1 bash "$tmp/consumer/scripts/fetch-sdk.sh"; then
    echo "Missing release artifact unexpectedly accepted." >&2
    exit 1
fi
test "$(cat "$tmp/consumer/app/libs/weartak-plugin-sdk-debug.aar")" = debug
test "$(cat "$tmp/consumer/app/libs/weartak-plugin-sdk-release.aar")" = release
mkdir -p "$tmp/bin"
real_git="$(command -v git)"
cat > "$tmp/bin/git" <<'EOF'
#!/usr/bin/env bash
set -euo pipefail
for arg in "$@"; do
    if [ "$arg" = fetch ]; then
        [ "${GIT_TERMINAL_PROMPT:-}" = 0 ]
        [ "${LC_ALL:-}" = C ]
        [[ " $* " = *" -c credential.helper= "* ]]
        [ "$("$GIT_ASKPASS" "Username for 'https://git.tak.gov': ")" = "$EXPECTED_USER" ]
        [ "$("$GIT_ASKPASS" "Password for 'https://${EXPECTED_USER}@git.tak.gov': ")" = "$EXPECTED_TOKEN" ]
        if "$GIT_ASKPASS" "Password for 'https://other.example': " >/dev/null 2>&1; then
            echo "Credentials accepted for an unexpected host." >&2
            exit 1
        fi
    fi
done
unset GIT_CONFIG_COUNT GIT_CONFIG_KEY_0 GIT_CONFIG_VALUE_0
exec "$REAL_GIT" "$@"
EOF
chmod +x "$tmp/bin/git"
REAL_GIT="$real_git" PATH="$tmp/bin:$PATH" CI_JOB_TOKEN=job-fixture \
    EXPECTED_USER=gitlab-ci-token EXPECTED_TOKEN=job-fixture bash "$tmp/consumer/scripts/fetch-sdk.sh"
REAL_GIT="$real_git" PATH="$tmp/bin:$PATH" CI_JOB_TOKEN=job-fixture SDK_READ_TOKEN=read-fixture \
    EXPECTED_USER=oauth2 EXPECTED_TOKEN=read-fixture bash "$tmp/consumer/scripts/fetch-sdk.sh"
echo "SDK acquisition checks passed."
