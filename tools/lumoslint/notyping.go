// Lumos - tools/lumoslint / CR-012: no app builds or handles a typing indicator.
// Author: dhar.abhishek.email@gmail.com
// Implements: SRS-RMT-012
// ADRs: -
// Threading: any
// Notes: CR-012 (accepted 2026-11-29) leaves typing and presence indicators
// out of v1: nothing about typing is ever sent. The relay refuses the TYPING
// class (TestTypingIsRefusedSoNothingIsRetained); this rule keeps the apps
// from naming it, so adding typing takes a new CR rather than a quiet edit.
// The generated constants still define the class: they are not app code.
package main

import (
	"bufio"
	"os"
	"path/filepath"
	"regexp"
	"strconv"
	"strings"
)

var typingUse = map[string]*regexp.Regexp{
	".java":  regexp.MustCompile(`\bMessageClass\.TYPING\b`),
	".swift": regexp.MustCompile(`\bMessageClass\.typing\b|(^|[^\w])\.typing\b`),
}

// isAppSource reports whether a repository-relative path is shipped app code.
func isAppSource(rel string) bool {
	rel = filepath.ToSlash(rel)
	return isShippedSource(rel) && (strings.HasPrefix(rel, "android-app/app/src/main/") ||
		strings.HasPrefix(rel, "ios-app/shell/Sources/") || strings.HasPrefix(rel, "ios-app/app/"))
}

// CheckNoTypingIndicator reports any use of the TYPING class in app code.
func CheckNoTypingIndicator(root, path string) []Finding {
	rel, err := filepath.Rel(root, path)
	if err != nil || !isAppSource(rel) {
		return nil
	}
	pattern := typingUse[strings.ToLower(filepath.Ext(path))]
	if pattern == nil {
		return nil
	}
	f, err := os.Open(path)
	if err != nil {
		return []Finding{{Rule: "no-typing", Path: rel, Detail: "unreadable: " + err.Error()}}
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
			out = append(out, Finding{Rule: "no-typing", Path: rel,
				Detail: "line " + strconv.Itoa(line) + ": CR-012: v1 has no typing indicator; adding one needs a new CR"})
		}
	}
	return out
}
