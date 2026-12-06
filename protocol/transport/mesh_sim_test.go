// Lumos - protocol/transport / Tests: phones relaying over sealed loopback links, with a dishonest relay.
// Author: dhar.abhishek.email@gmail.com
// Implements: SRS-MSH-001, SRS-MSH-002, SRS-MSH-004, SRS-MSH-006, SRS-MED-017, TRS-TRN-013, TRS-PROTO-012, SRS-SAF-002, TRS-TST-001
// ADRs: ADR-017, ADR-015
// Threading: test-only
// Notes: The three-phone mesh simulation the plan asks for (and a ring of
// four for loops). Each pair of neighbours shares a link key and seals every
// envelope with the real link Sealer/Opener (ADR-015), so the envelope's
// hops left is authenticated hop by hop. Only the two matched ends hold the
// pair secret, so only they recognise the tag; relays see the original's
// header and opaque payload bytes. Each phone remembers what it relayed or
// delivered in its own dedup window. Time is fixed. S6 adds a held store
// per phone: sendHeld hands every neighbour a hold beside the text, linkUp
// lets both sides offer what they hold onto the new link, and a delivered
// hold is answered with the ack over the link it came on.

package transport

import (
	"bytes"
	"crypto/ecdh"
	"testing"

	"github.com/dharabhishekorg/lumos/protocol/gen/go/lumosconstants"
	"github.com/dharabhishekorg/lumos/protocol/link"
	"github.com/dharabhishekorg/lumos/protocol/wire"
)

type simLink struct {
	from, to *simPhone
	sealer   *link.Sealer
	opener   *link.Opener
}

type simPhone struct {
	name      string
	dh        *ecdh.PrivateKey
	matches   map[string][32]byte // peer name -> pair secret
	blocked   map[string]bool     // peer names this phone blocked
	links     map[string]*simLink // neighbour name -> outgoing link
	dedup     *Dedup
	limiter   *MeshLimiter // S5b: this phone's forwarding budget (register defaults)
	load      MeshLoad     // S5b: normal, constrained or paused
	delivered [][]byte
	relayed   int
	limited   int        // S5b: forwards the limiter refused
	held      *HeldStore // S6: envelopes this phone holds for others
	holds     int        // S6: holds admitted to the store
	acked     int        // S6: holds deleted on a recipient's ack
	dishonest bool       // resets hops left to the sender's budget when forwarding
	inflate   bool       // claims one hop more than the sender's budget when forwarding
}

type simAir struct {
	phones map[string]*simPhone
	queue  []simInFlight
	nowSec int64
}

type simInFlight struct {
	via     *simLink
	encoded []byte
}

func newAir() *simAir {
	return &simAir{phones: map[string]*simPhone{}, nowSec: meshNow}
}

func (a *simAir) phone(t *testing.T, name string, seed byte) *simPhone {
	t.Helper()
	k, err := ecdh.X25519().NewPrivateKey(bytesOf(seed, 32))
	if err != nil {
		t.Fatal(err)
	}
	limiter, err := NewMeshLimiter()
	if err != nil {
		t.Fatal(err)
	}
	held, err := NewHeldStore()
	if err != nil {
		t.Fatal(err)
	}
	p := &simPhone{name: name, dh: k, matches: map[string][32]byte{}, blocked: map[string]bool{},
		links: map[string]*simLink{}, dedup: NewDedup(), limiter: limiter, held: held}
	a.phones[name] = p
	return p
}

func (a *simAir) match(t *testing.T, x, y *simPhone) {
	t.Helper()
	s, err := x.dh.ECDH(y.dh.PublicKey())
	if err != nil {
		t.Fatal(err)
	}
	var secret [32]byte
	copy(secret[:], s)
	x.matches[y.name] = secret
	y.matches[x.name] = secret
}

// connect gives two neighbours one link key per direction.
func (a *simAir) connect(x, y *simPhone, seed byte) {
	var kxy, kyx [link.KeyLen]byte
	copy(kxy[:], bytesOf(seed, link.KeyLen))
	copy(kyx[:], bytesOf(seed+1, link.KeyLen))
	// Each side seals with its own direction's key and opens the other's.
	x.links[y.name] = &simLink{from: x, to: y, sealer: link.NewSealer(kxy), opener: link.NewOpener(kyx)}
	y.links[x.name] = &simLink{from: y, to: x, sealer: link.NewSealer(kyx), opener: link.NewOpener(kxy)}
}

func (p *simPhone) tag(t *testing.T, peer string, nowSec int64) [16]byte {
	t.Helper()
	tag, err := MeshTag(p.matches[peer], MeshWindow(nowSec))
	if err != nil {
		t.Fatal(err)
	}
	return tag
}

// mine answers for the current and previous window, as ADR-017 says.
func (p *simPhone) mine(nowSec int64) func([16]byte) (bool, bool) {
	return func(tag [16]byte) (bool, bool) {
		w := MeshWindow(nowSec)
		for peer, secret := range p.matches {
			for _, win := range []uint64{w, w - 1} {
				if mt, err := MeshTag(secret, win); err == nil && mt == tag {
					return true, p.blocked[peer]
				}
			}
		}
		return false, false
	}
}

// pairSecretFor is the pair secret behind a tag of the current or previous window, for the ack.
func (p *simPhone) pairSecretFor(nowSec int64) func([16]byte) ([32]byte, bool) {
	return func(tag [16]byte) ([32]byte, bool) {
		w := MeshWindow(nowSec)
		for _, secret := range p.matches {
			for _, win := range []uint64{w, w - 1} {
				if mt, err := MeshTag(secret, win); err == nil && mt == tag {
					return secret, true
				}
			}
		}
		return [32]byte{}, false
	}
}

// view is what this phone knows about an envelope from a neighbour.
func (p *simPhone) view(from string, nowSec int64) MeshView {
	return MeshView{
		NeighbourBlocked: p.blocked[from],
		Mine:             p.mine(nowSec),
		Seen:             func(k DedupKey) bool { return p.dedup.Contains(k, nowSec*1000) },
	}
}

// send puts a sealed-end-to-end text for peer on every link this phone has.
func (a *simAir) send(t *testing.T, from *simPhone, to string, body []byte, budget uint8) [16]byte {
	t.Helper()
	h, original := a.compose(t, from, to, body, budget)
	env := MeshWrap(&h)
	for _, l := range from.links {
		a.put(t, l, env, original)
	}
	return h.MessageID
}

// sendHeld is send plus a STORE_FORWARD hold on every link, so the sender's
// neighbours may keep the message until its recipient comes near (S6).
func (a *simAir) sendHeld(t *testing.T, from *simPhone, to string, body []byte, budget uint8) [16]byte {
	t.Helper()
	h, original := a.compose(t, from, to, body, budget)
	secret, err := MeshAckSecret(from.matches[to], h.MessageID)
	if err != nil {
		t.Fatal(err)
	}
	payload, err := HoldPayload(MeshCommitment(secret), original)
	if err != nil {
		t.Fatal(err)
	}
	env, hold := MeshWrap(&h), HoldWrap(&h)
	for _, l := range from.links {
		a.put(t, l, env, original)
		a.put(t, l, hold, payload)
	}
	return h.MessageID
}

// compose is a sealed-end-to-end text for peer, admitted to the sender's own dedup.
func (a *simAir) compose(t *testing.T, from *simPhone, to string, body []byte, budget uint8) (wire.Header, []byte) {
	t.Helper()
	flags, _ := RequiredFlags(lumosconstants.MessageClassTextMessage)
	h := wire.Header{Version: lumosconstants.ProtocolVersionEncoded, Type: lumosconstants.MessageClassTextMessage, Flags: flags,
		SessionID: from.tag(t, to, a.nowSec), ExpirySeconds: MeshExpiry(a.nowSec), HopLimit: budget}
	h.MessageID[0] = byte(len(from.delivered) + 1)
	h.MessageID[1] = body[0]
	original, err := wire.Encode(&wire.Frame{Header: h, Payload: body})
	if err != nil {
		t.Fatal(err)
	}
	from.dedup.Admit(KeyOf(h.SessionID, h.MessageID), a.nowSec*1000)
	return h, original
}

// linkUp connects two phones and lets each offer what it holds onto the new link (S6).
func (a *simAir) linkUp(t *testing.T, x, y *simPhone, seed byte) {
	t.Helper()
	a.connect(x, y, seed)
	for _, side := range [][2]*simPhone{{x, y}, {y, x}} {
		for _, h := range side[0].held.Offer(a.nowSec, side[0].limiter, side[0].load) {
			a.put(t, side[0].links[side[1].name], h.Header, h.Payload)
		}
	}
}

// disconnect forgets the link between two phones; the air must be quiet first.
func (a *simAir) disconnect(x, y *simPhone) {
	delete(x.links, y.name)
	delete(y.links, x.name)
}

func (a *simAir) put(t *testing.T, l *simLink, env wire.Header, original []byte) {
	t.Helper()
	sealed, err := l.sealer.Seal(env, original)
	if err != nil {
		t.Fatal(err)
	}
	a.queue = append(a.queue, simInFlight{via: l, encoded: sealed})
}

// simNeighbour is the keyed link's peer identity in the simulation: the phone's name.
func simNeighbour(name string) MeshNeighbour {
	var n MeshNeighbour
	copy(n[:], name)
	return n
}

// run delivers everything in flight until the air is quiet.
func (a *simAir) run(t *testing.T) {
	t.Helper()
	for steps := 0; len(a.queue) > 0; steps++ {
		if steps > 1000 {
			t.Fatal("the mesh did not settle: a loop")
		}
		next := a.queue[0]
		a.queue = a.queue[1:]
		a.receive(t, next)
	}
}

func (a *simAir) receive(t *testing.T, in simInFlight) {
	t.Helper()
	me := in.via.to
	back := me.links[in.via.from.name]
	opened, err := back.opener.Open(in.encoded)
	if err != nil {
		t.Fatalf("%s could not open the link frame: %v", me.name, err)
	}
	view := me.view(in.via.from.name, a.nowSec)
	if opened.Header.Type == lumosconstants.MessageClassStoreForward {
		a.receiveHeld(t, me, in.via.from.name, &opened.Header, opened.Payload, view)
		return
	}
	// S5b: the relay rules, then this phone's forwarding budget for the neighbour it came from.
	d := MeshRelayStep(&opened.Header, opened.Payload, a.nowSec, view, me.limiter, simNeighbour(in.via.from.name), me.load)
	if d.Verdict == MeshDeliver || d.Verdict == MeshForward {
		me.dedup.Admit(KeyOf(d.Original.SessionID, d.Original.MessageID), a.nowSec*1000)
	}
	switch d.Verdict {
	case MeshDropLimited:
		me.limited++
	case MeshDeliver:
		inner, err := wire.Decode(opened.Payload)
		if err != nil {
			t.Fatal(err)
		}
		me.delivered = append(me.delivered, inner.Payload)
	case MeshForward:
		me.relayed++
		env := opened.Header
		env.HopLimit = d.ForwardHops
		if me.dishonest {
			env.HopLimit = d.Original.HopLimit // the most a relay can get away with
		}
		if me.inflate {
			env.HopLimit = d.Original.HopLimit + 1
		}
		for name, l := range me.links {
			if name != in.via.from.name {
				a.put(t, l, env, opened.Payload)
			}
		}
	}
}

func TestAMessageCrossesARelayThatCannotReadItAndArrivesOnce(t *testing.T) {
	air := newAir()
	asha, bilal, chen := air.phone(t, "asha", 1), air.phone(t, "bilal", 2), air.phone(t, "chen", 3)
	air.match(t, asha, chen)
	air.connect(asha, bilal, 10)
	air.connect(bilal, chen, 20)
	air.send(t, asha, "chen", []byte("see you at the gate"), lumosconstants.MeshHopDefaultDefault)
	air.run(t)
	if len(chen.delivered) != 1 || !bytes.Equal(chen.delivered[0], []byte("see you at the gate")) {
		t.Fatalf("chen got %q", chen.delivered)
	}
	if len(bilal.delivered) != 0 || bilal.relayed != 1 || bilal.limited != 0 {
		t.Fatalf("bilal relayed %d, delivered %d, limited %d: a relay passes on, never opens, and one text is far inside its budget",
			bilal.relayed, len(bilal.delivered), bilal.limited)
	}
}

func TestARingDoesNotLoopAndEachPhoneRelaysOnce(t *testing.T) {
	air := newAir()
	a, b, c, d := air.phone(t, "a", 1), air.phone(t, "b", 2), air.phone(t, "c", 3), air.phone(t, "d", 4)
	air.match(t, a, c)
	air.connect(a, b, 10)
	air.connect(b, c, 20)
	air.connect(c, d, 30)
	air.connect(d, a, 40)
	air.send(t, a, "c", []byte("ring"), lumosconstants.MeshHopAbsoluteCeilingDefault)
	air.run(t)
	if len(c.delivered) != 1 {
		t.Fatalf("c got %d copies over two routes: dedup delivers it once", len(c.delivered))
	}
	if b.relayed != 1 || d.relayed != 1 || a.relayed != 0 {
		t.Fatalf("relayed b=%d d=%d a=%d", b.relayed, d.relayed, a.relayed)
	}
}

// line builds n phones in a row, the first matched to the last.
func line(t *testing.T, n int) (*simAir, []*simPhone) {
	t.Helper()
	air := newAir()
	phones := make([]*simPhone, n)
	for i := range phones {
		phones[i] = air.phone(t, string(rune('a'+i)), byte(i+1))
		if i > 0 {
			air.connect(phones[i-1], phones[i], byte(10*i))
		}
	}
	air.match(t, phones[0], phones[n-1])
	return air, phones
}

func TestHonestRelaysBoundTheReachAndRefuseARaisedCount(t *testing.T) {
	// a - b - c - d - e: e is four hops from a.
	air, p := line(t, 5)
	air.send(t, p[0], "e", []byte("x"), 3)
	air.run(t)
	if len(p[4].delivered) != 0 || p[3].relayed != 0 {
		t.Fatal("honest relays: a budget of 3 never reaches four hops away")
	}
	// b claims more hops than the sender gave: c refuses it (TRS-PROTO-012).
	air, p = line(t, 5)
	p[1].inflate = true
	air.send(t, p[0], "e", []byte("y"), 3)
	air.run(t)
	if p[2].relayed != 0 || len(p[4].delivered) != 0 {
		t.Fatal("a count above the sender's budget is dropped by the next honest relay")
	}
}

// The residual risk ADR-017 accepted, shown rather than hidden: a dishonest
// relay may reset hops left to the sender's budget (never above it), so a
// chain of colluding relays can carry a message further than the budget's
// reach. Expiry (MESH_FRAME_TTL_SEC plus skew) and dedup still bound it, and
// nobody can read it; an honest phone relays it at most once. Threat model RR-8.
func TestADishonestRelayCanStretchTheReachOnlyUpToTheSendersBudgetPerHop(t *testing.T) {
	air, p := line(t, 5)
	p[1].dishonest = true
	air.send(t, p[0], "e", []byte("y"), 3)
	air.run(t)
	if len(p[4].delivered) != 1 {
		t.Fatal("one dishonest relay restores the budget once")
	}
	air, p = line(t, 8)
	p[1].dishonest = true
	p[4].dishonest = true
	air.send(t, p[0], "h", []byte("z"), lumosconstants.MeshHopAbsoluteCeilingDefault)
	air.run(t)
	if len(p[7].delivered) != 1 {
		t.Fatal("two colluding relays carry it seven hops: the accepted residual risk (RR-8)")
	}
	for _, ph := range p {
		if len(ph.delivered) > 0 && ph != p[7] {
			t.Fatalf("%s is not the recipient and opened nothing", ph.name)
		}
	}
	air, p = line(t, 8)
	p[1].dishonest = true
	p[4].dishonest = true
	air.send(t, p[0], "h", []byte("late"), lumosconstants.MeshHopAbsoluteCeilingDefault)
	air.nowSec += lumosconstants.MeshFrameTTLSecDefault + lumosconstants.MeshClockSkewSecDefault + 1
	air.run(t)
	if len(p[7].delivered) != 0 || p[1].relayed != 0 {
		t.Fatal("expiry still bounds it, whatever the relays claim")
	}
}

func TestABlockedPersonIsNeitherRelayedNorDelivered(t *testing.T) {
	air := newAir()
	asha, bilal, chen := air.phone(t, "asha", 1), air.phone(t, "bilal", 2), air.phone(t, "chen", 3)
	air.match(t, asha, chen)
	air.connect(asha, bilal, 10)
	air.connect(bilal, chen, 20)
	chen.blocked["asha"] = true
	air.send(t, asha, "chen", []byte("hello?"), 3)
	air.run(t)
	if len(chen.delivered) != 0 {
		t.Fatal("chen blocked asha: nothing is delivered")
	}
	air2 := newAir()
	x, y, z := air2.phone(t, "x", 1), air2.phone(t, "y", 2), air2.phone(t, "z", 3)
	air2.match(t, x, z)
	air2.connect(x, y, 10)
	air2.connect(y, z, 20)
	y.blocked["x"] = true
	air2.send(t, x, "z", []byte("via y"), 3)
	air2.run(t)
	if y.relayed != 0 || len(z.delivered) != 0 {
		t.Fatal("y blocked x: it relays nothing from x")
	}
}

func TestAnExpiredMessageStopsWhereverItIs(t *testing.T) {
	air := newAir()
	asha, bilal, chen := air.phone(t, "asha", 1), air.phone(t, "bilal", 2), air.phone(t, "chen", 3)
	air.match(t, asha, chen)
	air.connect(asha, bilal, 10)
	air.connect(bilal, chen, 20)
	air.send(t, asha, "chen", []byte("late"), 3)
	air.nowSec += lumosconstants.MeshFrameTTLSecDefault + lumosconstants.MeshClockSkewSecDefault + 1
	air.run(t)
	if bilal.relayed != 0 || len(chen.delivered) != 0 {
		t.Fatal("past its expiry nobody relays or delivers it")
	}
}

// receiveHeld is the S6 branch: an ack opens a hold this phone keeps; a hold
// is delivered and acked, kept, or dropped for the reason the checks give.
func (a *simAir) receiveHeld(t *testing.T, me *simPhone, from string, env *wire.Header, payload []byte, view MeshView) {
	t.Helper()
	if kind, _ := StoreForwardKind(payload); kind == lumosconstants.StoreForwardLayoutKindAck {
		id, secret, err := DecodeAck(payload)
		if err == nil && me.held.Ack(id, secret, a.nowSec) == AckDeleted {
			me.acked++
		}
		return
	}
	d := me.held.Hold(env, payload, a.nowSec, view, simNeighbour(from), me.load)
	switch d.Verdict {
	case HoldHeld:
		me.holds++
	case HoldDeliver:
		me.dedup.Admit(KeyOf(d.Original.SessionID, d.Original.MessageID), a.nowSec*1000)
		inner, err := wire.Decode(d.Encoded)
		if err != nil {
			t.Fatal(err)
		}
		me.delivered = append(me.delivered, inner.Payload)
		secret, ok := me.pairSecretFor(a.nowSec)(d.Original.SessionID)
		if !ok {
			t.Fatalf("%s delivered a hold it has no pair secret for", me.name)
		}
		header, ack, err := HoldAckFor(d.Original.MessageID, secret)
		if err != nil {
			t.Fatal(err)
		}
		// The ack goes back over the link the hold came on (CR-015 reading 3): the adjacent holder deletes, nobody else hears.
		a.put(t, me.links[from], header, ack)
	}
}
