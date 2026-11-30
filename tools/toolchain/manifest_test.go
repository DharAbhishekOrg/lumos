// Lumos - tools/toolchain / Tests that the pinned toolchain manifest is honest.
// Author: dhar.abhishek.email@gmail.com
// Implements: TRS-REP-003, TRS-REP-006
// ADRs: -
// Threading: any
// Notes: The version-agreement tests execute the real binaries. A manifest that
// merely parses proves nothing; a pin that disagrees with the installed
// toolchain is worse than no pin, because it looks like evidence.
package toolchain

import (
	"encoding/json"
	"os"
	"os/exec"
	"path/filepath"
	"strconv"
	"strings"
	"testing"
)

func manifestPath(t *testing.T) string {
	t.Helper()
	abs, err := filepath.Abs(filepath.Join("..", "..", filepath.FromSlash(ManifestPath)))
	if err != nil {
		t.Fatalf("resolve manifest path: %v", err)
	}
	return abs
}

func load(t *testing.T) *Manifest {
	t.Helper()
	m, err := Load(manifestPath(t))
	if err != nil {
		t.Fatalf("Load: %v", err)
	}
	return m
}

func TestManifestParsesAndDeclaresProvenance(t *testing.T) {
	m := load(t)
	if m.SchemaVersion != 1 {
		t.Errorf("schema_version = %d, want 1", m.SchemaVersion)
	}
	if m.WorkPackage != "WP-01" || m.Slice != "S0" {
		t.Errorf("provenance = %s/%s, want WP-01/S0", m.WorkPackage, m.Slice)
	}
	if len(m.Implements) == 0 {
		t.Error("manifest must declare the requirement IDs it implements")
	}
}

// TestPinnedToolchainsAreConcrete enforces that every toolchain either carries a
// concrete version or explicitly declares where it runs instead. Silence is the
// failure mode this guards against.
func TestPinnedToolchainsAreConcrete(t *testing.T) {
	m := load(t)
	for _, name := range []string{"go", "jdk", "node", "swift"} {
		tc, ok := m.Toolchains[name]
		if !ok {
			t.Errorf("toolchain %q missing from manifest", name)
			continue
		}
		if tc.Version != nil {
			if strings.TrimSpace(*tc.Version) == "" {
				t.Errorf("toolchain %q has an empty version pin", name)
			}
			if strings.TrimSpace(tc.Verified) == "" {
				t.Errorf("toolchain %q is pinned but records no verification output", name)
			}
			continue
		}
		if tc.Status == "" || tc.ExecutionSurface == "" {
			t.Errorf("toolchain %q has no version and must declare status + execution_surface, got status=%q surface=%q",
				name, tc.Status, tc.ExecutionSurface)
		}
	}
}

// TestSwiftIsHonestlyUnavailable pins the WP-01 known trap: the Swift runner
// cannot execute on this host and must not be reported as if it could.
func TestSwiftIsHonestlyUnavailable(t *testing.T) {
	m := load(t)
	swift := m.Toolchains["swift"]
	if swift.Version != nil {
		t.Fatal("swift claims a local version; it is not installable on the Windows authoring host")
	}
	if swift.ExecutionSurface != "github-actions:macos-latest" {
		t.Errorf("swift execution_surface = %q, want github-actions:macos-latest", swift.ExecutionSurface)
	}
}

// TestPythonIsScopedToAuthoringHost keeps the spec-reading helper out of the
// project's dependency surface.
func TestPythonIsScopedToAuthoringHost(t *testing.T) {
	m := load(t)
	py, ok := m.Supporting["python"]
	if !ok {
		t.Fatal("supporting.python missing")
	}
	if py.Scope != "authoring_host_only" {
		t.Errorf("python scope = %q, want authoring_host_only", py.Scope)
	}
}

// runVersion executes bin with args and returns trimmed combined output.
func runVersion(t *testing.T, bin string, args ...string) (string, bool) {
	t.Helper()
	if _, err := exec.LookPath(bin); err != nil {
		return "", false
	}
	out, err := exec.Command(bin, args...).CombinedOutput()
	if err != nil {
		t.Fatalf("%s %v: %v", bin, args, err)
	}
	return strings.TrimSpace(string(out)), true
}

func TestGoVersionMatchesPin(t *testing.T) {
	m := load(t)
	pin := m.Toolchains["go"].Version
	if pin == nil {
		t.Fatal("go must be pinned")
	}
	out, ok := runVersion(t, "go", "version")
	if !ok {
		t.Skip("go not on PATH")
	}
	if !strings.Contains(out, "go"+*pin+" ") {
		t.Errorf("installed %q does not match pinned go %s", out, *pin)
	}
}

// TestNodeMeetsTheMinimum checks this machine's Node against the floor a
// developer machine needs, not against the exact version the authoring host
// happened to run. The exact check failed on the owner's fresh laptop
// (TRS-REP-006 run, Node 26.13.0) although nothing in the repository depends
// on Node 22 specifically. Skipped on CI, where each job provisions its own
// Node from the workflow, so the runner's ambient Node proves nothing.
func TestNodeMeetsTheMinimum(t *testing.T) {
	m := load(t)
	floor := m.Toolchains["node"].MinimumMajor
	if floor == 0 {
		t.Fatal("node must declare minimum_major")
	}
	if os.Getenv("CI") != "" {
		t.Skip("CI provisions Node per job from the workflow's node-version")
	}
	out, ok := runVersion(t, "node", "--version")
	if !ok {
		t.Skip("node not on PATH")
	}
	major, err := strconv.Atoi(strings.SplitN(strings.TrimPrefix(out, "v"), ".", 2)[0])
	if err != nil {
		t.Fatalf("cannot read the major version from %q: %v", out, err)
	}
	if major < floor {
		t.Errorf("installed node %s is below the minimum major %d", out, floor)
	}
}

// TestNodeMinimumMatchesTheAdminConsole keeps the two records of the floor
// equal: the manifest's minimum_major and engines.node in the package that
// actually runs on Node.
func TestNodeMinimumMatchesTheAdminConsole(t *testing.T) {
	m := load(t)
	raw, err := os.ReadFile(filepath.Join("..", "..", "admin-console", "package.json"))
	if err != nil {
		t.Fatalf("read admin-console/package.json: %v", err)
	}
	var pkg struct {
		Engines struct {
			Node string `json:"node"`
		} `json:"engines"`
	}
	if err := json.Unmarshal(raw, &pkg); err != nil {
		t.Fatalf("parse admin-console/package.json: %v", err)
	}
	want := ">=" + strconv.Itoa(m.Toolchains["node"].MinimumMajor)
	if pkg.Engines.Node != want {
		t.Errorf("admin-console engines.node = %q, manifest minimum_major says %q", pkg.Engines.Node, want)
	}
}

// TestPinnedInstallCommandsInstallThePin stops an install command from naming
// a different version than the pin it installs. An unpinned winget install of
// Go would fetch the newest minor, which then fails TestGoVersionMatchesPin.
func TestPinnedInstallCommandsInstallThePin(t *testing.T) {
	m := load(t)
	for name, tc := range m.Toolchains {
		idx := strings.Index(tc.Install, "--version ")
		if idx < 0 {
			continue
		}
		got := strings.Fields(tc.Install[idx+len("--version "):])[0]
		if tc.Version == nil || got != *tc.Version {
			t.Errorf("%s install command pins %q, manifest version is %v", name, got, tc.Version)
		}
	}
	if !strings.Contains(m.Toolchains["go"].Install, "--version ") {
		t.Error("the Go install command must pin the version")
	}
}
