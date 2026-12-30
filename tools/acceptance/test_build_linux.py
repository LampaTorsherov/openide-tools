"""Exercise the Linux pre-IDE build without Gradle, X11, network or real delays."""
import platform
import subprocess
import tempfile
import unittest
from pathlib import Path


@unittest.skipUnless(platform.system() == "Linux", "Linux GUI workflow")
class LinuxBuildTests(unittest.TestCase):
    script = Path(__file__).with_name("build-linux.sh").resolve()
    limited = """> Task :go-tools:compileKotlin FAILED
> Could not resolve all files for configuration ':go-tools:compileClasspath'.
> Could not GET 'https://repo.maven.apache.org/maven2/example.pom'. Received status code 429 from server: Too Many Requests
"""

    def build(self, first, second=0, initial=17):
        with tempfile.TemporaryDirectory() as work:
            root = Path(work)
            (root / "first").write_text(first)
            result = subprocess.run(["bash", "-c", """
                next_status=$2
                initial_status=$3
                xvfb-run() {
                    [[ "$*" == *:go-tools:goAcceptancePlugin* && "$*" != *buildPlugin* ]] || return 90
                    if [[ -e attempted ]]; then
                        if [[ $next_status == 0 ]]; then echo second; else cat first; fi
                        return "$next_status"
                    fi
                    touch attempted
                    cat first
                    return "$initial_status"
                }
                sleep() { echo "$1" >> delays; }
                source "$1"
            """, "test", str(self.script), str(second), str(initial)],
                cwd=root, capture_output=True, timeout=5)
            report = root / "build/acceptance-report"
            return (result.returncode, {p.name: p.read_text() for p in report.glob("*.log")},
                    (root / "delays").read_text() if (root / "delays").exists() else "")

    def test_first_success(self):
        self.assertEqual(self.build("ok\n", initial=0), (0, {"gradle.log": "ok\n"}, ""))

    def test_one_retry_preserves_original_log_and_final_exit_code(self):
        for status in (0, 23):
            with self.subTest(status=status):
                logs = {"gradle-429.log": self.limited, "gradle.log": self.limited if status else "second\n"}
                self.assertEqual(self.build(self.limited, status), (status, logs, "60\n"))

    def test_no_retry_for_other_failures(self):
        for log in ("compiler error\n", self.limited.replace("429", "403"),
                    self.limited.replace("repo.maven.apache.org", "example.org"),
                    self.limited.replace("compileClasspath", "runtimeClasspath"),
                    self.limited + "> Task :go-tools:goAcceptanceGeometryChecks FAILED\n"):
            with self.subTest(log=log):
                self.assertEqual(self.build(log), (17, {"gradle.log": log}, ""))
