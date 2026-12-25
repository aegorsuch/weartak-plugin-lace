"""Publish a verified, strictly newer LACE Dev APK to GitHub."""

import argparse
import hashlib
import json
from pathlib import Path
import re
import subprocess
import sys
import tempfile


REPO = "aegorsuch/weartak-plugin-lace"
PACKAGE = "com.weartak.plugin.lace.dev"
SIGNER = "a3ed63aa088d53fcd0b5e3f2dabeda4cf06775bbaa0b5d29e4d4a286a16d4830"
ROOT = Path(__file__).resolve().parent.parent


class PublishError(Exception):
    pass


def run(*args, cwd=ROOT):
    try:
        result = subprocess.run(
            [str(arg) for arg in args], cwd=cwd, capture_output=True, check=True
        )
    except (OSError, subprocess.CalledProcessError) as error:
        raise PublishError(f"Command failed: {args[0]}") from error
    return result.stdout.decode("utf-8").replace("\r\n", "\n").strip()


def apk_info(aapt, apk):
    output = run(aapt, "dump", "badging", apk)
    match = re.search(
        r"^package: name='([^']+)' versionCode='([0-9]+)' versionName='([^']*)'",
        output,
        re.MULTILINE,
    )
    if not match:
        raise PublishError(f"Cannot read APK identity: {apk.name}")
    return match.group(1), int(match.group(2)), match.group(3)


def verify_signer(apksigner, apk):
    output = run(apksigner, "verify", "--print-certs", apk)
    digests = re.findall(r"^Signer #[0-9]+ certificate SHA-256 digest: ([0-9a-fA-F]+)$", output, re.MULTILINE)
    if len(digests) != 1 or digests[0].lower() != SIGNER:
        raise PublishError("APK is not signed solely by the dedicated Dev signer.")


def verify_version(package, code, published):
    if package != PACKAGE:
        raise PublishError("APK package is not LACE Dev.")
    if not 591 <= code <= 2_100_000_000:
        raise PublishError("Dev versionCode is outside the permitted range.")
    if published and code <= max(published):
        raise PublishError(f"Dev versionCode {code} must exceed published code {max(published)}.")


def published_dev_codes(aapt):
    pages = json.loads(run("gh", "api", "--paginate", "--slurp", f"repos/{REPO}/releases?per_page=100"))
    if not isinstance(pages, list) or not all(isinstance(page, list) for page in pages):
        raise PublishError("Unexpected GitHub releases response.")
    codes = []
    for release in (release for page in pages for release in page):
        tag = release["tag_name"]
        assets = [asset for asset in release["assets"] if asset["name"].endswith(".apk")]
        if not assets:
            if tag.startswith("dev-"):
                raise PublishError(f"Dev release {tag} has no APK; cannot establish version history.")
            continue
        with tempfile.TemporaryDirectory() as directory:
            run("gh", "release", "download", tag, "--repo", REPO, "--pattern", "*.apk", "--dir", directory)
            apks = list(Path(directory).glob("*.apk"))
            if len(apks) != len(assets):
                raise PublishError(f"Could not inspect every APK in {tag}.")
            for apk in apks:
                package, code, _ = apk_info(aapt, apk)
                if package != PACKAGE and tag.startswith("dev-"):
                    raise PublishError(f"Unexpected APK package in {tag}.")
                if package == PACKAGE:
                    codes.append(code)
    return codes


def publish(apk, aapt, apksigner):
    if run("git", "status", "--porcelain", "--untracked-files=normal"):
        raise PublishError("Commit or remove all worktree changes before publishing.")
    sha = run("git", "rev-parse", "HEAD")
    if not re.fullmatch(r"[0-9a-f]{40}", sha):
        raise PublishError("Cannot establish source commit.")
    source = json.loads(run("gh", "api", f"repos/{REPO}/git/commits/{sha}"))
    if source.get("sha") != sha:
        raise PublishError("Source commit is not available in the GitHub repository.")
    package, code, version = apk_info(aapt, apk)
    if not version.endswith("-dev"):
        raise PublishError("APK versionName is not a Dev version.")
    verify_signer(apksigner, apk)
    verify_version(package, code, published_dev_codes(aapt))
    digest = hashlib.sha256(apk.read_bytes()).hexdigest()
    sdk_properties = (ROOT / "scripts" / "sdk-source.properties").read_text(encoding="utf-8")
    sdk_match = re.search(r"^revision=([0-9a-f]{40})$", sdk_properties, re.MULTILINE)
    if not sdk_match:
        raise PublishError("Cannot establish pinned SDK source revision.")
    tag = f"dev-{version}-v{code}-{sha[:8]}"
    notes = (
        f"LACE Dev for WearTAK Dev. Installs alongside production.\n\n"
        f"- Package: `{package}`\n- Version: `{version}` (versionCode `{code}`)\n"
        f"- APK SHA-256: `{digest}`\n- Dev signer SHA-256: `{SIGNER}`\n"
        f"- [Exact LACE source](https://github.com/{REPO}/tree/{sha})\n"
        "- [Pinned SDK source](https://github.com/aegorsuch/weartak-plugin-sdk/tree/"
        f"{sdk_match.group(1)})\n"
        f"- [Build instructions](https://github.com/{REPO}/blob/{sha}/ci/dev-build.md)\n\n"
        "Licenses and notices are bundled in the APK."
    )
    ref = json.loads(run(
        "gh", "api", "--method", "POST", f"repos/{REPO}/git/refs",
        "-f", f"ref=refs/tags/{tag}", "-f", f"sha={sha}",
    ))
    if ref.get("object", {}).get("sha") != sha:
        raise PublishError("Created tag does not point to the verified source commit.")
    run(
        "gh", "release", "create", tag, apk, "--repo", REPO, "--verify-tag",
        "--prerelease", "--title", f"LACE {version} (v{code})", "--notes", notes,
    )
    return tag, sha, code, digest


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk", type=Path)
    parser.add_argument("--aapt", required=True, type=Path)
    parser.add_argument("--apksigner", required=True, type=Path)
    args = parser.parse_args()
    try:
        tag, sha, code, digest = publish(args.apk.resolve(), args.aapt.resolve(), args.apksigner.resolve())
    except (PublishError, OSError, ValueError, KeyError) as error:
        print(f"Dev publication failed: {error}", file=sys.stderr)
        return 1
    print(f"Published {tag} from {sha}, versionCode {code}, SHA-256 {digest}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
