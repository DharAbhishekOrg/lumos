/*
 * Lumos - android-app/app / The card list, as thin as a list can be.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-MAT-001, SRS-NBY-008, SRS-NBY-012, SRS-NBY-015
 * ADRs: ADR-002
 * Threading: main
 * Notes: Every decision was made before this class: the controller chose and
 * ordered the cards, the copy is fixed in resources, and the hide action
 * only forwards to the host. The adapter binds what it is handed - a title,
 * a presence line, a hide button - and shows nothing derived from protocol
 * state (SRS-NBY-008: no identifier, no signal number, no distance reaches
 * a view).
 */

package com.lumos.app.nearby;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;
import com.lumos.app.R;
import com.lumos.app.ble.PresenceTable;
import com.lumos.app.match.ConsentDesk;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Binds presence cards into the Nearby list. */
public final class NearbyCardAdapter extends RecyclerView.Adapter<NearbyCardAdapter.Holder> {

    /** One bound card view. */
    public static final class Holder extends RecyclerView.ViewHolder {
        Holder(final View view) {
            super(view);
        }
    }

    private final NearbyHost host;
    private final List<PresenceTable.Card> cards = new ArrayList<>();
    private Map<String, ConsentDesk.Sent> boundSent = Map.of();

    /**
     * Binds the adapter to its host.
     *
     * @param host the running app, for the hide action
     */
    public NearbyCardAdapter(final NearbyHost host) {
        this.host = host;
    }

    /**
     * Replaces the shown cards with the controller's latest decision.
     *
     * @param latest the filtered, ordered cards
     */
    @SuppressWarnings("NotifyDataSetChanged")
    public void submit(final List<PresenceTable.Card> latest) {
        final Map<String, ConsentDesk.Sent> sent = host.consent().sent();
        if (cards.equals(latest) && sent.equals(boundSent)) {
            // The screen redraws every second while discovery runs; rebinding the
            // same cards moved TalkBack's place and could drop a tap (2027-01-01).
            // A card also shows how its request is doing, so a new status rebinds.
            return;
        }
        boundSent = Map.copyOf(sent);
        cards.clear();
        cards.addAll(latest);
        // A venue-sized list is at most a few hundred stable rows; full
        // rebinds stay well inside the SRS-NFR-PERF-009 budget the
        // responsiveness test holds the controller to, and diffing against
        // rotating presence would buy jank-free animations this screen does
        // not have yet. Revisit with WP-10's polish pass.
        notifyDataSetChanged();
    }

    @Override
    @NonNull
    public Holder onCreateViewHolder(@NonNull final ViewGroup parent, final int viewType) {
        final View view = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_nearby_card, parent, false);
        return new Holder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull final Holder holder, final int position) {
        final PresenceTable.Card card = cards.get(position);
        // WP-06 S9b: "Here right now" only when Bluetooth vouches for them; a
        // person known only over Wi-Fi may be anywhere on the network.
        final TextView subtitle = holder.itemView.findViewById(R.id.card_subtitle);
        subtitle.setText(card.onlyOnWifi() ? R.string.nearby_card_subtitle_wifi : R.string.nearby_card_subtitle);
        holder.itemView.findViewById(R.id.card_hide).setOnClickListener(view -> host.hideCard(card.peerKey()));
        // SRS-MAT-001: a request goes only to someone on a card now, from their card.
        final ConsentDesk.Sent sent = host.consent().sent().get(card.peerKey());
        final TextView status = holder.itemView.findViewById(R.id.card_status);
        final View interested = holder.itemView.findViewById(R.id.card_interested);
        status.setVisibility(sent == null ? View.GONE : View.VISIBLE);
        if (sent != null) {
            status.setText(statusText(sent));
        }
        interested.setVisibility(sent == null || sent == ConsentDesk.Sent.UNREACHABLE ? View.VISIBLE : View.GONE);
        interested.setOnClickListener(view -> host.interested(card.peerKey()));
    }

    /**
     * What a sent request's line says.
     *
     * @param sent the request's status
     * @return its string resource
     */
    static int statusText(final ConsentDesk.Sent sent) {
        switch (sent) {
            case SENDING:
                return R.string.nearby_sent_sending;
            case DELIVERED:
                return R.string.nearby_sent_delivered;
            case LIMITED:
                return R.string.nearby_sent_limited;
            case UNREACHABLE:
            default:
                return R.string.nearby_sent_unreachable;
        }
    }

    @Override
    public int getItemCount() {
        return cards.size();
    }
}
