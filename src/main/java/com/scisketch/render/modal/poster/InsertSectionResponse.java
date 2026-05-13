package com.scisketch.render.modal.poster;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.Map;

/**
 * Response body for POST /sketch/v1/poster/insert-section
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public class InsertSectionResponse {

    private Map<String, LayoutNode> layoutState;
    private int numCols;
    private int numRows;

    /** false when canDrop rejects the operation */
    private boolean allowed;

    /** Human-readable reason when allowed=false */
    private String reason;

    public InsertSectionResponse() {}

    public InsertSectionResponse(Map<String, LayoutNode> layoutState, int numCols, int numRows, boolean allowed, String reason) {
        this.layoutState = layoutState;
        this.numCols = numCols;
        this.numRows = numRows;
        this.allowed = allowed;
        this.reason = reason;
    }

    public Map<String, LayoutNode> getLayoutState() { return layoutState; }
    public int getNumCols()                         { return numCols; }
    public int getNumRows()                         { return numRows; }
    public boolean isAllowed()                      { return allowed; }
    public String getReason()                       { return reason; }

    public void setLayoutState(Map<String, LayoutNode> layoutState) { this.layoutState = layoutState; }
    public void setNumCols(int numCols)                             { this.numCols = numCols; }
    public void setNumRows(int numRows)                             { this.numRows = numRows; }
    public void setAllowed(boolean allowed)                         { this.allowed = allowed; }
    public void setReason(String reason)                            { this.reason = reason; }
}
