// Lumos - tools/lumoslint / SRS-NBY-008: no hardware or protocol plumbing in any production UI text.
// Author: dhar.abhishek.email@gmail.com
// Implements: SRS-NBY-008, SRS-NBY-014, SRS-MSH-012
// ADRs: ADR-002
// Threading: any
// Notes: The UI inspection SRS-NBY-008 asks for, run on every pull request
// over every string a person can read on either phone:
//   - Android: every <string> and <item> in res/values*/ of the app;
//   - iPhone: every string literal with a space in it (a phrase, not a key or
//     an identifier) in the app's views, and in the two shell files that
//     hold user copy (ProfileEditor, DeliveryTicks).
//
// The banned words are the requirement's own: hardware MAC addresses, raw
// UUIDs, cryptographic IDs, MTU values and mesh terminology, plus the radio
// nouns around them. SRS-MSH-012 (WP-06) adds the network's own plumbing:
// relays and relay lists, servers, uploads, ACKs, hops and hop counts, TTLs,
// IRC and IP addresses. The copy says what happens ("Messages still get
// through"), never how. "Bluetooth" stays legal: it is the name people know.
// The app also never formats an identifier into text; a hex run of 12 or
// more characters in copy fails too. And the Nearby screens never show an
// indefinite spinner (SRS-NBY-014): every state there is a sentence.
package main

import (
	"os"
	"path/filepath"
	"regexp"
	"strings"
)

var (
	plumbingWords = regexp.MustCompile(`(?i)\b(MAC address|MAC|UUID|MTU|mesh|GATT|RSSI|dBm|EID|packet|hex|nonce|ephemeral|X25519|Ed25519|fingerprint hash|relays?|servers?|upload(s|ed|ing)?|ACK|hops?|TTL|IRC|IP address)\b`)
	hexRun        = regexp.MustCompile(`\b[0-9A-Fa-f]{12,}\b`)
	androidText   = regexp.MustCompile(`(?s)<(string|item)\b[^>]*>(.*?)</(string|item)>`)
	swiftLiteral  = regexp.MustCompile(`"((?:[^"\\\n]|\\.)*)"`)
	uiCopyShell   = map[string]bool{"ProfileEditor.swift": true, "DeliveryTicks.swift": true}
)

// isUICopyFile reports whether a repository-relative path holds text a person reads.
func isUICopyFile(rel string) bool {
	rel = filepath.ToSlash(rel)
	switch {
	case strings.HasPrefix(rel, "android-app/app/src/main/res/values") && strings.HasSuffix(rel, ".xml"):
		return true
	case strings.HasPrefix(rel, "ios-app/app/Lumos/") && strings.HasSuffix(rel, ".swift"):
		return true
	case strings.HasPrefix(rel, "ios-app/shell/Sources/LumosAppShell/") && uiCopyShell[filepath.Base(rel)]:
		return true
	}
	return false
}

// uiTexts returns the user-readable texts of one file.
func uiTexts(rel string, body string) []string {
	var out []string
	if strings.HasSuffix(rel, ".xml") {
		for _, m := range androidText.FindAllStringSubmatch(body, -1) {
			out = append(out, m[2])
		}
		return out
	}
	for _, line := range strings.Split(body, "\n") {
		t := strings.TrimSpace(line)
		if strings.HasPrefix(t, "//") {
			continue
		}
		for _, m := range swiftLiteral.FindAllStringSubmatch(line, -1) {
			if strings.Contains(m[1], " ") {
				out = append(out, m[1])
			}
		}
	}
	return out
}

// CheckUICopy reports plumbing vocabulary or identifier-like hex in UI text.
func CheckUICopy(root, path string) []Finding {
	rel, err := filepath.Rel(root, path)
	if err != nil || !isUICopyFile(rel) {
		return nil
	}
	body, err := os.ReadFile(path)
	if err != nil {
		return []Finding{{Rule: "ui-copy", Path: rel, Detail: "unreadable: " + err.Error()}}
	}
	var out []Finding
	for _, text := range uiTexts(rel, string(body)) {
		if w := plumbingWords.FindString(text); w != "" {
			out = append(out, Finding{Rule: "ui-copy", Path: rel,
				Detail: "SRS-NBY-008: \"" + w + "\" is plumbing, not something a person should read: " + text})
		}
		if h := hexRun.FindString(text); h != "" {
			out = append(out, Finding{Rule: "ui-copy", Path: rel,
				Detail: "SRS-NBY-008: an identifier-like value in UI text: " + h})
		}
	}
	return out
}

var (
	spinner      = regexp.MustCompile(`\b(ProgressView|ProgressBar|CircularProgressIndicator|LinearProgressIndicator)\b`)
	nearbyScreen = map[string]bool{
		"android-app/app/src/main/res/layout/panel_nearby.xml":     true,
		"android-app/app/src/main/res/layout/item_nearby_card.xml": true,
		"ios-app/app/Lumos/NearbyTab.swift":                        true,
	}
)

// CheckNoNearbySpinner reports an indefinite spinner on a Nearby screen.
func CheckNoNearbySpinner(root, path string) []Finding {
	rel, err := filepath.Rel(root, path)
	if err != nil || !nearbyScreen[filepath.ToSlash(rel)] {
		return nil
	}
	body, err := os.ReadFile(path)
	if err != nil {
		return []Finding{{Rule: "nearby-spinner", Path: rel, Detail: "unreadable: " + err.Error()}}
	}
	if m := spinner.FindString(string(body)); m != "" {
		return []Finding{{Rule: "nearby-spinner", Path: rel,
			Detail: "SRS-NBY-014: " + m + " on a Nearby screen; every state there is a sentence, never a spinner"}}
	}
	return nil
}
