// Lumos - tools/constantsgen / Generates every message class's route, mesh and queue rule (CR-013).
// Author: dhar.abhishek.email@gmail.com
// Implements: TRS-TRN-001, TRS-TRN-011, SRS-TRN-004, SRS-TRN-009, SRS-MSH-005, TRS-CONST-001, TRS-CODE-005
// ADRs: ADR-004, ADR-017
// Threading: any
// Notes: TRS 11.1 states the routing policy in prose; CR-013 froze it per
// class in the register. Three hand-written copies would drift, so the
// table is generated beside the class limits in Go, Java and Swift. A class
// with no rule, an unknown value or a contradictory rule (a control frame
// that may be meshed or queued, a queue kind that does not fit the route) is
// a generation failure, never a default.
package main

import (
	"fmt"
	"strings"
)

// Route-table outputs, relative to the repository root.
const (
	ClassRoutesGoOutPath    = "protocol/gen/go/lumosconstants/class_routes.go"
	ClassRoutesJavaOutPath  = "protocol/gen/java/com/lumos/protocol/MessageClassRoutes.java"
	ClassRoutesSwiftOutPath = "protocol/gen/swift/MessageClassRoutes.swift"
)

// The closed value sets of CR-013.
var (
	routeKinds = []string{"control", "local", "relay"}
	queueKinds = []string{"none", "outbox", "local_outbox"}
)

func oneOf(v string, set []string) bool {
	for _, s := range set {
		if v == s {
			return true
		}
	}
	return false
}

// ValidateClassRoutes fails generation unless every message class carries a
// consistent CR-013 rule.
func ValidateClassRoutes(m *Model) error {
	for _, c := range m.MessageClass {
		if !oneOf(c.Route, routeKinds) {
			return fmt.Errorf("class %s: route %q is not one of %v (CR-013)", c.Name, c.Route, routeKinds)
		}
		if !oneOf(c.Queue, queueKinds) {
			return fmt.Errorf("class %s: queue %q is not one of %v (CR-013)", c.Name, c.Queue, queueKinds)
		}
		switch {
		case c.Route == "control" && (c.Mesh || c.Queue != "none"):
			return fmt.Errorf("class %s: a control frame lives on one link; it cannot be meshed or queued", c.Name)
		case c.Queue == "outbox" && c.Route != "relay":
			return fmt.Errorf("class %s: the any-path outbox is only for relay-eligible classes", c.Name)
		case c.Queue == "local_outbox" && c.Route != "local":
			return fmt.Errorf("class %s: the local outbox is only for local classes", c.Name)
		}
	}
	return nil
}

// EmitClassRouteFiles produces the three generated route tables.
func EmitClassRouteFiles(m *Model) ([]File, error) {
	goSrc, err := gofmtSource(ClassRoutesGoOutPath, emitClassRoutesGo(m))
	if err != nil {
		return nil, err
	}
	return []File{
		{ClassRoutesGoOutPath, goSrc},
		{ClassRoutesJavaOutPath, []byte(emitClassRoutesJava(m))},
		{ClassRoutesSwiftOutPath, []byte(emitClassRoutesSwift(m))},
	}, nil
}

const routeDoc = "route is control (this link only, never forwarded), local (nearby paths only) or relay\n" +
	"(may also use the internet relay); mesh says whether a mesh relay may carry it (ADR-017);\n" +
	"queue is what happens with no path: outbox (persisted, any eligible path later),\n" +
	"local_outbox (persisted, nearby paths only) or none (dropped)."

func commentBlock(prefix, text string) string {
	var b strings.Builder
	for _, line := range strings.Split(text, "\n") {
		b.WriteString(prefix + " " + line + "\n")
	}
	return b.String()
}

func emitClassRoutesGo(m *Model) string {
	var b strings.Builder
	b.WriteString(header("//", "protocol/gen/go/lumosconstants", "Generated per-class route, mesh and queue rules."))
	b.WriteString(provenance(m, "//"))
	b.WriteString("\npackage lumosconstants\n\n")
	b.WriteString("// Route is where a class may travel (CR-013).\ntype Route string\n\n")
	b.WriteString("// Routes.\nconst (\n")
	for _, r := range routeKinds {
		fmt.Fprintf(&b, "\tRoute%s Route = %q\n", upperCamel(strings.ToUpper(r)), r)
	}
	b.WriteString(")\n\n")
	b.WriteString("// Queue is what happens to a class's frame when no path exists (CR-013).\ntype Queue string\n\n")
	b.WriteString("// Queues.\nconst (\n")
	for _, q := range queueKinds {
		fmt.Fprintf(&b, "\tQueue%s Queue = %q\n", upperCamel(strings.ToUpper(q)), q)
	}
	b.WriteString(")\n\n")
	b.WriteString("// ClassRoute is one message class's routing rule.\n")
	b.WriteString(commentBlock("//", routeDoc))
	b.WriteString("type ClassRoute struct {\n\tRoute Route\n\tMesh  bool\n\tQueue Queue\n}\n\n")
	b.WriteString("var messageClassRoutes = map[MessageClass]ClassRoute{\n")
	for _, c := range m.MessageClass {
		fmt.Fprintf(&b, "\tMessageClass%s: {Route%s, %v, Queue%s},\n", upperCamel(c.Name), upperCamel(strings.ToUpper(c.Route)), c.Mesh, upperCamel(strings.ToUpper(c.Queue)))
	}
	b.WriteString("}\n\n")
	b.WriteString("// RouteOf returns a class's routing rule. The second result is false for a\n")
	b.WriteString("// class this protocol version does not define; callers refuse to route it.\n")
	b.WriteString("func RouteOf(mc MessageClass) (ClassRoute, bool) {\n\tr, ok := messageClassRoutes[mc]\n\treturn r, ok\n}\n")
	return b.String()
}

func emitClassRoutesJava(m *Model) string {
	var b strings.Builder
	b.WriteString(javaFileHeader(m, "Generated per-class route, mesh and queue rules."))
	b.WriteString("import java.util.Map;\n\n")
	b.WriteString("/** Every message class's CR-013 routing rule, generated from the constants register. */\n")
	b.WriteString("public final class MessageClassRoutes {\n\n")
	b.WriteString("    private MessageClassRoutes() {\n")
	b.WriteString("        throw new AssertionError(\"no instances\");\n")
	b.WriteString("    }\n\n")
	b.WriteString("    /** Where a class may travel. */\n    public enum Route {\n")
	for i, r := range routeKinds {
		sep := ","
		if i == len(routeKinds)-1 {
			sep = ""
		}
		fmt.Fprintf(&b, "        %s%s\n", strings.ToUpper(r), sep)
	}
	b.WriteString("    }\n\n")
	b.WriteString("    /** What happens to a class's frame when no path exists. */\n    public enum Queue {\n")
	for i, q := range queueKinds {
		sep := ","
		if i == len(queueKinds)-1 {
			sep = ""
		}
		fmt.Fprintf(&b, "        %s%s\n", strings.ToUpper(q), sep)
	}
	b.WriteString("    }\n\n")
	b.WriteString("    /**\n     * One message class's routing rule.\n     *\n")
	b.WriteString(commentBlock("     *", strings.ReplaceAll(routeDoc, "\n", "\n")))
	b.WriteString("     *\n     * @param route where it may travel\n     * @param mesh whether a mesh relay may carry it\n")
	b.WriteString("     * @param queue what happens with no path\n     */\n")
	b.WriteString("    public record Rule(Route route, boolean mesh, Queue queue) {}\n\n")
	b.WriteString("    /** The rule for every class this protocol version defines. */\n")
	b.WriteString("    public static final Map<MessageClass, Rule> RULES = Map.ofEntries(\n")
	for i, c := range m.MessageClass {
		sep := ","
		if i == len(m.MessageClass)-1 {
			sep = ""
		}
		fmt.Fprintf(&b, "            Map.entry(MessageClass.%s, new Rule(Route.%s, %v, Queue.%s))%s\n",
			c.Name, strings.ToUpper(c.Route), c.Mesh, strings.ToUpper(c.Queue), sep)
	}
	b.WriteString("    );\n\n")
	b.WriteString("    /**\n     * Returns a class's routing rule.\n     *\n     * @param mc a message class\n")
	b.WriteString("     * @return the rule, or null when this protocol version does not define the class;\n")
	b.WriteString("     *     callers refuse to route it\n     */\n")
	b.WriteString("    public static Rule ruleOf(final MessageClass mc) {\n        return RULES.get(mc);\n    }\n")
	b.WriteString("}\n")
	return b.String()
}

// swiftQueueCase names a queue kind in Swift. "none" becomes dropped: a case
// called none on an enum shadows Optional.none wherever the type is optional.
func swiftQueueCase(q string) string {
	switch q {
	case "none":
		return "dropped"
	case "local_outbox":
		return "localOutbox"
	}
	return q
}

func emitClassRoutesSwift(m *Model) string {
	var b strings.Builder
	b.WriteString(header("///", "protocol/gen/swift", "Generated per-class route, mesh and queue rules."))
	b.WriteString(provenance(m, "///"))
	b.WriteString("\n/// Every message class's CR-013 routing rule, generated from the constants register.\n")
	b.WriteString("public enum MessageClassRoutes {\n\n")
	b.WriteString("    /// Where a class may travel.\n    public enum Route: String, Sendable {\n")
	for _, r := range routeKinds {
		fmt.Fprintf(&b, "        case %s\n", r)
	}
	b.WriteString("    }\n\n")
	b.WriteString("    /// What happens to a class's frame when no path exists.\n    public enum Queue: String, Sendable {\n")
	for _, q := range queueKinds {
		fmt.Fprintf(&b, "        case %s = %q\n", swiftQueueCase(q), q)
	}
	b.WriteString("    }\n\n")
	b.WriteString("    /// One message class's routing rule.\n")
	b.WriteString(commentBlock("    ///", routeDoc))
	b.WriteString("    public struct Rule: Sendable, Equatable {\n")
	b.WriteString("        /// Where it may travel.\n        public let route: Route\n")
	b.WriteString("        /// Whether a mesh relay may carry it.\n        public let mesh: Bool\n")
	b.WriteString("        /// What happens with no path.\n        public let queue: Queue\n    }\n\n")
	b.WriteString("    /// The rule for every class this protocol version defines.\n")
	b.WriteString("    public static let rules: [MessageClass: Rule] = [\n")
	for _, c := range m.MessageClass {
		fmt.Fprintf(&b, "        .%s: Rule(route: .%s, mesh: %v, queue: .%s),\n", swiftCase(c.Name), c.Route, c.Mesh, swiftQueueCase(c.Queue))
	}
	b.WriteString("    ]\n")
	b.WriteString("}\n")
	return b.String()
}
