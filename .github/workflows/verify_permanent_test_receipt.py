"""Verify an externally signed TEST APK against its original CI release build. No signing key is needed."""
import base64
import hashlib
import json
import os
import re
import shutil
import subprocess
import sys
from pathlib import Path

RECEIPT = Path("docs/redesign/permanent-test-receipt.json")
REPOSITORY = "Willzy12h/bedjet-android"
BRANCH = "codex/nocturne-permanent-test-acceptance"
REQUIRED_JOBS = {"prepare", "gate", "release-build", "screenshots", "build"}


def read_receipt(path):
    r = json.loads(path.read_text())
    integers = {"build_run_id", "build_attempt", "version_code"}
    patterns = {"source_commit": "[0-9a-f]{40}", "signed_blob_sha": "[0-9a-f]{40}",
                "apk_sha256": "[0-9a-f]{64}", "version_name": "[0-9][A-Za-z0-9.+_-]{0,127}"}
    if not isinstance(r, dict) or set(r) != integers | set(patterns):
        raise ValueError("Unexpected permanent TEST receipt fields")
    if any(type(r[k]) != int or r[k] < 1 for k in integers) or not 20261079 < r["version_code"] <= 2100000000:
        raise ValueError("Invalid build or upgrade version")
    if any(not isinstance(r[k], str) or not re.fullmatch(pattern, r[k]) for k, pattern in patterns.items()):
        raise ValueError("Invalid source, APK identity or version")
    return r


def api(path):
    return json.loads(subprocess.check_output(["gh", "api", f"repos/{REPOSITORY}/{path}"]))


def build_evidence(r, get):
    run_id, attempt = r["build_run_id"], r["build_attempt"]
    run = get(f"actions/runs/{run_id}/attempts/{attempt}")
    if (run["id"] != run_id or run["run_attempt"] != attempt or run["path"] != ".github/workflows/build.yml"
            or run["event"] != "push" or run["head_branch"] != BRANCH or run["head_sha"] != r["source_commit"]
            or run["repository"]["full_name"] != REPOSITORY or run["head_repository"]["full_name"] != REPOSITORY):
        raise ValueError("Build run does not identify the requested acceptance branch, source and attempt")

    # Re-running just the failed jobs keeps earlier successful jobs, including their original artefact attempt.
    effective = {}
    for requested in range(attempt, 0, -1):
        result = get(f"actions/runs/{run_id}/attempts/{requested}/jobs?per_page=100")
        if result["total_count"] != len(result["jobs"]):
            raise ValueError("Incomplete build job inventory")
        for job in result["jobs"]:
            name = job["name"]
            if name in REQUIRED_JOBS and name not in effective:
                job_attempt = job.get("run_attempt", requested)
                if (job["run_id"] != run_id or job["head_sha"] != r["source_commit"]
                        or not 1 <= job_attempt <= requested or job["conclusion"] != "success"):
                    raise ValueError(f"Acceptance check {name} did not pass on this source")
                effective[name] = {"job_id": job["id"], "attempt": job_attempt, "conclusion": job["conclusion"]}
        if set(effective) == REQUIRED_JOBS:
            break
    if set(effective) != REQUIRED_JOBS:
        raise ValueError("Missing required acceptance checks")
    return {"run_id": run_id, "attempt": attempt, "run_number": run["run_number"], "checks": effective}


def main():
    if os.environ["GITHUB_REPOSITORY"] != REPOSITORY or os.environ["GITHUB_REF"] != f"refs/heads/{BRANCH}":
        raise ValueError("Unexpected repository or branch")
    r = read_receipt(RECEIPT)
    source = r["source_commit"]
    receipt_commit = os.environ["GITHUB_SHA"]
    subprocess.run(["git", "merge-base", "--is-ancestor", source, receipt_commit], check=True)
    # A receipt copied forward over a newer application or CI change cannot deliver the older candidate.
    changed = subprocess.check_output(["git", "rev-list", "-1", "--full-history", f"{source}..{receipt_commit}",
                                       "--", ".", ":(exclude)docs/**"], text=True).strip()
    if changed:
        raise ValueError(f"Application or workflow changed after the checked source at {changed}")

    evidence = build_evidence(r, api)
    root = Path(os.environ["RUNNER_TEMP"])
    out = root / "permanent-test"
    out.mkdir()
    (out / "receipt.json").write_text(json.dumps(r, indent=2) + "\n")
    (out / "build-checks.json").write_text(json.dumps(dict(evidence, receipt_commit=receipt_commit), indent=2) + "\n")
    unsigned = root / "unsigned"
    input_name = f"nocturne-permanent-test-input-{r['build_run_id']}-{evidence['checks']['release-build']['attempt']}"
    subprocess.run(["gh", "run", "download", str(r["build_run_id"]), "--repo", REPOSITORY,
                    "--name", input_name, "--dir", str(unsigned)], check=True)
    blob_id = r["signed_blob_sha"]
    blob = api(f"git/blobs/{blob_id}")
    if blob["sha"] != blob_id or blob["encoding"] != "base64" or not 0 < blob["size"] <= 100 * 1024 * 1024:
        raise ValueError("Unexpected staged Git blob metadata")
    data = base64.b64decode("".join(blob["content"].splitlines()), validate=True)
    git_hash = hashlib.sha1(f"blob {len(data)}\0".encode() + data).hexdigest()
    if len(data) != blob["size"] or git_hash != blob_id or hashlib.sha256(data).hexdigest() != r["apk_sha256"]:
        raise ValueError("Staged APK bytes do not match the receipt")
    apk = out / f"nocturne-{r['version_code']}-PERMANENT-TEST.apk"
    apk.write_bytes(data)
    del data, blob

    sys.path.insert(0, str(Path(os.environ["GITHUB_WORKSPACE"]) / "trusted/.github/workflows"))
    from release_artifacts import command, write_metadata
    from release_signing import apk_payload
    from permanent_test_signing import EXPECTED_CERT_SHA256, certificate_digest

    # The trusted metadata helper verifies HEAD, its tree and its clean worktree. No candidate code executes.
    subprocess.run(["git", "checkout", "--detach", source], check=True)
    tools = Path(os.environ["ANDROID_HOME"]) / "build-tools/35.0.0"
    original = unsigned / "app-release-unsigned.apk"
    checked = root / "recheck" / "release-metadata.json"
    metadata = write_metadata(original, tools, checked, source, "unsigned", "", r["version_code"], r["version_name"])
    if metadata != json.loads((unsigned / "release-metadata.json").read_text()):
        raise ValueError("Unsigned APK does not match the source, version and digest recorded by release-build")
    if "application-debuggable" in (checked.parent / "apk-badging.txt").read_text().splitlines():
        raise ValueError("The candidate is debuggable")
    signature = command(tools / "apksigner", "verify", "--verbose", "--print-certs", "--min-sdk-version", "24", apk)
    if certificate_digest(signature) != EXPECTED_CERT_SHA256:
        raise ValueError("Incorrect permanent TEST signer or v2/v3 signature")
    write_metadata(apk, tools, out / "release-metadata.json", source, "permanent-test", EXPECTED_CERT_SHA256,
                   r["version_code"], r["version_name"])
    subprocess.run([tools / "zipalign", "-c", "-P", "16", "4", apk], check=True)
    if apk_payload(apk) != apk_payload(original):
        raise ValueError("Signed APK payload does not match the verified CI binary")
    (out / "signature.txt").write_text(signature)
    shutil.copyfile(checked, out / "unsigned-metadata.json")
    with Path(os.environ["GITHUB_OUTPUT"]).open("a") as f:
        f.write(f"source={source}\n")


if __name__ == "__main__":
    main()
