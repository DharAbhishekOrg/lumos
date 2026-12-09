/*
 * Lumos - android-app/app / One legal document, as a proper reading screen.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-ONB-002, SRS-NFR-COM-004, SRS-UX-003, SRS-UX-005, SRS-UX-007
 * ADRs: -
 * Threading: main (the document is a few kilobytes of packaged asset)
 * Notes: Replaces the alert dialog that showed the raw Markdown file. The
 * document is parsed by LegalText and laid out like a well-set article: a
 * large title, the version in small type under it, section headings with
 * room above them, body text at the token size with comfortable line height,
 * bullets with a hanging indent in the brand colour, and generous margins.
 * Headings are marked as headings for TalkBack, so a person can jump between
 * sections. The text shown is exactly the shipped file's, so what is
 * accepted is what LegalDocuments versions. Edge to edge is handled by
 * fitting the system bars, so nothing sits under the status or navigation bar.
 */

package com.lumos.app.onboarding;

import android.content.Context;
import android.content.Intent;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.BulletSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.appcompat.app.AppCompatActivity;
import com.lumos.app.R;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/** Shows one shipped legal document. */
public final class LegalDocumentActivity extends AppCompatActivity {

    private static final String EXTRA_DOCUMENT = "lumos.legalDocument";

    /**
     * @param context the caller
     * @param document the document to show
     * @return the intent that opens it
     */
    public static Intent intent(final Context context, final LegalDocument document) {
        return new Intent(context, LegalDocumentActivity.class).putExtra(EXTRA_DOCUMENT, document.name());
    }

    @Override
    protected void onCreate(final Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        final LegalDocument document = LegalDocument.valueOf(getIntent().getStringExtra(EXTRA_DOCUMENT));

        final LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setFitsSystemWindows(true);
        root.setBackgroundColor(getColor(R.color.lumos_canvas));

        final ImageButton close = new ImageButton(this);
        close.setImageResource(R.drawable.ic_close);
        close.setColorFilter(getColor(R.color.lumos_ink));
        close.setBackgroundResource(android.R.color.transparent);
        close.setContentDescription(getString(R.string.legal_close));
        close.setOnClickListener(v -> finish());
        final int touch = px(R.dimen.lumos_space_12);
        final LinearLayout.LayoutParams closeAt = new LinearLayout.LayoutParams(touch, touch);
        closeAt.gravity = Gravity.END;
        closeAt.setMargins(0, px(R.dimen.lumos_space_2), px(R.dimen.lumos_space_2), 0);
        root.addView(close, closeAt);

        final LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        final int side = px(R.dimen.lumos_space_6);
        page.setPadding(side, 0, side, px(R.dimen.lumos_space_12));
        for (final LegalText.Block block : LegalText.parse(read(document))) {
            page.addView(viewOf(block), spacingOf(block));
        }
        final ScrollView scroll = new ScrollView(this);
        scroll.setClipToPadding(false);
        scroll.addView(page);
        root.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(root);
    }

    private TextView viewOf(final LegalText.Block block) {
        final TextView view = new TextView(this);
        switch (block.kind()) {
            case TITLE -> view.setTextAppearance(R.style.TextAppearance_Lumos_Title1);
            case VERSION -> view.setTextAppearance(R.style.TextAppearance_Lumos_Footnote);
            case HEADING -> view.setTextAppearance(R.style.TextAppearance_Lumos_Title2);
            default -> view.setTextAppearance(R.style.TextAppearance_Lumos_Body);
        }
        if (block.kind() == LegalText.Kind.TITLE) {
            view.setTextColor(getColor(R.color.lumos_ink));
        }
        if ((block.kind() == LegalText.Kind.TITLE || block.kind() == LegalText.Kind.HEADING)
                && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            view.setAccessibilityHeading(true);
        }
        final SpannableStringBuilder text = new SpannableStringBuilder();
        for (final LegalText.Run run : block.runs()) {
            final int start = text.length();
            text.append(run.text());
            if (run.bold()) {
                text.setSpan(new StyleSpan(Typeface.BOLD), start, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                text.setSpan(
                        new ForegroundColorSpan(getColor(R.color.lumos_ink)),
                        start,
                        text.length(),
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
        }
        if (block.kind() == LegalText.Kind.BULLET) {
            final BulletSpan bullet = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                    ? new BulletSpan(
                            px(R.dimen.lumos_space_3), getColor(R.color.lumos_violet), px(R.dimen.lumos_space_1))
                    : new BulletSpan(px(R.dimen.lumos_space_3), getColor(R.color.lumos_violet));
            text.setSpan(bullet, 0, text.length(), Spanned.SPAN_INCLUSIVE_EXCLUSIVE);
        }
        view.setText(text);
        return view;
    }

    private LinearLayout.LayoutParams spacingOf(final LegalText.Block block) {
        final LinearLayout.LayoutParams at =
                new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        switch (block.kind()) {
            case TITLE -> at.setMargins(0, px(R.dimen.lumos_space_2), 0, 0);
            case VERSION -> at.setMargins(0, px(R.dimen.lumos_space_2), 0, px(R.dimen.lumos_space_4));
            case HEADING -> at.setMargins(0, px(R.dimen.lumos_space_8), 0, px(R.dimen.lumos_space_3));
            case BULLET -> at.setMargins(px(R.dimen.lumos_space_2), 0, 0, px(R.dimen.lumos_space_3));
            default -> at.setMargins(0, 0, 0, px(R.dimen.lumos_space_4));
        }
        return at;
    }

    private int px(final int dimen) {
        return getResources().getDimensionPixelSize(dimen);
    }

    private String read(final LegalDocument document) {
        try (InputStream in = getAssets().open(document.assetName())) {
            final ByteArrayOutputStream out = new ByteArrayOutputStream();
            final byte[] buffer = new byte[4096];
            int n;
            while ((n = in.read(buffer)) != -1) {
                out.write(buffer, 0, n);
            }
            return out.toString(StandardCharsets.UTF_8.name());
        } catch (IOException unreadable) {
            return "";
        }
    }
}
