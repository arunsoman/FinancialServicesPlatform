package com.fsp.core.plugin.registry;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fsp.core.approval.PluginCheckerPermissions;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Optional;

/** The checker permission a REGISTERED plugin's manifest declares for one of its approval actions. */
@Slf4j
@Component
public class PluginApprovalPermissions implements PluginCheckerPermissions {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private final PluginTypeRepository pluginTypes;

    public PluginApprovalPermissions(PluginTypeRepository pluginTypes) {
        this.pluginTypes = pluginTypes;
    }

    @Override
    public Optional<String> checkerPermission(String pluginCode, String action) {
        for (var t : pluginTypes.findByCodeAndStatus(pluginCode, "REGISTERED")) {
            try {
                for (var a : MAPPER.readTree(t.manifest).path("approvals")) {
                    String perm = a.path("checkerPermission").asText();
                    if (action.equals(a.path("action").asText()) && !perm.isBlank()) return Optional.of(perm);
                }
            } catch (Exception e) {
                log.warn("plugin_manifest_unreadable code={}", pluginCode);
            }
        }
        return Optional.empty();
    }
}
