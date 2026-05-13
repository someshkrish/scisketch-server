package com.scisketch.render.modal.poster;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.Map;

/** Request body for POST /sketch/v1/poster/heal-layout */
@JsonInclude(JsonInclude.Include.NON_NULL)
public class HealLayoutRequest {

    private Map<String, LayoutNode> layoutState;
    private LayoutNode deletedNode;

    public HealLayoutRequest() {}

    public Map<String, LayoutNode> getLayoutState() { return layoutState; }
    public LayoutNode getDeletedNode()              { return deletedNode; }

    public void setLayoutState(Map<String, LayoutNode> layoutState) { this.layoutState = layoutState; }
    public void setDeletedNode(LayoutNode deletedNode)              { this.deletedNode = deletedNode; }
}
