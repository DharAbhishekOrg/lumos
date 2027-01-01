/*
 * Lumos - android-app/app / Interest requests on the Nearby screen, and the match moment.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-MAT-001, SRS-MAT-002, SRS-MAT-004, SRS-MAT-008, SRS-NBY-009
 * ADRs: ADR-016
 * Threading: main
 * Notes: Draws the host's consent snapshot. A waiting request shows the
 * asker's preview, field by field, exactly as they chose to show it; name
 * and age first. Interested answers yes; Not now sends nothing. When both
 * have said yes, one dialog shows the token both phones show (SRS-MAT-008),
 * and the person is asked to check it before they meet.
 */

package com.lumos.app.nearby;

import android.view.LayoutInflater;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.lumos.app.R;
import com.lumos.app.match.ConsentDesk;
import com.lumos.app.profile.ProfileField;
import com.lumos.app.profile.ProfilePanel;
import java.util.List;
import java.util.Map;

/** The requests list and the match moment. */
final class ConsentViews {

    private final View root;
    private final NearbyHost host;
    private String momentShowing;
    private List<ConsentDesk.Incoming> drawn = List.of();

    ConsentViews(final View root, final NearbyHost host) {
        this.root = root;
        this.host = host;
    }

    /** Draws the latest snapshot. */
    void render() {
        final ConsentDesk.Snapshot snapshot = host.consent();
        if (!snapshot.incoming().equals(drawn)) {
            draw(snapshot.incoming());
        }
        final ConsentDesk.Moment moment = snapshot.moment();
        if (moment != null && !moment.matchIdHex().equals(momentShowing)) {
            momentShowing = moment.matchIdHex();
            show(moment);
        }
    }

    /**
     * Builds the request cards again, only when they changed: the screen redraws
     * every second while discovery runs, and a card built again under a finger
     * lost the tap, and TalkBack's place on it (2027-01-01).
     */
    private void draw(final List<ConsentDesk.Incoming> waiting) {
        final LinearLayout requests = root.findViewById(R.id.nearby_requests);
        requests.removeAllViews();
        final LayoutInflater inflater = LayoutInflater.from(root.getContext());
        for (final ConsentDesk.Incoming incoming : waiting) {
            final View card = inflater.inflate(R.layout.item_incoming_request, requests, false);
            ((TextView) card.findViewById(R.id.request_lines)).setText(lines(incoming.fields()));
            card.findViewById(R.id.request_yes).setOnClickListener(v -> host.interested(incoming.peerKey()));
            card.findViewById(R.id.request_no).setOnClickListener(v -> host.notNow(incoming.peerKey()));
            requests.addView(card);
        }
        requests.setVisibility(waiting.isEmpty() ? View.GONE : View.VISIBLE);
        // A new request is the one thing not to miss: bring the top of the page,
        // where requests are, into view, wherever the person had scrolled to.
        if (waiting.size() > drawn.size()) {
            final View scroll = root.findViewById(R.id.nearby_scroll);
            if (scroll != null) {
                scroll.post(() -> scroll.scrollTo(0, 0));
            }
        }
        drawn = List.copyOf(waiting);
    }

    /**
     * The asker's preview as lines: name and age first, then each field with its label.
     *
     * @param fields the preview
     * @return the text
     */
    String lines(final Map<ProfileField, String> fields) {
        final StringBuilder out = new StringBuilder();
        final String name = fields.getOrDefault(ProfileField.ALIAS, "");
        final String age = fields.getOrDefault(ProfileField.AGE_BAND, "");
        out.append(name.isEmpty() ? age : age.isEmpty() ? name : name + ", " + age);
        for (final Map.Entry<ProfileField, String> e : fields.entrySet()) {
            if (e.getKey() == ProfileField.ALIAS || e.getKey() == ProfileField.AGE_BAND) {
                continue;
            }
            out.append('\n')
                    .append(root.getContext().getString(ProfilePanel.labelOf(e.getKey())))
                    .append(": ")
                    .append(e.getValue());
        }
        return out.toString();
    }

    private void show(final ConsentDesk.Moment moment) {
        final String name =
                moment.name().isEmpty() ? root.getContext().getString(R.string.match_someone) : moment.name();
        final String token = String.join(" ", moment.token().emoji());
        new MaterialAlertDialogBuilder(root.getContext())
                .setTitle(R.string.match_title)
                .setMessage(root.getContext()
                        .getString(
                                R.string.match_body, name, token, moment.token().colorName()))
                .setPositiveButton(R.string.match_ok, (d, w) -> host.momentShown())
                .setOnCancelListener(d -> host.momentShown())
                .show();
    }
}
