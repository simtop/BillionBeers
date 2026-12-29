#!/usr/bin/env python3
"""Exercise native-aware change-scope selection in isolated Git fixtures."""

from __future__ import annotations

import json
import os
from pathlib import Path
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[2]
SCRIPT = ROOT / ".github/scripts/detect-change-scope.sh"


def git(directory: Path, *args: str) -> str:
    return subprocess.check_output(["git", *args], cwd=directory, text=True).strip()


def commit(directory: Path, message: str) -> str:
    status = subprocess.check_output(["git", "status", "--porcelain"], cwd=directory, text=True)
    changed = [line[3:] for line in status.splitlines()]
    git(directory, "add", *changed)
    subprocess.run(["git", "-c", "user.email=ci@example.invalid", "-c", "user.name=CI", "commit", "-m", message], cwd=directory, check=True, stdout=subprocess.DEVNULL)
    return git(directory, "rev-parse", "HEAD")


def run_detector(
    directory: Path, *, event: str, action: str, base: str, before: str = "", after: str = "",
    jobs: str = "[]", prior_base: str | None = None, prior_pr: int = 42,
    prior_lanes: str | None = "11111", verified_checkout: bool = True,
) -> dict[str, str]:
    output = directory / "github-output"
    previous_jobs = json.loads(jobs)
    for job in previous_jobs:
        if job["name"] == "Detect change scope" and prior_lanes is not None:
            job["steps"] = [{
                "name": f"PR {prior_pr} base {prior_base or base} lanes {prior_lanes}",
                "conclusion": "success",
            }]
    gh = directory / "gh"
    gh.write_text(
        "#!/bin/sh\n"
        "case \"$*\" in\n"
        "  *workflows/ci.yml/runs*) printf '12345\\n' ;;\n"
        f"  *jobs*) printf '%s\\n' '{json.dumps(previous_jobs)}' | jq -c '.[]' ;;\n"
        "  *) exit 1 ;;\n"
        "esac\n"
    )
    gh.chmod(0o755)
    environment = os.environ | {
        "EVENT_NAME": event,
        "EVENT_ACTION": action,
        "BASE_SHA": base,
        "PR_CONTEXT": f"PR 42 base {base}" if verified_checkout else "",
        "BEFORE": before,
        "AFTER": after,
        "REPO": "example/repository",
        "GH_TOKEN": "test-token",
        "GITHUB_OUTPUT": str(output),
        "PATH": f"{directory}:{os.environ['PATH']}",
    }
    subprocess.run(["bash", str(SCRIPT)], cwd=directory, env=environment, check=True, stdout=subprocess.DEVNULL)
    return dict(line.split("=", 1) for line in output.read_text().splitlines())


def desktop_selected(directory: Path, **inputs: str) -> str:
    output = directory / "github-output"
    output.unlink(missing_ok=True)
    environment = os.environ | {
        "GITHUB_OUTPUT": str(output), "EVENT_NAME": "pull_request",
        "PR_CONTEXT": "verified", "BASE_SHA": "", "BEFORE": "", "FORCE_FULL": "", "TESTED_SHA": "",
    } | inputs
    subprocess.run(["bash", str(SCRIPT), "--desktop-package"], cwd=directory, env=environment,
                   check=True, capture_output=True)
    return output.read_text().strip()


with tempfile.TemporaryDirectory() as temporary:
    repository = Path(temporary)
    git(repository, "init", "-q")
    (repository / ".github/scripts").mkdir(parents=True)
    (repository / ".github/scripts/detect-change-scope.sh").write_bytes(SCRIPT.read_bytes())
    (repository / ".gitignore").write_text("gh\ngithub-output\n")
    git(repository, "add", ".")
    base = commit(repository, "base")

    assert run_detector(repository, event="push", action="", base=base) == {
        "unit": "true",
        "screenshot": "true",
        "instrumented": "true",
        "native": "true",
        "web": "true",
    }

    (repository / "README.md").write_text("docs\n")
    docs_head = commit(repository, "docs")
    jobs = '[{"name":"Detect change scope","conclusion":"success"},{"name":"Unit Tests","conclusion":"success"},{"name":"Screenshot Tests (Paparazzi)","conclusion":"success"},{"name":"Instrumented Tests (Gradle Managed Device)","conclusion":"success"},{"name":"Native Tests (Apple)","conclusion":"success"},{"name":"Web Tests (Wasm/static)","conclusion":"success"}]'
    assert run_detector(repository, event="pull_request", action="synchronize", base=base, before=base, after=docs_head, jobs=jobs) == {
        "unit": "false",
        "screenshot": "false",
        "instrumented": "false",
        "native": "false",
        "web": "false",
    }

    (repository / "feature/src/iosSimulatorArm64Test").mkdir(parents=True)
    (repository / "feature/src/iosSimulatorArm64Test/NativeTest.kt").write_text("class NativeTest\n")
    native_head = commit(repository, "native test")
    native_result = run_detector(repository, event="pull_request", action="synchronize", base=base, before=docs_head, after=native_head, jobs=jobs)
    assert native_result == {
        "unit": "false",
        "screenshot": "false",
        "instrumented": "false",
        "native": "true",
        "web": "false",
    }, native_result
    current_push = dict(event="pull_request", action="synchronize", base=base, before=docs_head, after=native_head)
    for missing_evidence in (
        {"prior_base": "a" * 40}, {"prior_pr": 43}, {"prior_lanes": None},
        {"verified_checkout": False},
    ):
        result = run_detector(repository, **current_push, jobs=jobs, **missing_evidence)
        assert all(selected == "true" for selected in result.values()), (missing_evidence, result)

    skipped_unit = jobs.replace('"name":"Unit Tests","conclusion":"success"', '"name":"Unit Tests","conclusion":"skipped"')
    assert run_detector(repository, **current_push, jobs=skipped_unit)["unit"] == "true"
    assert run_detector(repository, **current_push, jobs=skipped_unit, prior_lanes="01111")["unit"] == "false"

    (repository / "feature/src/commonTest").mkdir(parents=True)
    (repository / "feature/src/commonTest/CommonTest.kt").write_text("class CommonTest\n")
    common_head = commit(repository, "common test")
    assert run_detector(repository, event="pull_request", action="synchronize", base=base, before=native_head, after=common_head, jobs=jobs) == {
        "unit": "true",
        "screenshot": "false",
        "instrumented": "false",
        "native": "true",
        "web": "false",
    }

    (repository / "scripts").mkdir()
    before_head = common_head
    for verifier, owner in (
        ("scripts/ios-framework-build.sh", ("native",)),
        (".github/scripts/test_ios_framework_build.py", ("native",)),
        ("scripts/verify-release-smoke-artifacts.sh", ("instrumented",)),
        ("scripts/check_apk_size_budget.py", ("instrumented",)),
        ("config/apk-size-budget.txt", ("instrumented",)),
        ("scripts/check_baseline_profile_mapping.py", ("instrumented",)),
        ("config/baseline-profile-max-missing-percent.txt", ("instrumented",)),
        ("scripts/test_check_baseline_profile_mapping.py", ()),
        ("scripts/verify_web_release_artifacts.py", ("web",)),
        ("scripts/test_verify_web_release_artifacts.py", ("web",)),
        ("scripts/web_smoke_devtools.cjs", ("web",)),
        ("scripts/test_web_smoke_devtools.cjs", ("web",)),
        ("scripts/prepare_release_version.py", ()),
        ("scripts/release_preflight.py", ()),
        ("scripts/web-image-proxy.py", ()),
        ("scripts/test_web_image_proxy.py", ()),
        ("qa/project.config.json", ()),
        ("skills/agent-qa/scripts/project_index.py", ()),
        ("scripts/test_qa_integration.py", ()),
    ):
        changed_path = repository / verifier
        changed_path.parent.mkdir(parents=True, exist_ok=True)
        changed_path.write_text("verifier change\n")
        verifier_head = commit(repository, f"change {verifier}")
        expected = {lane: "false" for lane in ("unit", "screenshot", "instrumented", "native", "web")}
        for lane in owner:
            expected[lane] = "true"
        # App verifiers fail open on first run; QA-only discovery is checked in format on every run.
        opened_result = run_detector(repository, event="pull_request", action="opened", base=before_head)
        assert opened_result == {lane: "true" if owner else "false" for lane in expected}, (verifier, opened_result)
        # Product verifier edits invalidate their owner; discovery changes preserve app verdicts.
        result = run_detector(repository, event="pull_request", action="synchronize", base=base, before=before_head, after=verifier_head, jobs=jobs)
        assert result == expected, (verifier, result)
        before_head = verifier_head

    previous = git(repository, "rev-parse", "HEAD")
    (repository / "README.md").write_text("Updated docs\n")
    docs = commit(repository, "docs only")
    assert desktop_selected(repository, BASE_SHA=previous) == "desktop_package=false"
    assert desktop_selected(repository, EVENT_NAME="push", BEFORE=previous) == "desktop_package=false"
    assert desktop_selected(repository, BASE_SHA="a" * 40) == "desktop_package=true"
    assert desktop_selected(repository, EVENT_NAME="workflow_dispatch", FORCE_FULL="true") == "desktop_package=true"
    android = repository / "app/src/main/kotlin/Screen.kt"
    android.parent.mkdir(parents=True, exist_ok=True)
    android.write_text("class Screen\n")
    android_head = commit(repository, "Android source")
    assert desktop_selected(repository, BASE_SHA=docs) == "desktop_package=false"
    docs = android_head
    for path in (
        "desktop-app/src/main/resources/icon.icns", "gradle/libs.versions.toml",
        "beer-database/schemas/com.simtop.billionbeers.database.BeersDatabase/8.json",
        "beer-database/src/commonMain/kotlin/com/simtop/billionbeers/database/BeersDatabase.kt",
        "beer-database/src/commonMain/kotlin/com/simtop/billionbeers/database/Migrations.kt",
        "gradle/wrapper/gradle-wrapper.properties", "scripts/verify_desktop_distribution.py",
        "scripts/smoke_desktop_distribution.py", ".github/workflows/ci.yml",
    ):
        source = repository / path
        source.parent.mkdir(parents=True, exist_ok=True)
        source.write_text("packaging input\n")
        head = commit(repository, f"change {path}")
        assert desktop_selected(repository, BASE_SHA=docs) == "desktop_package=true", path
        assert desktop_selected(repository, EVENT_NAME="push", BEFORE=docs) == "desktop_package=true", path
        assert desktop_selected(repository, EVENT_NAME="merge_group", BASE_SHA=docs) == "desktop_package=true", path
        assert desktop_selected(repository, EVENT_NAME="workflow_dispatch", TESTED_SHA=head) == "desktop_package=true", path
        docs = head

    source.unlink()
    commit(repository, "remove a packaging input")
    assert desktop_selected(repository, BASE_SHA=docs) == "desktop_package=true"

workflow = (ROOT / ".github/workflows/ci.yml").read_text()
report_workflow = (ROOT / ".github/workflows/ci-report.yml").read_text()
producer_name = next(line.removeprefix("name: ").strip() for line in workflow.splitlines() if line.startswith("name:"))
subscription = next(line.strip() for line in report_workflow.splitlines() if line.strip().startswith("workflows:"))
assert producer_name in subscription
assert "Regenerate Verification Metadata" in subscription
spotless_step = workflow.split("      - name: Run Spotless Check", 1)[1].split("\n      - name:", 1)[0]
assert "set -o pipefail" in spotless_step
assert "./gradlew spotlessCheck 2>&1 | tee" in spotless_step
for marker in (
    "native: ${{ steps.reuse.outputs.eligible == 'true' && steps.reuse.outputs.refresh_native || steps.filter.outputs.native }}",
    "web: ${{ steps.reuse.outputs.eligible == 'true' && 'false' || steps.filter.outputs.web }}",
    "name: Native Tests (Apple)",
    "name: Web Tests (Wasm/static)",
    "name: Desktop DMG Smoke (macOS)",
    "needs: [format-check, changes]",
    "make ios-compile",
    "make ios-framework",
    "make ios-test",
    "make web-verify",
    "make desktop-package-smoke",
    "- native-tests",
    "- web-tests",
):
    assert marker in workflow, marker

reporting = (ROOT / ".github/scripts/render-ci-pr-comment.py").read_text()
for marker in ("Compile Apple targets", "Link Apple frameworks", "Run Apple simulator tests", "native-test-reports"):
    assert marker in reporting, marker

subprocess.run(["bash", str(SCRIPT), "--self-test"], check=True)
print("Native change-scope scenarios passed")
