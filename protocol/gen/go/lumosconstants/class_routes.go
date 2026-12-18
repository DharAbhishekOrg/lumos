// Lumos - protocol/gen/go/lumosconstants / Generated per-class route, mesh and queue rules.
// Author: dhar.abhishek.email@gmail.com
// Implements: TRS-CONST-001, TRS-CONST-002, TRS-CONST-005, TRS-REP-002
// ADRs: ADR-002, ADR-004
// Threading: any
// GENERATED - DO NOT EDIT. Generator: tools/constantsgen
// Source register: protocol/constants/lumos_constants.json
// Baseline: TRS v1.1 Sec. 23 / EDP v1.0 Sec. 4 (ADR-004)
// constants_hash: sha256:e293aef55664b9aebf43b37121e2e9d328bf5081fcb644926b319276a4d34c77

package lumosconstants

// Route is where a class may travel (CR-013).
type Route string

// Routes.
const (
	RouteControl Route = "control"
	RouteLocal   Route = "local"
	RouteRelay   Route = "relay"
)

// Queue is what happens to a class's frame when no path exists (CR-013).
type Queue string

// Queues.
const (
	QueueNone        Queue = "none"
	QueueOutbox      Queue = "outbox"
	QueueLocalOutbox Queue = "local_outbox"
)

// ClassRoute is one message class's routing rule.
// route is control (this link only, never forwarded), local (nearby paths only) or relay
// (may also use the internet relay); mesh says whether a mesh relay may carry it (ADR-017);
// queue is what happens with no path: outbox (persisted, any eligible path later),
// local_outbox (persisted, nearby paths only) or none (dropped).
type ClassRoute struct {
	Route Route
	Mesh  bool
	Queue Queue
}

var messageClassRoutes = map[MessageClass]ClassRoute{
	MessageClassHello:            {RouteControl, false, QueueNone},
	MessageClassHelloAck:         {RouteControl, false, QueueNone},
	MessageClassInterestRequest:  {RouteLocal, false, QueueNone},
	MessageClassInterestResponse: {RouteLocal, false, QueueNone},
	MessageClassProfilePreview:   {RouteLocal, false, QueueNone},
	MessageClassProfileFull:      {RouteLocal, false, QueueLocalOutbox},
	MessageClassRelayRoute:       {RouteLocal, false, QueueLocalOutbox},
	MessageClassQRRendezvous:     {RouteControl, false, QueueNone},
	MessageClassTextMessage:      {RouteRelay, true, QueueOutbox},
	MessageClassDeliveryReceipt:  {RouteRelay, true, QueueOutbox},
	MessageClassReadReceipt:      {RouteRelay, true, QueueOutbox},
	MessageClassTyping:           {RouteLocal, false, QueueNone},
	MessageClassObjectMeta:       {RouteLocal, true, QueueLocalOutbox},
	MessageClassObjectChunk:      {RouteLocal, true, QueueLocalOutbox},
	MessageClassObjectAck:        {RouteLocal, true, QueueLocalOutbox},
	MessageClassObjectCancel:     {RouteLocal, true, QueueLocalOutbox},
	MessageClassVoiceMeta:        {RouteLocal, true, QueueLocalOutbox},
	MessageClassMeshRelay:        {RouteControl, false, QueueNone},
	MessageClassStoreForward:     {RouteControl, false, QueueNone},
	MessageClassVenuePackageHint: {RouteLocal, false, QueueNone},
	MessageClassVenueRoomEvent:   {RouteLocal, false, QueueNone},
	MessageClassVoucherToken:     {RouteLocal, false, QueueNone},
	MessageClassHeartbeat:        {RouteControl, false, QueueNone},
	MessageClassError:            {RouteControl, false, QueueNone},
}

// RouteOf returns a class's routing rule. The second result is false for a
// class this protocol version does not define; callers refuse to route it.
func RouteOf(mc MessageClass) (ClassRoute, bool) {
	r, ok := messageClassRoutes[mc]
	return r, ok
}
