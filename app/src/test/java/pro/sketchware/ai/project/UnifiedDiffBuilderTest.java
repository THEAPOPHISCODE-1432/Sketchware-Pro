package pro.sketchware.ai.project;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class UnifiedDiffBuilderTest {

    @Test
    public void buildDiff_computesAccurateAdditionsDeletionsAndContext() {
        String oldSrc = ""
                + "package com.demo;\n"
                + "\n"
                + "public class Main {\n"
                + "    void hello() {\n"
                + "        System.out.println(\"old\");\n"
                + "    }\n"
                + "}\n";

        String newSrc = ""
                + "package com.demo;\n"
                + "\n"
                + "public class Main {\n"
                + "    void hello() {\n"
                + "        System.out.println(\"new\");\n"
                + "        System.out.println(\"extra\");\n"
                + "    }\n"
                + "}\n";

        UnifiedDiffBuilder.DiffResult diff = UnifiedDiffBuilder.buildDiff(
                "files/java/Main.java",
                "files/java/Main.java",
                oldSrc,
                newSrc
        );

        assertEquals(2, diff.addedLines);
        assertEquals(1, diff.removedLines);
        assertTrue(diff.unifiedDiff.contains("--- a/files/java/Main.java"));
        assertTrue(diff.unifiedDiff.contains("+++ b/files/java/Main.java"));
        assertTrue(diff.unifiedDiff.contains("@@ "));
        assertTrue(diff.unifiedDiff.contains("-        System.out.println(\"old\");"));
        assertTrue(diff.unifiedDiff.contains("+        System.out.println(\"new\");"));
        assertTrue(diff.unifiedDiff.contains("+        System.out.println(\"extra\");"));
    }

    @Test
    public void buildDiff_handlesLargeFilesWithFallback() {
        StringBuilder a = new StringBuilder();
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < 1400; i++) {
            a.append("line ").append(i).append('\n');
            b.append(i == 700 ? "changed line 700\n" : "line " + i + "\n");
        }
        UnifiedDiffBuilder.DiffResult diff = UnifiedDiffBuilder.buildDiff("big.java", "big.java", a.toString(), b.toString());
        assertEquals(1, diff.addedLines);
        assertEquals(1, diff.removedLines);
        assertTrue(diff.unifiedDiff.contains("-line 700"));
        assertTrue(diff.unifiedDiff.contains("+changed line 700"));
    }
}
