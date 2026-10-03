package com.scisketch.render.mcp;

import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** Every registered tool, by name. Duplicate names fail startup rather than silently shadow. */
@Component
public class McpToolRegistry {
    private final Map<String, McpTool> byName = new LinkedHashMap<>();

    public McpToolRegistry(List<McpToolProvider> providers) {
        for (McpToolProvider provider : providers) {
            for (McpTool tool : provider.tools()) {
                if (byName.put(tool.name(), tool) != null) {
                    throw new IllegalStateException("Duplicate MCP tool name: " + tool.name());
                }
            }
        }
    }

    public Optional<McpTool> find(String name) {
        return Optional.ofNullable(byName.get(name));
    }

    /** Tools the given scopes may use, in registration order. */
    public List<McpTool> visibleTo(Set<String> grantedScopes) {
        return byName.values().stream()
                .filter(t -> com.scisketch.render.security.apitoken.ApiScope.satisfies(grantedScopes, t.scope()))
                .toList();
    }

    public List<McpTool> all() {
        return List.copyOf(byName.values());
    }
}
