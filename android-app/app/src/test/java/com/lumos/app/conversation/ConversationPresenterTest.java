/*
 * Lumos - android-app/app / Tests: the conversation screen's rules.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-RMT-003, SRS-RMT-010, SRS-RMT-011, SRS-UX-012
 * ADRs: -
 * Threading: test-only
 * Notes: Against a scripted source: what may be sent, what each bubble
 * offers, what reaches the chat stack, and that a failed or not-ready send
 * is reported so the composer keeps the person's words.
 */

package com.lumos.app.conversation;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.lumos.app.chat.ChatRecords;
import com.lumos.app.relay.ConversationSafety;
import com.lumos.protocol.MessageClass;
import com.lumos.protocol.MessageClassLimits;
import com.lumos.protocol.TextEventKind;
import com.lumos.protocol.chat.DeliveryMachine;
import com.lumos.protocol.chat.RemoteText;
import java.nio.charset.StandardCharsets;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.Test;

class ConversationPresenterTest {

    private static final byte[] MATCH = {1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16};

    /** A chat stack that records what reaches it. */
    private static final class Scripted implements ConversationSource {
        boolean allowed = true;
        ConversationSource.SendOutcome outcome = SendOutcome.QUEUED;
        boolean deleteOk = true;
        int reads;
        int messageReads;
        final List<RemoteText.TextEvent> sent = new ArrayList<>();
        final List<ChatRecords.Message> messages = new ArrayList<>();
        final List<ConversationSafety.Ending> ended = new ArrayList<>();

        @Override
        public boolean entryAllowed(final byte[] matchId) {
            return allowed;
        }

        @Override
        public PeerSummary peer(final byte[] matchId) {
            return new PeerSummary("  Aanya ", PeerSummary.Reach.REMOTE);
        }

        @Override
        public List<ChatRecords.Message> messages(final byte[] matchId) {
            messageReads++;
            return messages;
        }

        @Override
        public boolean online() {
            return false;
        }

        @Override
        public SendOutcome send(final byte[] matchId, final RemoteText.TextEvent event) {
            assertArrayEquals(MATCH, matchId);
            sent.add(event);
            return outcome;
        }

        @Override
        public boolean deleteForMe(final byte[] messageId) {
            return deleteOk;
        }

        @Override
        public void markRead(final byte[] matchId) {
            reads++;
        }

        @Override
        public boolean end(final byte[] matchId, final ConversationSafety.Ending how) {
            assertArrayEquals(MATCH, matchId);
            ended.add(how);
            allowed = false;
            return true;
        }
    }

    private static ConversationRows.Bubble bubble(
            final boolean mine, final DeliveryMachine.State state, final boolean deleted, final String text) {
        return new ConversationRows.Bubble(
                "k",
                new byte[16],
                mine,
                text,
                deleted,
                false,
                "9:00",
                state,
                "",
                "",
                ConversationRows.RunPosition.SINGLE,
                null);
    }

    @Test
    void onlyADraftWithContentThatFitsOneMessageMaySend() {
        assertFalse(ConversationPresenter.canSend(null));
        assertFalse(ConversationPresenter.canSend(""));
        assertFalse(ConversationPresenter.canSend(" \n\t "), "whitespace is not a message");
        assertTrue(ConversationPresenter.canSend("hi"));
        final int max = ConversationPresenter.MAX_TEXT_BYTES;
        assertEquals(
                MessageClassLimits.maxPayloadBytes(MessageClass.TEXT_MESSAGE) - 512,
                max,
                "the limit follows the register's class limit");
        assertTrue(ConversationPresenter.canSend("a".repeat(max)));
        assertFalse(ConversationPresenter.canSend("a".repeat(max + 1)));
        // Counted in bytes, not characters: a four-byte emoji uses four.
        assertFalse(ConversationPresenter.canSend("🙂".repeat(max / 4 + 1)));
        assertTrue(ConversationPresenter.canSend("  " + "a".repeat(max) + "  "), "edges are trimmed before counting");
    }

    @Test
    void aSendCarriesTheTrimmedTextAndReportsEveryOutcome() {
        final Scripted s = new Scripted();
        final ConversationPresenter p = new ConversationPresenter(s, MATCH);
        assertEquals(ConversationPresenter.SendResult.SENT, p.sendText("  Coffee on Saturday?  "));
        assertEquals(TextEventKind.TEXT, s.sent.get(0).kind());
        assertArrayEquals(
                "Coffee on Saturday?".getBytes(StandardCharsets.UTF_8),
                s.sent.get(0).body());
        s.outcome = ConversationSource.SendOutcome.NOT_READY;
        assertEquals(ConversationPresenter.SendResult.NOT_READY, p.sendText("again"));
        s.outcome = ConversationSource.SendOutcome.FAILED;
        assertEquals(ConversationPresenter.SendResult.FAILED, p.sendText("again"));
        s.outcome = ConversationSource.SendOutcome.IDENTITY_CHANGED;
        assertEquals(
                ConversationPresenter.SendResult.IDENTITY_CHANGED,
                p.sendText("again"),
                "a changed identity is its own answer, so the screen can ask for re-verification (SRS-IDN-006)");
        assertEquals(ConversationPresenter.SendResult.EMPTY, p.sendText("   "));
        assertEquals(
                ConversationPresenter.SendResult.TOO_LONG,
                p.sendText("a".repeat(ConversationPresenter.MAX_TEXT_BYTES + 1)));
        assertEquals(4, s.sent.size(), "empty and over-long drafts never reach the chat stack");
    }

    @Test
    void eachBubbleOffersOnlyWhatItCanDo() {
        assertEquals(
                EnumSet.allOf(ConversationPresenter.Action.class),
                ConversationPresenter.actionsFor(bubble(true, DeliveryMachine.State.READ, false, "mine")));
        assertEquals(
                EnumSet.of(
                        ConversationPresenter.Action.REPLY,
                        ConversationPresenter.Action.REACT,
                        ConversationPresenter.Action.COPY,
                        ConversationPresenter.Action.DELETE_FOR_ME),
                ConversationPresenter.actionsFor(bubble(false, DeliveryMachine.State.DELIVERED, false, "theirs")),
                "never delete the other person's message for everyone");
        for (final DeliveryMachine.State waiting :
                List.of(DeliveryMachine.State.QUEUED, DeliveryMachine.State.SENDING)) {
            assertFalse(
                    ConversationPresenter.actionsFor(bubble(true, waiting, false, "going"))
                            .contains(ConversationPresenter.Action.DELETE_FOR_ME),
                    "its sealed envelope would still go, so 'delete for me' would be a lie");
        }
        assertTrue(
                ConversationPresenter.actionsFor(bubble(true, DeliveryMachine.State.SENT, true, ""))
                        .isEmpty(),
                "a deleted message offers nothing");
    }

    @Test
    void reactionsAndDeletesReachTheStackOnlyWhenAllowed() {
        final Scripted s = new Scripted();
        final ConversationPresenter p = new ConversationPresenter(s, MATCH);
        final ConversationRows.Bubble theirs = bubble(false, DeliveryMachine.State.DELIVERED, false, "hey");
        assertEquals(ConversationPresenter.SendResult.SENT, p.react(theirs, "👍"));
        assertEquals(TextEventKind.REACTION, s.sent.get(0).kind());
        assertEquals(ConversationPresenter.SendResult.FAILED, p.react(theirs, "x"), "only the offered reactions");
        assertEquals(ConversationPresenter.SendResult.FAILED, p.deleteForEveryone(theirs));
        assertEquals(
                ConversationPresenter.SendResult.SENT,
                p.deleteForEveryone(bubble(true, DeliveryMachine.State.READ, false, "mine")));
        assertEquals(TextEventKind.DELETE_FOR_EVERYONE, s.sent.get(1).kind());
        assertEquals(2, s.sent.size());
        assertFalse(p.deleteForMe(bubble(true, DeliveryMachine.State.QUEUED, false, "going")));
        assertTrue(p.deleteForMe(theirs));
    }

    @Test
    void aConversationTheStackDoesNotHaveDoesNotOpenAndReadsNothing() {
        final Scripted s = new Scripted();
        s.allowed = false;
        final ConversationPresenter.Screen screen =
                new ConversationPresenter(s, MATCH).load(0, ZoneId.of("UTC"), Locale.UK);
        assertFalse(screen.open());
        assertEquals(0, s.messageReads);
        s.allowed = true;
        final ConversationPresenter.Screen open =
                new ConversationPresenter(s, MATCH).load(0, ZoneId.of("UTC"), Locale.UK);
        assertTrue(open.open());
        assertEquals("Aanya", open.peer().displayName(), "names are trimmed");
        assertFalse(open.online());
    }

    @Test
    void offlineSaysWhetherMessagesStillReachThemAndNeverBlocks() { // SRS-TRN-008, AT-025
        final PeerSummary near = new PeerSummary("", PeerSummary.Reach.HERE_NOW);
        final PeerSummary away = new PeerSummary("", PeerSummary.Reach.REMOTE);
        final PeerSummary noPath = new PeerSummary("", PeerSummary.Reach.WAITS_UNTIL_NEARBY);
        assertEquals(
                ConversationPresenter.Offline.NONE,
                new ConversationPresenter.Screen(true, near, true, List.of()).offline());
        assertEquals(
                ConversationPresenter.Offline.NONE,
                new ConversationPresenter.Screen(true, away, true, List.of()).offline());
        assertEquals(
                ConversationPresenter.Offline.STILL_REACHES_THEM,
                new ConversationPresenter.Screen(true, near, false, List.of()).offline());
        assertEquals(
                ConversationPresenter.Offline.WAITS,
                new ConversationPresenter.Screen(true, away, false, List.of()).offline());
        assertEquals(
                ConversationPresenter.Offline.WAITS,
                new ConversationPresenter.Screen(true, noPath, false, List.of()).offline());
        final Scripted s = new Scripted();
        assertEquals(
                ConversationPresenter.SendResult.SENT,
                new ConversationPresenter(s, MATCH).sendText("still here?"),
                "offline, a message is queued like any other: the composer clears");
    }

    @Test
    void hereNowWinsAndWithoutAnInternetPathTheyWaitUntilTheyMeet() {
        assertEquals(PeerSummary.Reach.HERE_NOW, RuntimeConversationSource.reachOf(true, true));
        assertEquals(PeerSummary.Reach.HERE_NOW, RuntimeConversationSource.reachOf(true, false));
        assertEquals(PeerSummary.Reach.REMOTE, RuntimeConversationSource.reachOf(false, true));
        assertEquals(PeerSummary.Reach.WAITS_UNTIL_NEARBY, RuntimeConversationSource.reachOf(false, false));
    }

    @Test
    void endingPassesTheChoiceThroughOnceAndTheConversationNoLongerOpens() {
        final Scripted s = new Scripted();
        final ConversationPresenter p = new ConversationPresenter(s, MATCH);
        assertTrue(p.end(ConversationSafety.Ending.BLOCK));
        assertEquals(List.of(ConversationSafety.Ending.BLOCK), s.ended, "exactly the confirmed choice, once");
        assertEquals(0, s.sent.size(), "nothing is sent to them: they are not told");
        assertFalse(p.load(0, ZoneId.of("UTC"), Locale.UK).open());
    }

    @Test
    void aReplySendsOnlyTheAnsweredIdAndNeverAnswersADeletedMessage() {
        final Scripted s = new Scripted();
        final ConversationPresenter p = new ConversationPresenter(s, MATCH);
        final ConversationRows.Bubble theirs =
                bubble(false, DeliveryMachine.State.DELIVERED, false, "Coffee on Saturday?");
        assertTrue(ConversationPresenter.actionsFor(theirs).contains(ConversationPresenter.Action.REPLY));
        assertEquals(ConversationPresenter.SendResult.SENT, p.sendReply("  Saturday!  ", theirs));
        final RemoteText.TextEvent sent = s.sent.get(s.sent.size() - 1);
        assertEquals(TextEventKind.REPLY, sent.kind());
        assertArrayEquals(theirs.messageId(), sent.target());
        assertEquals(
                "Saturday!",
                new String(sent.body(), StandardCharsets.UTF_8),
                "only the new words travel; the quoted words are never sent again");

        final ConversationRows.Bubble gone = bubble(false, DeliveryMachine.State.DELIVERED, true, "");
        assertFalse(ConversationPresenter.actionsFor(gone).contains(ConversationPresenter.Action.REPLY));
        final int before = s.sent.size();
        assertEquals(ConversationPresenter.SendResult.FAILED, p.sendReply("hi", gone));
        assertEquals(ConversationPresenter.SendResult.EMPTY, p.sendReply("   ", theirs));
        assertEquals(before, s.sent.size(), "nothing was sent");
    }
}
