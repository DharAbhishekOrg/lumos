/*
 * Lumos - android-app/app / The Nearby feed bound to its views, for any screen that shows it.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-NBY-003, SRS-NBY-008, SRS-NBY-010, SRS-NBY-014, SRS-NBY-017
 * ADRs: ADR-002
 * Threading: main
 * Notes: Extracted from NearbyActivity (CS2c) so the home shell's Nearby tab
 * and the standalone screen render the host's state the same way: one
 * message or one list, never a spinner (SRS-NBY-014), the indicator only
 * while advertising is really on (SRS-NBY-003), and the one-action stop
 * (SRS-NBY-017). It holds no state of its own beyond the adapter.
 */

package com.lumos.app.nearby;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.text.format.DateFormat;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.slider.Slider;
import com.lumos.app.R;
import com.lumos.app.ble.BlePermissions;
import com.lumos.app.lan.AwarePermission;
import com.lumos.app.onboarding.DiscoveryVisibility;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.function.Consumer;

/** Renders a NearbyHost's state into panel_nearby. */
public final class NearbyPanel {

    /** Asks the person for runtime permissions, for the activity that owns the panel. */
    public interface PermissionAsker {
        /**
         * Asks for the permissions and reports whether all were granted.
         *
         * @param permissions the Android permission names
         * @param granted receives the answer on the main thread
         */
        void ask(String[] permissions, Consumer<Boolean> granted);
    }

    private static final int SECONDS_PER_MINUTE = 60;
    private static final int MINUTES_PER_HOUR = 60;

    private final View root;
    private final NearbyHost host;
    private final NearbyCardAdapter adapter;
    private final ConsentViews consent;
    private PermissionAsker asker;
    private boolean profileNeeded;

    private boolean listing;

    /** The most of the page the people list takes, so some of the controls above always show. */
    private static final float LIST_MOST_OF_PAGE = 0.7f; // lumoslint:allow-literal - the controls keep the rest

    /**
     * Binds the panel.
     *
     * @param root the inflated panel_nearby
     * @param host the running app
     */
    public NearbyPanel(final View root, final NearbyHost host) {
        this.root = root;
        this.host = host;
        this.adapter = new NearbyCardAdapter(host);
        this.consent = new ConsentViews(root, host);
        final RecyclerView list = root.findViewById(R.id.nearby_list);
        list.setLayoutManager(new LinearLayoutManager(root.getContext()));
        // The list's size never depends on its cards (it takes the rest of the
        // page), so a card change need not lay out the scrolling part above it.
        list.setHasFixedSize(true);
        list.setAdapter(adapter);
        final View scroll = root.findViewById(R.id.nearby_scroll);
        if (scroll.getParent() instanceof View page) {
            page.addOnLayoutChangeListener(this::pageResized);
        }
        // Once the cards are laid out, share the page again by the first card's
        // height (it settles in one pass: the share only changes when it must).
        list.addOnLayoutChangeListener((view, l, t, r, b, ol, ot, or, ob) -> {
            if (listing) {
                view.post(() -> scrollFills(!listing));
            }
        });
        root.findViewById(R.id.stop_nearby).setOnClickListener(view -> {
            host.stopNearby();
            render();
        });
        root.findViewById(R.id.vn_hour)
                .setOnClickListener(view -> turnOn(DiscoveryVisibility.Selection.defaultSession()));
        root.findViewById(R.id.vn_custom).setOnClickListener(view -> chooseTime());
        root.findViewById(R.id.vn_how).setOnClickListener(view -> showHowItWorks());
        root.findViewById(R.id.vn_code).setOnClickListener(view -> showCode());
        root.findViewById(R.id.vn_scan).setOnClickListener(view -> scanCode());
        host.setOnVisibilityChanged(this::render);
    }

    /**
     * Sets who asks for the Bluetooth permission when the person turns
     * Visible Nearby on (SRS-ONB-004: asked then, never at launch).
     *
     * @param permissionAsker the owning activity's asker, or null
     */
    public void setPermissionAsker(final PermissionAsker permissionAsker) {
        this.asker = permissionAsker;
    }

    /**
     * The owning activity came on screen or left it. Coming on screen resumes
     * the radio and draws; leaving pauses nothing by itself: the radio pauses
     * only when Lumos as a whole leaves the screen ({@link AppOnScreen}), so
     * opening a chat or any other Lumos screen keeps the person visible.
     *
     * @param active true while on screen
     */
    public void setForeground(final boolean active) {
        if (!active) {
            return;
        }
        final VisibleNearbyController vn = host.visibleNearby();
        if (vn != null) {
            vn.setForeground(true);
        }
        render();
    }

    private void turnOn(final DiscoveryVisibility.Selection selection) {
        if (host.visibleNearby() == null) {
            return;
        }
        // SRS-PRO-010: an empty, incomplete or paused profile never becomes
        // visible. The check reads the store off the main thread and fails closed.
        host.checkProfileShowable(showable -> {
            profileNeeded = !showable;
            if (showable) {
                turnOnWithPermissions(selection);
            } else {
                render();
            }
        });
    }

    private void turnOnWithPermissions(final DiscoveryVisibility.Selection selection) {
        final VisibleNearbyController vn = host.visibleNearby();
        if (vn == null) {
            return;
        }
        final Context context = root.getContext();
        // Being visible now also means looking and connecting (scan, connect,
        // advertise on 31+; fine location below), so ask for all of them at once.
        final List<String> missing = new ArrayList<>();
        for (final String permission : BlePermissions.requiredRuntimePermissions(Build.VERSION.SDK_INT)) {
            if (ContextCompat.checkSelfPermission(context, permission) != PackageManager.PERMISSION_GRANTED) {
                missing.add(permission);
            }
        }
        if (missing.isEmpty() || asker == null) {
            offerWifiThen(() -> vn.turnOn(selection));
            return;
        }
        asker.ask(missing.toArray(new String[0]), granted -> {
            if (granted) {
                offerWifiThen(() -> vn.turnOn(selection));
            } else {
                vn.permissionRefused();
                render();
            }
        });
    }

    /**
     * WP-06 S10 (owner ruling 2026-12-29, point 4): on Android 13+ hardware with
     * Wi-Fi Aware, the first time only, one plain line and then the system's
     * "Nearby devices" question. Whatever the answer, Visible Nearby turns on,
     * and Lumos never asks again.
     */
    private void offerWifiThen(final Runnable turnOn) {
        final Context context = root.getContext();
        final PermissionAsker ask = asker;
        if (ask == null || !AwarePermission.shouldAsk(context)) {
            turnOn.run();
            render();
            return;
        }
        AwarePermission.asked(context);
        new MaterialAlertDialogBuilder(context)
                .setTitle(R.string.aware_offer_title)
                .setMessage(R.string.aware_offer_body)
                .setPositiveButton(
                        R.string.aware_offer_continue,
                        (d, w) -> ask.ask(new String[] {AwarePermission.NEARBY_WIFI}, granted -> {
                            turnOn.run();
                            render();
                        }))
                .setNegativeButton(R.string.aware_offer_not_now, (d, w) -> {
                    turnOn.run();
                    render();
                })
                .setOnCancelListener(d -> {
                    turnOn.run();
                    render();
                })
                .show();
    }

    private void chooseTime() {
        final Context context = root.getContext();
        final Slider slider = new Slider(context);
        slider.setValueFrom(DiscoveryVisibility.Selection.minimumSeconds() / (float) SECONDS_PER_MINUTE);
        slider.setValueTo(DiscoveryVisibility.Selection.maximumSeconds() / (float) SECONDS_PER_MINUTE);
        slider.setStepSize(DiscoveryVisibility.Selection.minimumSeconds() / (float) SECONDS_PER_MINUTE);
        slider.setValue(DiscoveryVisibility.Selection.defaultSession().durationSeconds() / (float) SECONDS_PER_MINUTE);
        slider.setLabelFormatter(value -> label(context, (int) value));
        final TextView note = new TextView(context);
        note.setText(R.string.visible_nearby_custom_note);
        final LinearLayout box = new LinearLayout(context);
        box.setOrientation(LinearLayout.VERTICAL);
        final int pad = (int) (24 * context.getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad / 2, pad, 0);
        box.addView(slider);
        box.addView(note);
        new MaterialAlertDialogBuilder(context)
                .setTitle(R.string.visible_nearby_duration_custom)
                .setView(box)
                .setPositiveButton(
                        R.string.visibility_turn_on,
                        (dialog, which) -> turnOn(DiscoveryVisibility.Selection.customDuration(
                                (int) slider.getValue() * SECONDS_PER_MINUTE)))
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    /** Opens "Your code": the meet-by-code QR (ADR-019), while Visible Nearby runs. */
    private void showCode() {
        final com.lumos.app.ble.MeetByCode meet = host.meetByCode();
        if (meet != null) {
            new ShowCodeSheet(root.getContext(), meet).show();
        }
    }

    /** Opens "Scan their code": the camera reads the other person's code (ADR-019), while Visible Nearby runs. */
    private void scanCode() {
        final com.lumos.app.ble.MeetByCode meet = host.meetByCode();
        final VisibleNearbyController vn = host.visibleNearby();
        if (meet != null) {
            new ScanCodeSheet(root.getContext(), meet, asker, vn != null && vn.visible()).show();
        }
    }

    /** Opens "How this works": the Visible Nearby rules, word for word, as a bottom sheet. */
    @SuppressLint("InflateParams") // a bottom sheet's content has no parent until setContentView
    private void showHowItWorks() {
        final Context context = root.getContext();
        final BottomSheetDialog sheet = new BottomSheetDialog(context);
        final View content = LayoutInflater.from(context).inflate(R.layout.sheet_nearby_how, null, false);
        content.findViewById(R.id.how_done).setOnClickListener(view -> sheet.dismiss());
        sheet.setContentView(content);
        sheet.show();
    }

    private static String label(final Context context, final int minutes) {
        return context.getString(
                R.string.visible_nearby_custom_value, minutes / MINUTES_PER_HOUR, minutes % MINUTES_PER_HOUR);
    }

    private void renderVisibleNearby() {
        final View section = root.findViewById(R.id.visible_nearby_section);
        final VisibleNearbyController vn = host.visibleNearby();
        if (vn == null) {
            section.setVisibility(View.GONE);
            return;
        }
        vn.refresh();
        section.setVisibility(View.VISIBLE);
        renderVisibleNearbyLook(vn.visible());
        final Context context = root.getContext();
        final TextView status = root.findViewById(R.id.vn_status);
        if (vn.visible()) {
            final String until = DateFormat.getTimeFormat(context).format(new Date(vn.expiresAtMillis()));
            status.setText(context.getString(R.string.visible_nearby_indicator_until, until));
        } else if (vn.endedOnItsOwn()) {
            status.setText(R.string.visible_nearby_expired);
        } else {
            status.setText(R.string.visibility_off_body);
        }
        // S7i: an honest line while the scan is slowed for heat or battery.
        root.findViewById(R.id.vn_saving).setVisibility(vn.visible() && host.scanSaving() ? View.VISIBLE : View.GONE);
        root.findViewById(R.id.vn_hour).setVisibility(vn.visible() ? View.GONE : View.VISIBLE);
        root.findViewById(R.id.vn_custom).setVisibility(vn.visible() ? View.GONE : View.VISIBLE);
        final int codes = vn.visible() && host.meetByCode() != null ? View.VISIBLE : View.GONE;
        root.findViewById(R.id.vn_code).setVisibility(codes);
        root.findViewById(R.id.vn_scan).setVisibility(codes);
        final TextView problem = root.findViewById(R.id.vn_problem);
        if (vn.visible()) {
            profileNeeded = false;
        }
        if (profileNeeded && vn.problem() == null) {
            problem.setVisibility(View.VISIBLE);
            problem.setText(R.string.visible_nearby_profile_needed);
        } else if (vn.problem() == null) {
            problem.setVisibility(View.GONE);
        } else {
            problem.setVisibility(View.VISIBLE);
            problem.setText(problemText(vn.problem()));
        }
    }

    /**
     * Design v2: not visible shows the quiet hero, its state chip and heading;
     * visible turns the section into a tonal card whose chip says so.
     */
    private void renderVisibleNearbyLook(final boolean visible) {
        final View section = root.findViewById(R.id.visible_nearby_section);
        root.findViewById(R.id.vn_hero).setVisibility(visible ? View.GONE : View.VISIBLE);
        root.findViewById(R.id.vn_title).setVisibility(visible ? View.GONE : View.VISIBLE);
        final TextView chip = root.findViewById(R.id.vn_state_chip);
        chip.setText(visible ? R.string.visible_nearby_state_on : R.string.visible_nearby_state_off);
        chip.setTextColor(
                ContextCompat.getColor(root.getContext(), visible ? R.color.lumos_ink : R.color.lumos_ink_muted));
        section.setBackgroundResource(visible ? R.drawable.bg_card_live : 0);
        final int pad = visible ? root.getResources().getDimensionPixelSize(R.dimen.lumos_space_6) : 0;
        section.setPadding(pad, pad, pad, pad);
    }

    private static int problemText(final VisibleNearbyController.RadioProblem problem) {
        switch (problem) {
            case BLUETOOTH_OFF:
                return R.string.visible_nearby_problem_bluetooth_off;
            case NOT_ALLOWED:
                return R.string.visible_nearby_problem_not_allowed;
            case UNSUPPORTED:
                return R.string.visible_nearby_problem_unsupported;
            case PAUSED_BY_LUMOS:
                return R.string.visible_nearby_problem_paused;
            case REFUSED:
            default:
                return R.string.visible_nearby_problem_refused;
        }
    }

    /** Renders the host's current state. */
    public void render() {
        renderVisibleNearby();
        consent.render();
        final FeedState state = host.currentState();
        final TextView message = root.findViewById(R.id.state_message);
        final RecyclerView list = root.findViewById(R.id.nearby_list);
        // SRS-NBY-017's one-action stop, and the indicator beside it, show while
        // Nearby is running (scanning runs exactly while advertising does). With
        // nothing running there is nothing to stop, so no dead button and no
        // empty row: the screen's one action is Be visible, as on iPhone.
        final int running = host.advertisingActive() ? View.VISIBLE : View.GONE;
        root.findViewById(R.id.visibility_indicator).setVisibility(running);
        final View stop = root.findViewById(R.id.stop_nearby);
        stop.setVisibility(running);
        if (stop.getParent() instanceof View row) {
            row.setVisibility(running);
        }
        if (state.kind() == FeedState.Kind.CARDS) {
            message.setVisibility(View.GONE);
            list.setVisibility(View.VISIBLE);
            scrollFills(false);
            adapter.submit(state.cards());
            return;
        }
        list.setVisibility(View.GONE);
        scrollFills(true);
        message.setVisibility(View.VISIBLE);
        message.setText(messageFor(state.kind()));
    }

    /**
     * The part above the people list scrolls as one (SRS-UX-005): with no list
     * it takes the whole page, so a hero taller than a small phone's screen
     * still reaches "Be visible for an hour"; with people listed it takes only
     * its content's height and the list takes the rest.
     */
    private void scrollFills(final boolean fill) {
        final View scroll = root.findViewById(R.id.nearby_scroll);
        if (!(scroll.getLayoutParams() instanceof LinearLayout.LayoutParams params)) {
            return;
        }
        listing = !fill;
        final int height = fill ? 0 : listedHeight(scroll);
        if (params.height != height) {
            params.height = height;
            params.weight = fill ? 1f : 0f;
            scroll.setLayoutParams(params);
        }
    }

    /**
     * While people are listed, the part above the list takes its own height,
     * but always leaves the list at least lumos_nearby_list_min_height, or the
     * first card's whole height when that is taller (a large text size), up to
     * 70% of the page; it scrolls inside itself beyond that. On most
     * phones at the usual text size nothing changes. Without this, at the largest text size
     * that part is taller than the page and the list got no height at all:
     * nobody nearby could be seen or reached (the two-person journey at the
     * largest text, 2027-01-01).
     */
    private int listedHeight(final View scroll) {
        if (!(scroll.getParent() instanceof View page) || !(scroll instanceof ViewGroup group)) {
            return ViewGroup.LayoutParams.WRAP_CONTENT;
        }
        final View content = group.getChildAt(0);
        if (content == null || page.getHeight() <= 0 || scroll.getWidth() <= 0) {
            return ViewGroup.LayoutParams.WRAP_CONTENT;
        }
        content.measure(
                View.MeasureSpec.makeMeasureSpec(scroll.getWidth(), View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        final int listRoom = Math.min(
                Math.max(root.getResources().getDimensionPixelSize(R.dimen.lumos_nearby_list_min_height), firstCard()),
                Math.round(page.getHeight() * LIST_MOST_OF_PAGE));
        final int cap = Math.max(0, page.getHeight() - listRoom);
        return content.getMeasuredHeight() > cap ? cap : ViewGroup.LayoutParams.WRAP_CONTENT;
    }

    /**
     * The first card's height with the list's padding: at a large text size one card
     * is taller than the floor, and its Interested and Hide must still be on the page.
     */
    private int firstCard() {
        final RecyclerView list = root.findViewById(R.id.nearby_list);
        if (list.getChildCount() == 0) {
            return 0;
        }
        return list.getChildAt(0).getHeight() + list.getPaddingTop() + list.getPaddingBottom();
    }

    /** The page changed size (rotation, a split screen, a new text size): re-share it. */
    private void pageResized(
            final View page,
            final int left,
            final int top,
            final int right,
            final int bottom,
            final int oldLeft,
            final int oldTop,
            final int oldRight,
            final int oldBottom) {
        if (listing && (bottom - top != oldBottom - oldTop || right - left != oldRight - oldLeft)) {
            page.post(() -> scrollFills(false));
        }
    }

    private static int messageFor(final FeedState.Kind kind) {
        switch (kind) {
            case RADIO_OFF:
                return R.string.nearby_state_radio_off;
            case PERMISSION_NEEDED:
                return R.string.nearby_state_permission_needed;
            case RADIO_UNAVAILABLE:
                return R.string.nearby_state_radio_unavailable;
            case RADIO_BUSY:
                return R.string.nearby_state_radio_busy;
            case NOT_YET:
                return R.string.nearby_state_not_yet;
            case NOT_VISIBLE:
                return R.string.nearby_state_not_visible;
            case SCANNING_EMPTY:
            default:
                return R.string.nearby_state_empty;
        }
    }
}
