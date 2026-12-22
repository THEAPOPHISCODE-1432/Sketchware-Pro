package pro.sketchware.ai.design;

import org.junit.Test;

import pro.sketchware.ai.model.UiPreviewSummary;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class UiLayoutInspectorTest {

    @Test
    public void inspectLayout_buildsHierarchyDetectsMaterial3AndExtractsPalette() {
        String xml = ""
                + "<androidx.coordinatorlayout.widget.CoordinatorLayout xmlns:android=\"http://schemas.android.com/apk/res/android\"\n"
                + "    xmlns:app=\"http://schemas.android.com/apk/res-auto\"\n"
                + "    android:layout_width=\"match_parent\"\n"
                + "    android:layout_height=\"match_parent\"\n"
                + "    android:background=\"#F8FAFC\">\n"
                + "  <com.google.android.material.card.MaterialCardView\n"
                + "      android:id=\"@+id/hero_card\"\n"
                + "      android:layout_width=\"match_parent\"\n"
                + "      android:layout_height=\"wrap_content\">\n"
                + "    <TextView\n"
                + "        android:id=\"@+id/header_title\"\n"
                + "        android:layout_width=\"wrap_content\"\n"
                + "        android:layout_height=\"wrap_content\"\n"
                + "        android:text=\"Welcome Back\"/>\n"
                + "  </com.google.android.material.card.MaterialCardView>\n"
                + "</androidx.coordinatorlayout.widget.CoordinatorLayout>";

        String colorsXml = ""
                + "<resources>\n"
                + "  <color name=\"colorPrimary\">#4F46E5</color>\n"
                + "  <color name=\"colorSecondary\">#06B6D4</color>\n"
                + "</resources>";

        UiPreviewSummary summary = UiLayoutInspector.inspectLayout(xml, colorsXml);
        assertTrue(summary.isValidXml());
        assertEquals("androidx.coordinatorlayout.widget.CoordinatorLayout", summary.getRootTag());
        assertEquals(3, summary.getTotalViews());
        assertEquals(3, summary.getMaxDepth());
        assertTrue(summary.isUsesMaterialComponents());
        assertTrue(summary.getViewIds().contains("hero_card"));
        assertTrue(summary.getViewIds().contains("header_title"));

        // 2 colors from colors.xml + 1 inline hex from layout background
        assertEquals(3, summary.getPalette().size());
        assertEquals("#4F46E5", summary.getPalette().get(0).getHex());
        assertEquals(0xFF4F46E5, summary.getPalette().get(0).getColorInt());
    }

    @Test
    public void inspectLayout_rejectsMalformedXml() {
        UiPreviewSummary summary = UiLayoutInspector.inspectLayout("<LinearLayout><TextView></LinearLayout>", null);
        assertFalse(summary.isValidXml());
        assertEquals(0, summary.getTotalViews());
    }
}
