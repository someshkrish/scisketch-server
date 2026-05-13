package com.scisketch.render.modal.poster;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.Map;

/** Response body for POST /sketch/v1/poster/heal-layout */
@JsonInclude(JsonInclude.Include.NON_NULL)
public class HealLayoutResponse {

    private Map<String, LayoutNode> layoutState;

    public HealLayoutResponse() {}

    public HealLayoutResponse(Map<String, LayoutNode> layoutState) {
        this.layoutState = layoutState;
    }

    public Map<String, LayoutNode> getLayoutState() { return layoutState; }
    public void setLayoutState(Map<String, LayoutNode> layoutState) { this.layoutState = layoutState; }
}
