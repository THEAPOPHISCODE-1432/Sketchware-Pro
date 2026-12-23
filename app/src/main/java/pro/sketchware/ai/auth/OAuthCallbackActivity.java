package pro.sketchware.ai.auth;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import pro.sketchware.ai.model.AiStudioSection;
import pro.sketchware.ai.ui.AiStudioActivity;

/**
 * Dedicated OAuth 2.0 deep-link callback receiver for pro.sketchware://oauth/callback.
 * Validates incoming redirect scheme/host/path and returns control to AI Studio immediately.
 */
public class OAuthCallbackActivity extends AppCompatActivity {

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        handleIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        handleIntent(intent);
    }

    private void handleIntent(@Nullable Intent intent) {
        Uri data = intent != null ? intent.getData() : null;
        if (data != null && OAuthPkceUtil.isValidRedirectUri(data.toString())) {
            OAuthCallbackDispatcher.dispatchCallback(this, data.toString());
        }
        Intent studioIntent = new Intent(this, AiStudioActivity.class);
        studioIntent.putExtra(AiStudioActivity.EXTRA_SECTION, AiStudioSection.AI_PROVIDERS.name());
        studioIntent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        startActivity(studioIntent);
        finish();
    }
}
