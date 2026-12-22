package pro.sketchware.ai.ui;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.android.material.bottomsheet.BottomSheetDialogFragment;

import java.util.ArrayList;
import java.util.Map;

import pro.sketchware.R;
import pro.sketchware.ai.mcp.McpServerRepository;
import pro.sketchware.ai.model.AuthType;
import pro.sketchware.ai.model.McpServerConfig;
import pro.sketchware.ai.model.McpTransportType;
import pro.sketchware.ai.security.EndpointValidator;
import pro.sketchware.databinding.DialogMcpServerEditorBinding;
import pro.sketchware.utility.SketchwareUtil;

/**
 * Bottom sheet for adding or configuring Streamable HTTP MCP servers with Keystore secrets.
 */
public class McpServerEditorBottomSheet extends BottomSheetDialogFragment {

    public static final String RESULT_KEY = "mcp_server_editor_saved";
    private static final String ARG_SERVER_ID = "server_id";

    private static final String[] TRANSPORT_LABELS = {
            McpTransportType.STREAMABLE_HTTP.getDisplayName(),
            McpTransportType.STDIO.getDisplayName()
    };

    private static final String[] AUTH_LABELS = {
            "None",
            "Bearer Token (Authorization)",
            "API Key Header",
            "Custom Header"
    };

    private DialogMcpServerEditorBinding binding;
    private McpServerRepository repository;
    @Nullable
    private McpServerConfig editingServer;
    private McpTransportType selectedTransport = McpTransportType.STREAMABLE_HTTP;
    private AuthType selectedAuthType = AuthType.NONE;

    public static McpServerEditorBottomSheet newInstance(@Nullable String serverId) {
        McpServerEditorBottomSheet sheet = new McpServerEditorBottomSheet();
        Bundle args = new Bundle();
        if (serverId != null) {
            args.putString(ARG_SERVER_ID, serverId);
        }
        sheet.setArguments(args);
        return sheet;
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater,
                             @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        binding = DialogMcpServerEditorBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        repository = new McpServerRepository(requireContext());
        String serverId = getArguments() != null ? getArguments().getString(ARG_SERVER_ID) : null;
        editingServer = serverId != null ? repository.getServer(serverId) : null;

        setupDropdowns();
        populateInitialValues();
        binding.btnSaveMcpServer.setOnClickListener(v -> saveServer());
    }

    @Override
    public void onDestroyView() {
        binding = null;
        super.onDestroyView();
    }

    private void setupDropdowns() {
        binding.inputMcpTransport.setAdapter(new ArrayAdapter<>(
                requireContext(), android.R.layout.simple_list_item_1, TRANSPORT_LABELS));
        binding.inputMcpTransport.setOnItemClickListener((p, v, pos, id) -> {
            selectedTransport = pos == 1 ? McpTransportType.STDIO : McpTransportType.STREAMABLE_HTTP;
            if (selectedTransport == McpTransportType.STDIO) {
                binding.mcpTransportLayout.setError(
                        "Stdio CLI subprocesses are disabled inside Android APK sandbox; use Streamable HTTP.");
            } else {
                binding.mcpTransportLayout.setError(null);
            }
        });

        binding.inputMcpAuthType.setAdapter(new ArrayAdapter<>(
                requireContext(), android.R.layout.simple_list_item_1, AUTH_LABELS));
        binding.inputMcpAuthType.setOnItemClickListener((p, v, pos, id) -> {
            selectedAuthType = switch (pos) {
                case 1 -> AuthType.BEARER_TOKEN;
                case 2 -> AuthType.API_KEY_HEADER;
                case 3 -> AuthType.CUSTOM_HEADER;
                default -> AuthType.NONE;
            };
            updateAuthUi();
        });
    }

    private void populateInitialValues() {
        if (editingServer == null) {
            binding.mcpSheetTitle.setText(R.string.ai_mcp_add);
            binding.inputMcpTransport.setText(TRANSPORT_LABELS[0], false);
            binding.inputMcpAuthType.setText(AUTH_LABELS[0], false);
            binding.inputMcpTimeout.setText(String.valueOf(McpServerConfig.DEFAULT_TIMEOUT_SECONDS));
            binding.switchMcpEnabled.setChecked(true);
            updateAuthUi();
            return;
        }

        binding.mcpSheetTitle.setText(R.string.ai_mcp_edit);
        binding.inputMcpName.setText(editingServer.getName());
        binding.inputMcpUrl.setText(editingServer.getServerUrl());
        selectedTransport = editingServer.getTransportType();
        binding.inputMcpTransport.setText(
                selectedTransport == McpTransportType.STDIO ? TRANSPORT_LABELS[1] : TRANSPORT_LABELS[0], false);

        selectedAuthType = editingServer.getAuthType();
        binding.inputMcpAuthType.setText(authLabelFor(selectedAuthType), false);
        binding.inputMcpAuthHeader.setText(editingServer.getAuthHeaderName());
        binding.inputMcpTimeout.setText(String.valueOf(editingServer.getTimeoutSeconds()));
        binding.switchMcpLocalHttp.setChecked(editingServer.isAllowLocalCleartext());
        binding.switchMcpEnabled.setChecked(editingServer.isEnabled());

        if (repository.hasApiKey(editingServer.getId())) {
            binding.mcpApiKeyLayout.setHelperText(getString(R.string.ai_providers_api_key_keep_helper));
            binding.switchMcpClearKey.setVisibility(View.VISIBLE);
        }

        Map<String, String> existingHeaders = repository.getCustomHeaders(editingServer);
        binding.inputMcpCustomHeaders.setText(EndpointValidator.formatCustomHeaders(existingHeaders));
        updateAuthUi();
    }

    private void updateAuthUi() {
        boolean needsSecret = selectedAuthType.requiresSecret();
        binding.mcpAuthHeaderLayout.setVisibility(needsSecret ? View.VISIBLE : View.GONE);
        binding.mcpApiKeyLayout.setVisibility(needsSecret ? View.VISIBLE : View.GONE);
        if (needsSecret && textOf(binding.inputMcpAuthHeader).isEmpty()) {
            binding.inputMcpAuthHeader.setText(selectedAuthType.getDefaultHeaderName());
        }
    }

    private void saveServer() {
        binding.mcpNameLayout.setError(null);
        binding.mcpUrlLayout.setError(null);
        binding.mcpTransportLayout.setError(null);
        binding.mcpCustomHeadersLayout.setError(null);
        binding.mcpTimeoutLayout.setError(null);

        int timeout;
        try {
            timeout = Integer.parseInt(textOf(binding.inputMcpTimeout));
        } catch (NumberFormatException e) {
            binding.mcpTimeoutLayout.setError("Invalid integer");
            return;
        }

        Map<String, String> customHeaders;
        try {
            customHeaders = EndpointValidator.parseCustomHeaders(textOf(binding.inputMcpCustomHeaders));
        } catch (IllegalArgumentException e) {
            binding.mcpCustomHeadersLayout.setError(e.getMessage());
            return;
        }

        McpServerConfig.Builder builder = editingServer != null
                ? editingServer.toBuilder()
                : new McpServerConfig.Builder();

        McpServerConfig candidate = builder
                .name(textOf(binding.inputMcpName))
                .serverUrl(textOf(binding.inputMcpUrl))
                .transportType(selectedTransport)
                .authType(selectedAuthType)
                .authHeaderName(textOf(binding.inputMcpAuthHeader))
                .customHeaderNames(new ArrayList<>(customHeaders.keySet()))
                .timeoutSeconds(timeout)
                .allowLocalCleartext(binding.switchMcpLocalHttp.isChecked())
                .enabled(binding.switchMcpEnabled.isChecked())
                .build();

        try {
            String apiKey = textOf(binding.inputMcpApiKey);
            boolean clearKey = binding.switchMcpClearKey.getVisibility() == View.VISIBLE
                    && binding.switchMcpClearKey.isChecked();
            repository.saveServer(candidate, apiKey, clearKey, customHeaders);
            getParentFragmentManager().setFragmentResult(RESULT_KEY, new Bundle());
            SketchwareUtil.toast("Saved MCP server: " + candidate.getName());
            dismiss();
        } catch (IllegalArgumentException e) {
            String msg = e.getMessage() != null ? e.getMessage() : "Invalid MCP configuration";
            if (msg.contains("name")) {
                binding.mcpNameLayout.setError(msg);
            } else if (msg.contains("Stdio")) {
                binding.mcpTransportLayout.setError(msg);
            } else if (msg.contains("Timeout")) {
                binding.mcpTimeoutLayout.setError(msg);
            } else {
                binding.mcpUrlLayout.setError(msg);
            }
        }
    }

    private static String authLabelFor(AuthType type) {
        return switch (type) {
            case BEARER_TOKEN -> AUTH_LABELS[1];
            case API_KEY_HEADER -> AUTH_LABELS[2];
            case CUSTOM_HEADER -> AUTH_LABELS[3];
            case NONE -> AUTH_LABELS[0];
        };
    }

    private static String textOf(android.widget.TextView tv) {
        return tv.getText() != null ? tv.getText().toString().trim() : "";
    }
}
