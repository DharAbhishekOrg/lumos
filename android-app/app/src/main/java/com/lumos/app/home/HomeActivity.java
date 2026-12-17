/*
 * Lumos - android-app/app / The home shell: Nearby, Matches and Chats under one tab bar.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-UX-008, SRS-UX-012, SRS-RMT-001, SRS-RMT-014, SRS-ONB-001, TRS-UX-011, TRS-AND-003,
 *             TRS-AND-010, SRS-NBY-003, SRS-NBY-017
 * ADRs: ADR-011, ADR-012
 * Threading: main
 * Notes: Thin, like the other screens. Entry is gated exactly as Nearby's is:
 * no host, or a host whose onboarding machine has not opened the product
 * surfaces, means finish() before anything is inflated (SRS-ONB-001). The
 * Nearby tab is NearbyPanel over the same host; Matches and Chats are read on
 * the relay executor through HomeSource, built by HomeLists and drawn here,
 * refreshing while visible so a new message moves its chat to the top. The
 * Chats tab carries a badge with the total unread. A row opens its
 * conversation. The selected tab survives rotation. Kept out of the app
 * switcher's thumbnails like every screen (ADR-011). Discover and Profile
 * join the bar when they exist (CR-008's five tabs). Until a settings place
 * exists, the Chats page starts with the read-receipt switch (SRS-RMT-014):
 * read with the lists on the worker, shown only once the choice is known,
 * and written on the worker; a write that fails puts the switch back.
 * While advertising is really on, every other tab shows a bar saying so with
 * the one-action stop (SRS-NBY-003, SRS-NBY-017).
 */

package com.lumos.app.home;

import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.CompoundButton;
import android.widget.TextView;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.PickVisualMediaRequest;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import com.google.android.material.badge.BadgeDrawable;
import com.google.android.material.bottomnavigation.BottomNavigationView;
import com.google.android.material.divider.MaterialDividerItemDecoration;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.lumos.app.BuildConfig;
import com.lumos.app.LumosApplication;
import com.lumos.app.R;
import com.lumos.app.conversation.ConversationActivity;
import com.lumos.app.nearby.NearbyActivity;
import com.lumos.app.nearby.NearbyHost;
import com.lumos.app.nearby.NearbyPanel;
import com.lumos.app.onboarding.AppSurface;
import com.lumos.app.profile.ProfilePanel;
import com.lumos.app.profile.ProfilePhotoStrip;
import com.lumos.app.profile.ProfilePhotos;
import com.lumos.app.profile.ProfileSource;
import com.lumos.app.safety.RecentsRedaction;
import java.time.Duration;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.Executor;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** The home shell. */
public final class HomeActivity extends AppCompatActivity {

    /** How often the visible lists re-read the store. */
    static final Duration REFRESH = Duration.ofSeconds(4);

    private static final String STATE_TAB = "tab";
    private static volatile HomeSource sourceOverride;
    private static volatile ProfileSource profileOverride;
    private static volatile ProfilePhotos photosOverride;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable refresh = this::refreshLoop;
    private HomeSource source;
    private Executor worker;
    private NearbyPanel nearby;
    private ProfilePanel profile;
    private ActivityResultLauncher<String[]> permissions;
    private ActivityResultLauncher<PickVisualMediaRequest> photoPicker;
    private ProfilePhotoStrip photoStrip;
    private Consumer<Boolean> pendingPermission;
    private HomeAdapters.Matches matches;
    private HomeAdapters.Chats chats;
    private BottomNavigationView tabs;
    private MaterialSwitch readReceipts;
    private int savesInFlight;
    private final CompoundButton.OnCheckedChangeListener onReadReceipts = (button, on) -> saveReadReceipts(on);
    private boolean visible;
    private NearbyHost host;

    /**
     * Replaces the chat stack with a scripted one, for the instrumented test.
     *
     * @param source the source, or null for the real one
     */
    public static void setSource(final HomeSource source) {
        sourceOverride = source;
    }

    /**
     * Replaces the profile store with a scripted one, for the instrumented test.
     *
     * @param source the source, or null for the real one
     */
    public static void setProfileSource(final ProfileSource source) {
        profileOverride = source;
    }

    /**
     * Replaces the profile photos with scripted ones, for the instrumented test.
     *
     * @param photos the photos, or null for the real ones
     */
    public static void setProfilePhotos(final ProfilePhotos photos) {
        photosOverride = photos;
    }

    /**
     * The photo strip, for the instrumented test.
     *
     * @return the strip, or null without a profile
     */
    public ProfilePhotoStrip photoStrip() {
        return photoStrip;
    }

    @Override
    protected void onCreate(final Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        RecentsRedaction.created(this, AppSurface.CONVERSATIONS);
        host = NearbyActivity.host();
        if (host == null || !host.entryAllowed() || !(getApplication() instanceof LumosApplication app)) {
            // SRS-ONB-001: no product surface before consent; nothing was inflated.
            finish();
            return;
        }
        source = sourceOverride != null ? sourceOverride : new RuntimeHomeSource(app);
        worker = app.relayExecutor();
        setContentView(R.layout.activity_home);
        applyInsets();
        nearby = new NearbyPanel(findViewById(R.id.nearby_panel), host);
        final ProfileSource profiles =
                profileOverride != null ? profileOverride : app.host().profiles();
        if (profiles != null) {
            profile = new ProfilePanel(findViewById(R.id.profile_page), profiles, worker);
            // The media store opens after boot; the strip asks for it each time.
            final Supplier<ProfilePhotos> photos = profileOverride != null
                    ? () -> photosOverride
                    : () -> app.host().photos();
            photoStrip = new ProfilePhotoStrip(findViewById(R.id.profile_page), photos, worker, profile);
            // The system photo picker: one picture handed over, no storage permission.
            photoPicker = registerForActivityResult(new ActivityResultContracts.PickVisualMedia(), uri -> {
                if (uri != null) {
                    photoStrip.picked(uri);
                }
            });
            photoStrip.setPicker(() -> photoPicker.launch(new PickVisualMediaRequest.Builder()
                    .setMediaType(ActivityResultContracts.PickVisualMedia.ImageOnly.INSTANCE)
                    .build()));
            profile.attachPhotos(photoStrip);
            if (BuildConfig.DEBUG) {
                // SRS-TRN-015: transport counts, in debug builds only (S12a).
                profile.showDiagnostics(
                        () -> app.routeBook().metrics().snapshot().summary());
            }
        }
        // SRS-ONB-004: the Bluetooth permission is asked when the person turns
        // Visible Nearby on, and only then.
        permissions = registerForActivityResult(new ActivityResultContracts.RequestMultiplePermissions(), result -> {
            final Consumer<Boolean> answer = pendingPermission;
            pendingPermission = null;
            if (answer != null) {
                answer.accept(!result.isEmpty() && !result.containsValue(Boolean.FALSE));
            }
        });
        nearby.setPermissionAsker((names, granted) -> {
            pendingPermission = granted;
            permissions.launch(names);
        });
        matches = new HomeAdapters.Matches(this::open);
        chats = new HomeAdapters.Chats(this::open);
        bindList(R.id.matches_list, matches);
        bindList(R.id.chats_list, chats);
        readReceipts = findViewById(R.id.chats_read_receipts);
        readReceipts.setOnCheckedChangeListener(onReadReceipts);
        ViewCompat.setAccessibilityHeading(findViewById(R.id.home_title), true);
        findViewById(R.id.home_visible_stop).setOnClickListener(v -> {
            host.stopNearby();
            nearby.render();
            drawVisibleBar(tabs.getSelectedItemId());
        });
        tabs = findViewById(R.id.home_tabs);
        tabs.setOnItemSelectedListener(item -> {
            show(item.getItemId());
            return true;
        });
        final int tab =
                savedInstanceState == null ? R.id.tab_nearby : savedInstanceState.getInt(STATE_TAB, R.id.tab_nearby);
        tabs.setSelectedItemId(tab);
        show(tab);
    }

    private void bindList(final int id, final RecyclerView.Adapter<?> adapter) {
        final RecyclerView list = findViewById(id);
        list.setLayoutManager(new LinearLayoutManager(this));
        list.setAdapter(adapter);
        // Design v2: hairlines between rows, inset to the text, none after the last.
        final MaterialDividerItemDecoration divider =
                new MaterialDividerItemDecoration(this, MaterialDividerItemDecoration.VERTICAL);
        divider.setDividerColor(ContextCompat.getColor(this, R.color.lumos_divider));
        divider.setDividerInsetStart(getResources().getDimensionPixelSize(R.dimen.home_row_text_inset));
        divider.setLastItemDecorated(false);
        list.addItemDecoration(divider);
    }

    private void applyInsets() {
        final View root = findViewById(R.id.home_root);
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            final Insets bars =
                    insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return WindowInsetsCompat.CONSUMED;
        });
    }

    /** Shows one tab's page and names it in the title. */
    private void show(final int tab) {
        findViewById(R.id.nearby_panel).setVisibility(tab == R.id.tab_nearby ? View.VISIBLE : View.GONE);
        findViewById(R.id.matches_page).setVisibility(tab == R.id.tab_matches ? View.VISIBLE : View.GONE);
        findViewById(R.id.chats_page).setVisibility(tab == R.id.tab_chats ? View.VISIBLE : View.GONE);
        findViewById(R.id.profile_page).setVisibility(tab == R.id.tab_profile ? View.VISIBLE : View.GONE);
        final int title;
        if (tab == R.id.tab_profile) {
            title = R.string.home_tab_profile;
            if (profile != null) {
                profile.load();
            }
        } else if (tab == R.id.tab_matches) {
            title = R.string.home_tab_matches;
        } else if (tab == R.id.tab_chats) {
            title = R.string.home_tab_chats;
        } else {
            title = R.string.home_tab_nearby;
            nearby.render();
        }
        final TextView heading = findViewById(R.id.home_title);
        heading.setText(title);
        drawVisibleBar(tab);
    }

    /**
     * Shows the visibility bar on every tab but Nearby (which has its own)
     * while advertising is really on (SRS-NBY-003).
     *
     * @param tab the tab being shown
     */
    private void drawVisibleBar(final int tab) {
        findViewById(R.id.home_visible_bar)
                .setVisibility(
                        host != null && host.advertisingActive() && tab != R.id.tab_nearby ? View.VISIBLE : View.GONE);
    }

    @Override
    protected void onSaveInstanceState(final Bundle out) {
        super.onSaveInstanceState(out);
        if (tabs != null) {
            out.putInt(STATE_TAB, tabs.getSelectedItemId());
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        RecentsRedaction.leaving(this, AppSurface.CONVERSATIONS, false);
        if (source == null) {
            return;
        }
        visible = true;
        nearby.setForeground(true);
        reload();
        main.postDelayed(refresh, REFRESH.toMillis());
    }

    @Override
    protected void onPause() {
        RecentsRedaction.leaving(this, AppSurface.CONVERSATIONS, true);
        super.onPause();
        visible = false;
        main.removeCallbacks(refresh);
        if (nearby != null) {
            nearby.setForeground(false);
        }
    }

    private void refreshLoop() {
        if (visible) {
            nearby.render();
            drawVisibleBar(tabs.getSelectedItemId());
            reload();
            main.postDelayed(refresh, REFRESH.toMillis());
        }
    }

    /** Reads on the worker, draws on the main thread. */
    private void reload() {
        final Locale locale = getResources().getConfiguration().getLocales().get(0);
        worker.execute(() -> {
            final HomeLists.Lists lists =
                    HomeLists.build(source.conversations(), System.currentTimeMillis(), ZoneId.systemDefault(), locale);
            final Optional<Boolean> receipts = source.readReceipts();
            main.post(() -> {
                draw(lists);
                if (savesInFlight == 0) {
                    // A read that raced a save would show the old choice.
                    drawReadReceipts(receipts);
                }
            });
        });
    }

    private void draw(final HomeLists.Lists lists) {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        matches.submitList(new ArrayList<>(lists.matches()));
        chats.submitList(new ArrayList<>(lists.chats()));
        findViewById(R.id.matches_empty).setVisibility(lists.matches().isEmpty() ? View.VISIBLE : View.GONE);
        findViewById(R.id.matches_header).setVisibility(lists.matches().isEmpty() ? View.GONE : View.VISIBLE);
        findViewById(R.id.chats_empty).setVisibility(lists.chats().isEmpty() ? View.VISIBLE : View.GONE);
        int unread = 0;
        for (final HomeLists.ChatRow c : lists.chats()) {
            unread += c.unread();
        }
        if (unread > 0) {
            final BadgeDrawable badge = tabs.getOrCreateBadge(R.id.tab_chats);
            badge.setMaxNumber(HomeLists.MAX_UNREAD_SHOWN);
            badge.setNumber(unread);
        } else {
            tabs.removeBadge(R.id.tab_chats);
        }
    }

    private void drawReadReceipts(final Optional<Boolean> choice) {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        final int shown = choice.isPresent() ? View.VISIBLE : View.GONE;
        readReceipts.setVisibility(shown);
        findViewById(R.id.chats_read_receipts_detail).setVisibility(shown);
        if (choice.isPresent() && readReceipts.isChecked() != choice.get()) {
            readReceipts.setOnCheckedChangeListener(null);
            readReceipts.setChecked(choice.get());
            readReceipts.setOnCheckedChangeListener(onReadReceipts);
        }
    }

    private void saveReadReceipts(final boolean on) {
        savesInFlight++;
        worker.execute(() -> {
            final boolean stored = source.setReadReceipts(on);
            main.post(() -> {
                savesInFlight--;
                if (!stored) {
                    // Not stored: show what is true, not what was tapped.
                    drawReadReceipts(Optional.of(!on));
                }
            });
        });
    }

    private void open(final byte[] matchId) {
        startActivity(ConversationActivity.intent(this, matchId));
    }
}
