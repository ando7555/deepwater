package com.deepwater.tools;

import java.util.List;

/**
 * A product module that offers tools to AI callers (the MCP server and Ask Deepwater) without the tool registry
 * depending on that module. The registry collects every provider bean, so the dependency points from the module to
 * {@code tools}, never back.
 */
public interface ToolProvider {
    /** The tools, in the order they should be listed. */
    List<DeepwaterTools.Tool> tools();

    /** Whether this account may see and call these tools over MCP. Default: every signed-in account. */
    default boolean visibleTo(String accountId) {
        return true;
    }

    /** Whether Ask Deepwater (the in-app assistant) may offer these tools. Default: yes. */
    default boolean offeredToAssistant() {
        return true;
    }
}
