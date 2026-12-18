#!/usr/bin/env bash
# Build the two distributions before starting an IDE. Preserve both logs on a rate limit.
set -euo pipefail
report=build/acceptance-report
mkdir -p "$report"
log="$report/gradle.log"

build_distributions() {
    xvfb-run -a gradle --no-daemon --no-build-cache --console=plain --warning-mode=all \
        -PgoAcceptanceChecks=true :go-tools:buildPlugin :go-tools:goAcceptancePlugin :go-tools:goAcceptanceGeometryChecks 2>&1 | tee "$log"
}

if build_distributions; then exit 0; else status=$?; fi
# Only a Maven Central HTTP 429 during compile classpath resolution qualifies.
# A compiler, companion, geometry or IDE failure must remain a failure.
[[ $(grep '^> Task .* FAILED$' "$log") == '> Task :go-tools:compileKotlin FAILED' ]] || exit "$status"
grep -Fq "Could not resolve all files for configuration ':go-tools:compileClasspath'." "$log" || exit "$status"
grep -Eq "Could not (GET|HEAD) 'https://repo[.]maven[.]apache[.]org/maven2/[^']+'[.] Received status code 429 from server:" "$log" || exit "$status"
mv "$log" "$report/gradle-429.log"
echo 'Maven Central HTTP 429. Retrying the pre-IDE build once in 60 seconds.' >&2
sleep 60
build_distributions
