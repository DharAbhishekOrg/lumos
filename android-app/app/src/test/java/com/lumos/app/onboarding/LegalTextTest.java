/*
 * Lumos - android-app/app / Tests: the legal documents read as text, not as Markdown.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-ONB-002, SRS-NFR-COM-004, TRS-TST-001
 * ADRs: -
 * Threading: test-only
 * Notes: Run over every SHIPPED document, so a new construct in a future
 * edit (a table, a numbered list) fails here before a person sees raw
 * Markdown. The iOS twin, LegalTextTests, holds the same files.
 */

package com.lumos.app.onboarding;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

final class LegalTextTest {

    @Test
    void everyShippedDocumentReadsAsTextWithNoMarkdownOrHeaderLeft() throws Exception {
        for (final LegalDocument document : LegalDocument.values()) {
            final List<LegalText.Block> blocks = LegalText.parse(new String(
                    java.nio.file.Files.readAllBytes(RepoFiles.repoRoot()
                            .resolve("docs")
                            .resolve("legal")
                            .resolve(document.assetName())),
                    java.nio.charset.StandardCharsets.UTF_8));
            assertEquals(LegalText.Kind.TITLE, blocks.get(0).kind(), document + " opens on its title");
            assertEquals(LegalText.Kind.VERSION, blocks.get(1).kind(), document + " shows its version under the title");
            assertTrue(blocks.stream().anyMatch(b -> b.kind() == LegalText.Kind.HEADING), document + " has sections");
            for (final LegalText.Block b : blocks) {
                final String text = b.plain();
                assertFalse(text.isBlank(), document + " has an empty block");
                for (final String raw : new String[] {"<!--", "-->", "**", "](", "`", "Author:", "Implements:"}) {
                    assertFalse(text.contains(raw), document + " shows '" + raw + "' in: " + text);
                }
                assertFalse(text.startsWith("#") || text.startsWith("- "), document + " shows markup: " + text);
            }
        }
    }

    @Test
    void wrappedLinesJoinIntoOneParagraphAndBlankLinesSplitThem() {
        final List<LegalText.Block> blocks = LegalText.parse("# T\n\nOne line\ncontinues here.\n\nNext one.\n");
        assertEquals(3, blocks.size());
        assertEquals("One line continues here.", blocks.get(1).plain());
        assertEquals("Next one.", blocks.get(2).plain());
    }

    @Test
    void bulletsHeadingsBoldAndLinksBecomeTheirOwnShapes() {
        final List<LegalText.Block> blocks = LegalText.parse(
                "<!-- header -->\n# Title\n\n**Document version: 1**\n\n## Part\n\n- first **strong** item\n- see [Rules](rules.md)\n");
        assertEquals(LegalText.Kind.VERSION, blocks.get(1).kind());
        assertEquals("Document version: 1", blocks.get(1).plain());
        assertEquals(LegalText.Kind.HEADING, blocks.get(2).kind());
        assertEquals("Part", blocks.get(2).plain());
        assertEquals(LegalText.Kind.BULLET, blocks.get(3).kind());
        assertEquals(
                List.of(
                        new LegalText.Run("first ", false),
                        new LegalText.Run("strong", true),
                        new LegalText.Run(" item", false)),
                blocks.get(3).runs());
        assertEquals("see Rules", blocks.get(4).plain());
    }
}
