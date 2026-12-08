package com.fsp.core.approval;

import java.util.Optional;

/**
 * The checker permission a registered plugin declares for one of its approval actions
 * ({@code PLUGIN:<code>:<action>}). Only the Engagement plane hosts plugins; on a plane without
 * this bean every plugin op type is undeclared.
 */
public interface PluginCheckerPermissions {

    Optional<String> checkerPermission(String pluginCode, String action);
}
