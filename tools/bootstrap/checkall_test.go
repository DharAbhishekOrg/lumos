// Lumos - tools/bootstrap / check-all runs one list, on every host, covering what the README promises.
// Author: dhar.abhishek.email@gmail.com
// Implements: TRS-REP-006, TRS-CICD-001
// ADRs: -
// Threading: test-only
// Notes: check-all.ps1 and check-all.sh exist so a developer machine is
// verified by one command instead of a dozen typed ones (owner's request
// after the 2026-11-30 laptop run). Their value is that they agree with each
// other and with CI, so these tests pin both to the shared steps file, pin
// the steps file to the checks CI runs, and run the POSIX runner for real on
// a scratch list to prove it keeps going past a failure and reports it.
package bootstrap

import (
	"os"
	"os/exec"
	"path/filepath"
	"runtime"
	"strings"
	"testing"
)

type checkStep struct{ hosts, name, dir, cmd string }

func readSteps(t *testing.T) []checkStep {
	t.Helper()
	var out []checkStep
	for i, line := range strings.Split(read(t, "tools", "bootstrap", "check-all.steps"), "\n") {
		line = strings.TrimSpace(line)
		if line == "" || strings.HasPrefix(line, "#") {
			continue
		}
		f := strings.SplitN(line, "|", 4)
		if len(f) != 4 {
			t.Fatalf("check-all.steps line %d has %d fields, want 4: %q", i+1, len(f), line)
		}
		out = append(out, checkStep{
			strings.TrimSpace(f[0]), strings.TrimSpace(f[1]), strings.TrimSpace(f[2]), strings.TrimSpace(f[3]),
		})
	}
	return out
}

func TestBothRunnersReadTheOneStepsFile(t *testing.T) {
	for _, name := range []string{"check-all.ps1", "check-all.sh"} {
		body := read(t, "tools", "bootstrap", name)
		if !strings.Contains(body, "check-all.steps") {
			t.Errorf("%s does not read check-all.steps; the two runners could drift apart", name)
		}
		for _, env := range []string{"LUMOS_CHECK_STEPS", "LUMOS_CHECK_OUT"} {
			if !strings.Contains(body, env) {
				t.Errorf("%s ignores %s, which these tests rely on", name, env)
			}
		}
	}
}

func TestEveryStepIsWellFormed(t *testing.T) {
	steps := readSteps(t)
	if len(steps) == 0 {
		t.Fatal("check-all.steps lists no steps")
	}
	seen := map[string]bool{}
	for _, s := range steps {
		switch s.hosts {
		case "all", "windows", "unix", "macos":
		default:
			t.Errorf("step %q: unknown hosts %q", s.name, s.hosts)
		}
		if seen[s.name] {
			t.Errorf("step name %q appears twice; the summary would be ambiguous", s.name)
		}
		seen[s.name] = true
		if _, err := os.Stat(filepath.Join("..", "..", s.dir)); err != nil {
			t.Errorf("step %q runs in %q, which does not exist", s.name, s.dir)
		}
		if strings.Contains(s.cmd, "gradlew") && !strings.Contains(s.cmd, "{gradlew}") {
			t.Errorf("step %q names a gradle wrapper directly; use {gradlew} so Windows gets gradlew.bat", s.name)
		}
	}
}

// TestTheStepsCoverWhatCIAndTheReadmeCheck is the point of the file: a
// machine that passes check-all has passed every check CI runs that a
// developer host can run, format included.
func TestTheStepsCoverWhatCIAndTheReadmeCheck(t *testing.T) {
	var all strings.Builder
	for _, s := range readSteps(t) {
		all.WriteString(s.cmd + "\n")
	}
	joined := all.String()
	for _, want := range []string{
		"{bootstrap}",
		"go test ./...",
		":protocol-conformance:test",
		":app:assembleDevDebug",
		":app:testDevDebugUnitTest",
		":app:lintDevDebug",
		":app:checkstyleApp",
		":app:spotbugsApp",
		":protocol-java:spotlessCheck",
		":protocol-conformance:spotlessCheck",
		":app:spotlessCheck",
		"npm ci",
		"npm run lint",
		"npm run typecheck",
		"npm run format:check",
		"npm test",
		"swift test",
	} {
		if !strings.Contains(joined, want) {
			t.Errorf("check-all.steps never runs %q", want)
		}
	}
	readme := read(t, "README.md")
	if !strings.Contains(readme, "check-all.ps1") || !strings.Contains(readme, "check-all.sh") {
		t.Error("README.md does not tell a developer about check-all")
	}
}

// TestThePosixRunnerKeepsGoingAndReportsFailures runs check-all.sh on a
// scratch list: a failing step must not stop the next one, must be named in
// the summary, and must make the run exit non-zero.
func TestThePosixRunnerKeepsGoingAndReportsFailures(t *testing.T) {
	if runtime.GOOS == "windows" {
		t.Skip("the POSIX runner; check-all.ps1 is exercised on the owner's laptop")
	}
	if _, err := exec.LookPath("bash"); err != nil {
		t.Skip("bash not on PATH")
	}
	scratch := filepath.Join(t.TempDir(), "steps")
	list := "all | first fails | . | echo boom; exit 3\n" +
		"all | second runs | . | echo {gradlew}\n" +
		"windows | not here | . | exit 9\n"
	if err := os.WriteFile(scratch, []byte(list), 0o600); err != nil {
		t.Fatalf("write scratch steps: %v", err)
	}
	cmd := exec.Command("bash", filepath.Join("..", "..", "tools", "bootstrap", "check-all.sh"))
	cmd.Env = append(os.Environ(), "LUMOS_CHECK_STEPS="+scratch, "LUMOS_CHECK_OUT="+t.TempDir())
	out, err := cmd.CombinedOutput()
	text := string(out)
	if err == nil {
		t.Fatalf("a failing step must make check-all exit non-zero; output:\n%s", text)
	}
	for _, want := range []string{"FAIL  first fails", "PASS  second runs", "1 OF 2 STEPS FAILED", "boom"} {
		if !strings.Contains(text, want) {
			t.Errorf("output lacks %q:\n%s", want, text)
		}
	}
	if strings.Contains(text, "not here") {
		t.Error("a windows-only step ran on a POSIX host")
	}
}
