#!/usr/bin/env bash
# From the candidate checkout: bash r29-final-6-ci.sh [run|dark|dark-wait|integration|integration-wait|wait|download] [commit]
# Only run, dark and integration dispatch workflows. Build is already scheduled by the push.
set -euo pipefail
mode=${1:-download}
suite=all
case "$mode" in
    run|wait|download) workflows=(build native-tests go-platform integration-tests) ;;
    dark|dark-wait) workflows=(build integration-tests) ;;
    integration|integration-wait) suite=integration; workflows=(build integration-tests) ;;
    *) echo "Use run, dark, dark-wait, integration, integration-wait, wait or download" >&2; exit 2 ;;
esac
dispatch() { [[ $mode == run || $mode == dark || $mode == integration ]]; }
focused() { [[ $mode == dark || $mode == dark-wait || $suite == integration ]]; }
for cmd in git gh zip python3; do command -v "$cmd" >/dev/null || { echo "Missing $cmd" >&2; exit 1; }; done
python3 -c 'import sys; sys.exit(0 if sys.version_info >= (3, 11) else "Python 3.11+ required")'
repo=LampaTorsherov/openide-tools
root=$(git rev-parse --show-toplevel)
sha=$(git rev-parse --verify "${2:-HEAD}^{commit}")
dest=${DEST:-"$HOME/home/Download"}
mkdir -p "$dest"
dest=$(cd "$dest" && pwd)
name="r29-final-6-${sha:0:7}"
if focused; then name="b10-dark-1.0-${sha:0:7}"; fi
if [[ $suite == integration ]]; then name="b10-integration-dark-1.0-${sha:0:7}"; fi
tmp=$(mktemp -d)
trap 'rm -rf -- "$tmp"' EXIT
base="$tmp/$name"
mkdir -p "$base"
if [[ -n ${BUILD_RUN_ID:-} && ! $BUILD_RUN_ID =~ ^[1-9][0-9]*$ ]]; then
    echo 'Invalid BUILD_RUN_ID' >&2; exit 2
fi

list_runs() {
    gh run list -R "$repo" -w "$1.yml" --branch dev --commit "$sha" --limit 30 \
        --json databaseId,status --jq '.[] | [.databaseId,.status] | @tsv'
}

if dispatch; then
    [[ $(gh api "repos/$repo/commits/dev" --jq .sha) == "$sha" ]] || {
        echo 'Remote dev differs from the requested commit. No workflows started.' >&2; exit 1;
    }
    [[ $(git -C "$root" rev-parse HEAD) == "$sha" ]] || { echo 'Use the candidate checkout.' >&2; exit 1; }
fi

# A partial job has the same workflow name, but its six-profile gate is skipped.
# Never combine independent partial runs or fall back behind a pending rerun.
select_run() {
    local wf=$1 rows id status gate
    rows=$(list_runs "$wf") || return 1
    while read -r id status; do
        [[ $id =~ ^[0-9]+$ ]] || continue
        if [[ $wf == build && -n ${BUILD_RUN_ID:-} && $id != "$BUILD_RUN_ID" ]]; then continue; fi
        if [[ -f "$tmp/$wf.before" ]] && grep -q "^$id[[:space:]]" "$tmp/$wf.before"; then continue; fi
        if [[ $status != completed ]]; then
            if [[ $mode == download ]]; then continue; fi
            return 0
        fi
        if [[ $wf == integration-tests ]]; then
            gate=$(gh run view "$id" -R "$repo" --json jobs --jq \
                '.jobs[] | select(.name == "R28 six-profile evidence gate") | .conclusion') || return 1
            if focused; then
                [[ $gate == skipped || -z $gate ]] || continue
                local jobs
                jobs=$(gh run view "$id" -R "$repo" --json jobs --jq \
                    '.jobs[] | select(.name | startswith("acceptance (")) | .name') || return 1
                [[ $jobs == 'acceptance (dark, 1.0)' ]] || continue
            elif [[ $gate == skipped || -z $gate ]]; then continue; fi
        fi
        echo "$id"
        return 0
    done <<<"$rows"
}

deadline=$((SECONDS+25200))
result=0
for wf in "${workflows[@]}"; do
    while :; do
        id=$(select_run "$wf")
        if [[ -n $id || $mode == download ]]; then break; fi
        if (( SECONDS >= deadline )); then echo 'Timeout. Resume with integration-wait, dark-wait or wait for the corresponding run.' >&2; exit 1; fi
        echo "Waiting for $wf on ${sha:0:7}"
        sleep 45
    done
    if [[ -z $id ]]; then echo "Missing $wf" >&2; result=1; continue; fi
    dir="$base/$wf/run-$id"
    mkdir -p "$dir"
    echo "$wf $id"
    gh run view "$id" -R "$repo" --json databaseId,headSha,status,conclusion,jobs,url >"$dir/run.json"
    if ! gh run view "$id" -R "$repo" --log >"$dir/workflow.log" 2>"$dir/log.err"; then
        echo "Missing workflow log for $id" >&2
    fi
    # final_r28.py reads artifact folders directly beside run.json.
    if [[ $wf == go-platform ]]; then
        # Older gh versions omit attempt from run view. Never mix artifacts from reruns.
        if ! attempt=$(gh api "repos/$repo/actions/runs/$id" --jq .run_attempt 2>"$dir/attempt.err") ||
                [[ ! $attempt =~ ^[1-9][0-9]*$ ]]; then
            echo "Missing platform attempt for $id. Keeping other reports." >&2
            result=1
            continue
        fi
        args=(-n "go-platform-$id-$attempt" -D "$dir/go-platform")
    elif [[ $wf == integration-tests ]] && focused; then
        report="go-integration-report-$suite-scale-1.0-dark"
        args=(-n "$report" -D "$dir/$report")
    elif [[ $wf == native-tests ]]; then
        args=(-n go-native-report -D "$dir/go-native-report")
    else
        args=(-p '*report*' -D "$dir")
    fi
    if ! gh run download "$id" -R "$repo" "${args[@]}" 2>"$dir/artifacts.err"; then
        echo "Incomplete reports for $id" >&2; result=1
    fi
    if [[ $wf == build ]]; then
        if ! gh run download "$id" -R "$repo" -n remote-tools -D "$dir/remote-tools" 2>"$dir/remote-tools.err"; then
            echo "Missing remote-tools distribution for $id" >&2
            result=1
        fi
        if ! selected=$(GITHUB_REPOSITORY="$repo" GITHUB_SHA="$sha" BUILD_RUN_ID="$id" \
                python3 -B "$root/tools/ci/go_candidate.py" collect "$dir/go-tools" 2>"$dir/go-tools.err"); then
            echo "No verified Go Tools candidate for Build $id. See go-tools.err." >&2
            python3 -c 'import json,sys
run = json.load(open(sys.argv[1], encoding="utf-8"))
for job in run.get("jobs", []):
    if job.get("conclusion") != "success":
        print(job["name"], job.get("conclusion"), flush=True)' "$dir/run.json" >&2 || true
            result=1
            # A failed Build may still have useful files. Never dispatch on this fallback.
            gh run download "$id" -R "$repo" -n go-tools -D "$dir/unverified" 2>>"$dir/go-tools.err" || true
        fi
        if dispatch || focused; then
            if (( result != 0 )); then
                echo 'Build or Host evidence incomplete. No workflows started.' >&2
                break
            fi
            read -r artifact hash <<<"$selected"
            if ! dispatch; then continue; fi
            if [[ $(gh api "repos/$repo/commits/dev" --jq .sha) != "$sha" ]]; then
                echo 'Remote dev moved. No workflows started.' >&2
                result=1
                break
            fi
            inputs=(-f "build_run_id=$id" -f "artifact_id=$artifact" -f "plugin_sha256=$hash")
            if focused; then
                list_runs integration-tests >"$tmp/integration-tests.before"
                gh workflow run integration-tests.yml -R "$repo" --ref dev "${inputs[@]}" \
                    -f profile=partial -f theme=dark -f scale=1.0 -f "suite=$suite"
                echo "Dispatched Dark 1.0 ($suite). To resume collection use $mode-wait."
                continue
            fi
            for next in native-tests go-platform integration-tests; do
                list_runs "$next" >"$tmp/$next.before"
            done
            gh workflow run native-tests.yml -R "$repo" --ref dev
            gh workflow run go-platform.yml -R "$repo" --ref dev "${inputs[@]}"
            gh workflow run integration-tests.yml -R "$repo" --ref dev "${inputs[@]}" -f profile=matrix
        fi
    fi
done

[[ -n $(find "$base" -name run.json -print -quit) ]] || { echo 'No completed runs to archive.' >&2; exit 1; }
validator=tools/acceptance/final_r28.py
if focused; then
    # No final_r28 summary from a partial run, even if all scenarios passed.
    if (( result == 0 )); then
        python3 -B - "$dir" "$sha" "$artifact" "$hash" "$base/build" "$suite" <<'PYTHON' || result=1
import json
from pathlib import Path
import sys

folder, sha, artifact, digest, builds, suite = sys.argv[1:]
root = Path(folder)
report = root / f"go-integration-report-{suite}-scale-1.0-dark"
expected_pass = {"all": 126, "integration": 80}[suite]
def read(path):
    return json.loads(path.read_text(encoding="utf-8"))
build, = Path(builds).glob("run-*/run.json")
expected = dict(commit=sha, runId=str(read(build)["databaseId"]), artifactId=int(artifact), pluginSha256=digest)
if read(report / "go-candidate.json") != expected:
    sys.exit("Dark 1.0 candidate mismatch")
run = read(root / "run.json")
summary = read(report / "summary.json")
print("Dark 1.0 only", summary["pass"], "PASS", summary["fail"], "FAIL", summary["notRun"], "NOT_RUN")
if (run["headSha"] != sha or run["conclusion"] != "success" or summary["revision"] != sha
        or summary["suite"] != suite or summary["pass"] != expected_pass or summary["fail"] or summary["notRun"]
        or summary["infrastructureErrors"]):
    sys.exit("Dark 1.0 failed or incomplete")
PYTHON
    fi
elif [[ $(git rev-parse HEAD) == "$sha" ]] &&
    git -C "$root" diff --quiet "$sha" -- tools/acceptance tools/ci docs/R28_ACCEPTANCE_PLAN.md \
        LICENSE.md plugins/go/build.gradle.kts plugins/go/src/main/resources/META-INF/licenses/jgraphx.txt plugins/go/src/main/resources/icons/NOTICE.txt; then
    python3 -B "$root/$validator" --reports "$base" --revision "$sha" --output "$base/r29-final-summary.json" || result=1
else
    echo 'Local reconciliation skipped. Validate the extracted archive with Python 3 on the matching checkout.' >&2
    result=1
fi
# Keep failed runs and incomplete evidence available for diagnosis.
cd "$tmp"
zip -1qr "$name.zip" "$name"
file="$dest/$name.zip"
if [[ -e "$file" ]]; then file="$dest/$name-$(date +%Y%m%d-%H%M%S)-$$.zip"; fi
mv "$name.zip" "$file"
echo "$file"
exit "$result"
