/*
 * Lumos - android-app/app / The shipped legal documents as blocks a reading screen can lay out.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-ONB-002, SRS-NFR-COM-004, SRS-UX-007
 * ADRs: -
 * Threading: any (pure)
 * Notes: The documents ship as Markdown (docs/legal), and the onboarding
 * screen used to show that file raw - header comment, hashes and asterisks
 * included. This reads exactly the subset the documents use and nothing
 * more: the leading HTML comment (dropped), "# " title, "## "/"### "
 * headings, paragraphs hard-wrapped over several lines (joined), "- " and
 * "* " bullets, **bold** runs, [text](target) links (the text is kept, the
 * file name dropped) and `code` (kept as text). The "Document version" line
 * becomes its own quiet block. The iOS twin is LegalText.swift, held to the
 * same shipped files by its own tests; the text itself is never changed, so
 * what a person accepts is exactly what LegalDocuments versions.
 */

package com.lumos.app.onboarding;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Parses a shipped legal document into blocks. */
public final class LegalText {

    /** What a block is, which decides how the reading screen draws it. */
    public enum Kind {
        /** The document's title (the "# " line). */
        TITLE,
        /** The "Document version" line, drawn small under the title. */
        VERSION,
        /** A section heading ("## " or "### "). */
        HEADING,
        /** A paragraph of running text. */
        PARAGRAPH,
        /** One item of a bulleted list. */
        BULLET
    }

    /**
     * A stretch of text, bold or not.
     *
     * @param text the characters, with no Markdown left in them
     * @param bold whether it was **bold**
     */
    public record Run(String text, boolean bold) {}

    /**
     * One block of the document.
     *
     * @param kind how it is drawn
     * @param runs its text, in order
     */
    public record Block(Kind kind, List<Run> runs) {

        /**
         * Holds an unmodifiable copy, so the record is immutable.
         *
         * @param kind how it is drawn
         * @param runs its text, in order
         */
        public Block {
            runs = List.copyOf(runs);
        }

        /** @return the block's text without styling */
        public String plain() {
            final StringBuilder out = new StringBuilder();
            for (final Run r : runs) {
                out.append(r.text());
            }
            return out.toString();
        }
    }

    private LegalText() {}

    /**
     * Parses a document.
     *
     * @param markdown the shipped file's text
     * @return its blocks, in order
     */
    public static List<Block> parse(final String markdown) {
        String text = markdown.replace("\r\n", "\n");
        final String trimmed = text.stripLeading();
        if (trimmed.startsWith("<!--")) {
            final int end = trimmed.indexOf("-->");
            text = end < 0 ? "" : trimmed.substring(end + 3);
        }
        final List<Block> blocks = new ArrayList<>();
        final StringBuilder paragraph = new StringBuilder();
        Kind pending = null;
        for (final String raw : text.split("\n", -1)) {
            final String line = raw.strip();
            final Kind kind = kindOf(line);
            if (line.isEmpty() || kind != Kind.PARAGRAPH) {
                flush(blocks, pending, paragraph);
                pending = null;
            }
            if (line.isEmpty()) {
                continue;
            }
            switch (kind) {
                case TITLE -> blocks.add(block(Kind.TITLE, line.substring(2)));
                case HEADING -> blocks.add(block(Kind.HEADING, line.replaceFirst("^#{2,6} ", "")));
                case BULLET -> {
                    pending = Kind.BULLET;
                    paragraph.append(line.substring(2));
                }
                default -> {
                    if (pending == null) {
                        pending = Kind.PARAGRAPH;
                    } else {
                        paragraph.append(' ');
                    }
                    paragraph.append(line);
                }
            }
        }
        flush(blocks, pending, paragraph);
        return blocks;
    }

    private static Kind kindOf(final String line) {
        if (line.startsWith("# ")) {
            return Kind.TITLE;
        }
        if (line.matches("^#{2,6} .*")) {
            return Kind.HEADING;
        }
        if (line.startsWith("- ") || line.startsWith("* ")) {
            return Kind.BULLET;
        }
        return Kind.PARAGRAPH;
    }

    private static void flush(final List<Block> blocks, final Kind kind, final StringBuilder text) {
        if (kind == null || text.length() == 0) {
            text.setLength(0);
            return;
        }
        final Block b = block(kind, text.toString());
        final boolean version =
                kind == Kind.PARAGRAPH && b.plain().toLowerCase(Locale.ROOT).startsWith("document version");
        blocks.add(version ? new Block(Kind.VERSION, List.of(new Run(b.plain(), false))) : b);
        text.setLength(0);
    }

    /** Builds a block, turning the inline Markdown into runs. */
    private static Block block(final Kind kind, final String source) {
        final String noLinks =
                source.replaceAll("\\[([^\\]]+)\\]\\([^)]*\\)", "$1").replace("`", "");
        final List<Run> runs = new ArrayList<>();
        boolean bold = false;
        int from = 0;
        int at;
        while ((at = noLinks.indexOf("**", from)) >= 0) {
            if (at > from) {
                runs.add(new Run(noLinks.substring(from, at), bold));
            }
            bold = !bold;
            from = at + 2;
        }
        if (from < noLinks.length()) {
            runs.add(new Run(noLinks.substring(from), bold));
        }
        return new Block(kind, List.copyOf(runs));
    }
}
