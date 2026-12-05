"""Regression tests for selecting the unsigned build whose APK will be verified."""
import json
from pathlib import Path
import tempfile
import unittest

from verify_permanent_test_receipt import BRANCH, REPOSITORY, REQUIRED_JOBS, build_evidence, read_receipt


class ReceiptTest(unittest.TestCase):
    def setUp(self):
        self.r = {"build_run_id": 123, "build_attempt": 2, "source_commit": "a" * 40, "version_name": "1.3.0-test.2",
                  "version_code": 20261280, "signed_blob_sha": "b" * 40, "apk_sha256": "c" * 64}
        repo = {"full_name": REPOSITORY}
        self.run_record = {"id": 123, "run_number": 153, "run_attempt": 2, "path": ".github/workflows/build.yml",
                           "event": "push", "head_branch": BRANCH, "head_sha": self.r["source_commit"],
                           "repository": repo, "head_repository": repo}

    def get(self, path):
        if path.endswith("/2"):
            return self.run_record
        if path.endswith("/2/jobs?per_page=100"):
            names, attempt = ("gate", "build"), 2
        elif path.endswith("/1/jobs?per_page=100"):
            names, attempt = sorted(REQUIRED_JOBS), 1
        else:
            self.fail(f"Unexpected endpoint {path}")
        jobs = [{"id": 100 * attempt + i, "name": name, "run_id": 123, "head_sha": self.r["source_commit"],
                 "run_attempt": attempt, "conclusion": "success"} for i, name in enumerate(names)]
        return {"total_count": len(jobs), "jobs": jobs}

    def test_failed_jobs_rerun_uses_the_actual_release_build_attempt(self):
        result = build_evidence(self.r, self.get)
        self.assertEqual(2, result["checks"]["gate"]["attempt"])
        self.assertEqual(1, result["checks"]["release-build"]["attempt"])

    def test_nonpassing_recent_check_cannot_fall_back_to_older_green(self):
        for conclusion in ("failure", "skipped", "cancelled", None):
            def get(path):
                result = self.get(path)
                if path.endswith("/2/jobs?per_page=100"):
                    result["jobs"][0]["conclusion"] = conclusion
                return result
            with self.subTest(conclusion=conclusion), self.assertRaises(ValueError):
                build_evidence(self.r, get)

    def test_refuses_other_runs_repositories_workflows_and_revisions(self):
        for field, value in {"head_sha": "d" * 40, "head_branch": "main", "head_repository": {"full_name": "other/fork"},
                             "event": "pull_request", "path": ".github/workflows/gallery.yml", "id": 456,
                             "run_attempt": 3}.items():
            with self.subTest(field=field), self.assertRaises(ValueError):
                build_evidence(self.r, lambda _: dict(self.run_record, **{field: value}))

    def test_receipt_accepts_only_exact_upgrade_identifiers(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "receipt.json"
            path.write_text(json.dumps(self.r))
            self.assertEqual(self.r, read_receipt(path))
            for update in ({"build_attempt": True}, {"signed_blob_sha": "elsewhere"}, {"version_code": 20261079},
                           {"apk_sha256": "00"}, {"source_commit": "main"}, {"extra": "value"}):
                with self.subTest(update=update), self.assertRaises(ValueError):
                    path.write_text(json.dumps(dict(self.r, **update)))
                    read_receipt(path)


if __name__ == "__main__":
    unittest.main()
