// Lumos - tools/lumoslint / SRS-NFR-SEC-013: no logs and no crash reporter in the apps.
// Author: dhar.abhishek.email@gmail.com
// Implements: SRS-NFR-SEC-013, TRS-OBS-002
// ADRs: -
// Threading: any
// Notes: The apps keep sensitive data out of logs and crash payloads the
// simplest way there is: they have neither. No shipped app code logs (Android
// Log, System.out/err, printStackTrace; Swift print, debugPrint, NSLog,
// os_log, Logger), and no build file pulls in a crash or analytics SDK. Any
// future logging is an ADR and a redaction layer first (TRS-OBS-002), then an
// exemption here, never a quiet edit. Tests and tools are exempt.
package main

import (
	"bufio"
	"os"
	"path/filepath"
	"regexp"
	"strconv"
	"strings"
)

var (
	appLogging = map[string]*regexp.Regexp{
		".java":  regexp.MustCompile(`\b(Log\.(v|d|i|w|e|wtf)|System\.(out|err)\.print(ln|f)?|printStackTrace)\(`),
		".swift": regexp.MustCompile(`(^|[^\w.])(print|debugPrint|NSLog|os_log|dump)\(|\bLogger\(`),
	}
	crashSDK = regexp.MustCompile(`(?i)crashlytics|firebase|sentry|bugsnag|instabug|appcenter|datadog|newrelic|` +
		`embrace|raygun|rollbar|countly|mixpanel|amplitude|segment`)
	buildFiles = []string{
		"android-app/app/build.gradle.kts", "gradle/libs.versions.toml", "Package.swift", "ios-app/app/project.yml",
	}
)

// isAppCode reports whether a repository-relative path is shipped app code on either phone.
func isAppCode(rel string) bool {
	rel = filepath.ToSlash(rel)
	return isShippedSource(rel) && (strings.HasPrefix(rel, "android-app/app/src/main/") ||
		strings.HasPrefix(rel, "android-app/protocol-java/src/main/") ||
		strings.HasPrefix(rel, "ios-app/shell/Sources/") || strings.HasPrefix(rel, "ios-app/app/") ||
		strings.HasPrefix(rel, "ios-app/protocol-conformance/Sources/"))
}

// CheckNoAppLogging reports any logging call in shipped app code.
func CheckNoAppLogging(root, path string) []Finding {
	rel, err := filepath.Rel(root, path)
	if err != nil || !isAppCode(rel) {
		return nil
	}
	pattern := appLogging[strings.ToLower(filepath.Ext(path))]
	if pattern == nil {
		return nil
	}
	f, err := os.Open(path)
	if err != nil {
		return []Finding{{Rule: "no-logging", Path: rel, Detail: "unreadable: " + err.Error()}}
	}
	defer func() { _ = f.Close() }() // read-only: nothing to lose on close
	var out []Finding
	sc := bufio.NewScanner(f)
	sc.Buffer(make([]byte, 0, 64*1024), 1<<20)
	line := 0
	for sc.Scan() {
		line++
		text := strings.TrimSpace(sc.Text())
		if strings.HasPrefix(text, "//") || strings.HasPrefix(text, "*") || strings.HasPrefix(text, "/*") {
			continue
		}
		if pattern.MatchString(text) {
			out = append(out, Finding{Rule: "no-logging", Path: rel,
				Detail: "line " + strconv.Itoa(line) + ": SRS-NFR-SEC-013: the apps do not log; an ADR and a redaction layer come first"})
		}
	}
	return out
}

// CheckNoCrashReporter reports a crash or analytics SDK in a build file.
func CheckNoCrashReporter(root string) []Finding {
	var out []Finding
	for _, rel := range buildFiles {
		body, err := os.ReadFile(filepath.Join(root, filepath.FromSlash(rel)))
		if err != nil {
			continue // a build file that does not exist pulls in nothing
		}
		for n, line := range strings.Split(string(body), "\n") {
			t := strings.TrimSpace(line)
			if strings.HasPrefix(t, "//") || strings.HasPrefix(t, "#") {
				continue
			}
			if m := crashSDK.FindString(t); m != "" {
				out = append(out, Finding{Rule: "no-crash-reporter", Path: rel,
					Detail: "line " + strconv.Itoa(n+1) + ": SRS-NFR-SEC-013: \"" + m + "\" would send crash or usage payloads off the phone"})
			}
		}
	}
	return out
}
