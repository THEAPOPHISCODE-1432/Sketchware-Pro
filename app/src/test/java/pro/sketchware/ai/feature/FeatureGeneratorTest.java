package pro.sketchware.ai.feature;

import org.junit.Test;

import java.util.List;

import pro.sketchware.ai.generator.AppGenerationParser;
import pro.sketchware.ai.model.FileChangeProposal;
import pro.sketchware.ai.model.ProjectContextSnapshot;
import pro.sketchware.ai.project.AiFileEditParser;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class FeatureGeneratorTest {

    @Test
    public void registry_providesAllTwelveCoreFeatureTemplates() {
        List<FeatureTemplateRegistry.FeatureSpec> features = FeatureTemplateRegistry.getFeatures();
        assertEquals(12, features.size());
        assertEquals("firebase_auth", FeatureTemplateRegistry.findByIdOrDefault("firebase_auth").id);
        assertEquals("multilingual", FeatureTemplateRegistry.findByIdOrDefault("multilingual").id);
    }

    @Test
    public void compatibilityAnalyzer_flagsFirebaseMissingPaymentSecurityAndMissingPermissions() {
        ProjectContextSnapshot snapshot = new ProjectContextSnapshot.Builder()
                .projectId("801")
                .packageName("com.example.shop")
                .targetSdk("34")
                .activities(List.of("MainActivity"))
                .permissions(List.of())
                .build();

        FeatureTemplateRegistry.FeatureSpec fbSpec = FeatureTemplateRegistry.findByIdOrDefault("firebase_auth");
        var reportWithoutFb = FeatureCompatibilityAnalyzer.analyzePreGeneration(
                fbSpec, snapshot, new FeatureCompatibilityAnalyzer.LibraryStatus(false, true));
        assertTrue(reportWithoutFb.hasWarnings());
        assertTrue(reportWithoutFb.warnings.get(0).contains("Firebase"));

        var reportWithFb = FeatureCompatibilityAnalyzer.analyzePreGeneration(
                fbSpec, snapshot, new FeatureCompatibilityAnalyzer.LibraryStatus(true, true));
        assertFalse(reportWithFb.hasWarnings());

        FeatureTemplateRegistry.FeatureSpec paySpec = FeatureTemplateRegistry.findByIdOrDefault("payment_gateway");
        var payPre = FeatureCompatibilityAnalyzer.analyzePreGeneration(
                paySpec, snapshot, new FeatureCompatibilityAnalyzer.LibraryStatus(false, true));
        assertTrue(payPre.hasWarnings());

        AppGenerationParser.ParsedAppBlueprint faultyBlueprint = new AppGenerationParser.ParsedAppBlueprint(
                "Payment flow",
                "Shop",
                "com.example.shop",
                List.of(), // forgot INTERNET permission!
                List.of(),
                List.of(new AiFileEditParser.AiEditSpec(
                        FileChangeProposal.Action.CREATE,
                        "files/java/PaymentClient.java",
                        "",
                        "Checkout",
                        "class PaymentClient { String k = \"sk_live_abc\"; }"
                )),
                "",
                null
        );
        var postAudit = FeatureCompatibilityAnalyzer.auditGeneratedBlueprint(paySpec, faultyBlueprint);
        assertTrue(postAudit.hasWarnings());
        assertTrue(postAudit.warnings.stream().anyMatch(w -> w.contains("INTERNET")));
        assertTrue(postAudit.warnings.stream().anyMatch(w -> w.contains("PaymentClient.java")));
    }
}
