// Lumos - tools/cicheck / Every language's format gate is wired into a pull-request workflow.
// Author: dhar.abhishek.email@gmail.com
// Implements: TRS-CICD-001
// ADRs: -
// Threading: any
// Notes: TRS-CICD-001 names "format" as the first of six things every pull
// request runs. Until 2026-11-30 that was gofmt alone; Java, Swift and
// TypeScript style was held by lint rules, which the owner did not accept as a
// format check on his review of the gates. Each language now has a real
// formatter run in check mode. A format step deleted or moved out of a
// pull-request workflow would leave a green pipeline that checks nothing, so
// this test pins each one to the workflow that runs it and to the exact
// command, and refuses a step that is allowed to fail.
package cicheck

import (
	"encoding/json"
	"os"
	"path/filepath"
	"regexp"
	"strings"
	"testing"
)

// formatGate is one language's formatter, run in check mode by a workflow.
type formatGate struct {
	language string
	workflow string // file under .github/workflows
	command  string // must appear verbatim in that workflow
}

// formatGates lists every language with source in this repository.
var formatGates = []formatGate{
	{"go", "conformance.yml", `gofmt -l .`},
	{"typescript", "pipeline.yml", `npm run format:check`},
	{"java", "pipeline.yml", `:protocol-java:spotlessCheck :protocol-conformance:spotlessCheck :app:spotlessCheck`},
	{"swift", "pipeline.yml", `xargs -0 swift-format lint --strict --configuration .swift-format`},
}

func TestEveryLanguageHasAFormatGate(t *testing.T) {
	root := repoRoot(t)
	for _, g := range formatGates {
		raw, err := os.ReadFile(filepath.Join(root, ".github", "workflows", g.workflow))
		if err != nil {
			t.Fatalf("%s: read %s: %v", g.language, g.workflow, err)
		}
		body := string(raw)
		idx := strings.Index(body, g.command)
		if idx < 0 {
			t.Errorf("%s: %s no longer runs %q; the format gate is gone", g.language, g.workflow, g.command)
			continue
		}
		// The step that runs the command must not be allowed to fail. Look back
		// from the command to the start of its step.
		stepStart := strings.LastIndex(body[:idx], "\n      - ")
		step := body[stepStart:idx]
		if regexp.MustCompile(`continue-on-error:\s*true`).MatchString(step) {
			t.Errorf("%s: the format step in %s is allowed to fail", g.language, g.workflow)
		}
	}
}

// TestThePrettierScriptChecksAndNeverWrites pins what `npm run format:check`
// means. A script quietly changed to `prettier --write` would pass on any input.
func TestThePrettierScriptChecksAndNeverWrites(t *testing.T) {
	raw, err := os.ReadFile(filepath.Join(repoRoot(t), "admin-console", "package.json"))
	if err != nil {
		t.Fatalf("read package.json: %v", err)
	}
	var pkg struct {
		Scripts map[string]string `json:"scripts"`
	}
	if err := json.Unmarshal(raw, &pkg); err != nil {
		t.Fatalf("parse package.json: %v", err)
	}
	if got := pkg.Scripts["format:check"]; got != "prettier --check ." {
		t.Errorf(`format:check = %q, want "prettier --check ."`, got)
	}
}

// TestEveryJavaModuleIsFormattedByPalantir pins the Java formatter to every
// Java module and keeps generated code out of it. A module that dropped the
// Spotless block would pass spotlessCheck by having nothing to check.
func TestEveryJavaModuleIsFormattedByPalantir(t *testing.T) {
	root := repoRoot(t)
	for _, module := range []string{"protocol-java", "protocol-conformance", "app"} {
		raw, err := os.ReadFile(filepath.Join(root, "android-app", module, "build.gradle.kts"))
		if err != nil {
			t.Fatalf("read %s build file: %v", module, err)
		}
		body := string(raw)
		for _, want := range []string{
			`alias(libs.plugins.spotless)`,
			`target("src/**/*.java")`,
			`palantirJavaFormat(libs.versions.palantirJavaFormat.get())`,
		} {
			if !strings.Contains(body, want) {
				t.Errorf("%s: build file does not contain %s", module, want)
			}
		}
		if strings.Contains(body, "protocol/gen") && strings.Contains(body, "spotless {") &&
			strings.Contains(body[strings.Index(body, "spotless {"):], "protocol/gen") {
			t.Errorf("%s: the Spotless target reaches generated code under protocol/gen", module)
		}
	}
}

// TestSwiftFormatChecksLayoutOnlyFromAPinnedToolchain pins the two things that
// make the Swift gate mean what it says. Every rewriting rule stays off, so
// the gate checks layout and never asks for a code change SwiftLint has not
// asked for; and the toolchain it comes from is checksum-verified, so the
// formatter cannot drift under the code.
func TestSwiftFormatChecksLayoutOnlyFromAPinnedToolchain(t *testing.T) {
	root := repoRoot(t)
	raw, err := os.ReadFile(filepath.Join(root, ".swift-format"))
	if err != nil {
		t.Fatalf("read .swift-format: %v", err)
	}
	var cfg struct {
		Indentation struct {
			Spaces int `json:"spaces"`
		} `json:"indentation"`
		LineLength int             `json:"lineLength"`
		Rules      map[string]bool `json:"rules"`
	}
	if err := json.Unmarshal(raw, &cfg); err != nil {
		t.Fatalf("parse .swift-format: %v", err)
	}
	if cfg.Indentation.Spaces != 4 {
		t.Errorf("indentation = %d spaces, want 4", cfg.Indentation.Spaces)
	}
	if cfg.LineLength != 130 {
		t.Errorf("lineLength = %d, want 130 (SwiftLint's line_length)", cfg.LineLength)
	}
	if len(cfg.Rules) == 0 {
		t.Error(".swift-format lists no rules; swift-format would apply its defaults")
	}
	for rule, on := range cfg.Rules {
		if on {
			t.Errorf("swift-format rule %s is on; the format gate checks layout only", rule)
		}
	}

	wf, err := os.ReadFile(filepath.Join(root, ".github", "workflows", "pipeline.yml"))
	if err != nil {
		t.Fatalf("read pipeline.yml: %v", err)
	}
	if !regexp.MustCompile(`SWIFT_TARBALL_SHA256: [0-9a-f]{64}\n`).Match(wf) {
		t.Error("pipeline.yml does not pin the Swift toolchain tarball by SHA-256")
	}
	if !strings.Contains(string(wf), `| sha256sum -c -`) {
		t.Error("pipeline.yml does not verify the Swift toolchain tarball before using it")
	}
}
