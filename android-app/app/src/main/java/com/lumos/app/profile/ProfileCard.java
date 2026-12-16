/*
 * Lumos - android-app/app / The card at the top of Profile: name and age, how complete, the one next step.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-PRO-001, SRS-PRO-002, SRS-PRO-010, SRS-UX-003, SRS-NFR-A11Y-001
 * ADRs: ADR-003
 * Threading: main
 * Notes: Design v2 (2026-12-17). Kept out of ProfilePanel so that class stays
 * within its budget. A stated answer or "Prefer not to say" both count as
 * answered (SRS-PRO-002); the next step is the first field, in SRS-PRO-001
 * order, with no answer at all. The words match the iPhone's
 * ProfileEditor.card exactly.
 */

package com.lumos.app.profile;

import android.content.Context;
import android.view.View;
import android.widget.TextView;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import com.lumos.app.R;
import java.util.Locale;

/** Draws the Profile card from what is stored. */
final class ProfileCard {

    private final View root;
    private final Context context;

    /**
     * @param root the Profile page holding the card's views
     * @param context for the strings
     */
    ProfileCard(final View root, final Context context) {
        this.root = root;
        this.context = context;
    }

    /**
     * Draws the card.
     *
     * @param profile what is stored now
     */
    void draw(final LocalProfile profile) {
        final FieldValue alias = profile.value(ProfileField.ALIAS);
        final FieldValue age = profile.value(ProfileField.AGE_BAND);
        final String name = alias.kind() == FieldValue.Kind.STATED
                ? alias.text()
                : context.getString(R.string.profile_card_name_unset);
        setText(
                R.id.profile_card_name,
                age.kind() == FieldValue.Kind.STATED
                        ? context.getString(R.string.profile_card_name_age, name, age.text())
                        : name);
        final FieldValue pronouns = profile.value(ProfileField.PRONOUNS);
        setText(
                R.id.profile_card_line,
                pronouns.kind() == FieldValue.Kind.STATED
                        ? pronouns.text()
                        : context.getString(R.string.profile_card_line_default));
        int answered = 0;
        ProfileField next = null;
        for (final ProfileField field : ProfilePanel.EDITED) {
            if (profile.value(field).kind() == FieldValue.Kind.UNSET) {
                if (next == null) {
                    next = field;
                }
            } else {
                answered++;
            }
        }
        final int total = ProfilePanel.EDITED.size();
        final View bar = root.findViewById(R.id.profile_card_progress);
        if (bar instanceof LinearProgressIndicator) {
            final LinearProgressIndicator progress = (LinearProgressIndicator) bar;
            progress.setMax(total);
            progress.setProgress(answered);
            progress.setContentDescription(context.getString(R.string.profile_card_progress, answered, total));
        }
        setText(
                R.id.profile_card_next,
                next == null
                        ? context.getString(R.string.profile_card_done)
                        : context.getString(
                                R.string.profile_card_next,
                                context.getString(ProfilePanel.labelOf(next)).toLowerCase(Locale.ROOT)));
    }

    private void setText(final int id, final CharSequence text) {
        final View view = root.findViewById(id);
        if (view instanceof TextView) {
            ((TextView) view).setText(text);
        }
    }
}
