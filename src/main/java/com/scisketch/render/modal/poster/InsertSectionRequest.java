package com.scisketch.render.modal.poster;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;
import java.util.Map;

/**
 * Request body for POST /sketch/v1/poster/insert-section
 *
 * Used for both root-level section insertion (insertSection / addSection)
 * and nested content insertion (insertContent).
 *
 * For content insertion, parentSubType and existingChildSubTypes are populated
 * so the server can run the canDrop rule check before applying the layout.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public class InsertSectionRequest {

    /** Current root or content layoutState (map of id → LayoutNode) */
    private Map<String, LayoutNode> layoutState;

    private int numCols;
    private int numRows;
    private SectionInsertion insertion;

    /** Pre-generated ID that will be assigned to the new node in both layout and sceneGraph */
    private String newSectionId;

    /**
     * "section" | "title" for root insertions.
     * "text" | "imageContainer" | "caption" for content insertions.
     */
    private String subType;

    // ── canDrop fields (only set for content insertions) ────────────────────────

    /** SubType of the parent section/title node. Null for root-level insertions. */
    private String parentSubType;

    /** SubTypes of all existing children in the parent. Used for header uniqueness check. */
    private List<String> existingChildSubTypes;

    public InsertSectionRequest() {}

    public Map<String, LayoutNode> getLayoutState()           { return layoutState; }
    public int getNumCols()                                   { return numCols; }
    public int getNumRows()                                   { return numRows; }
    public SectionInsertion getInsertion()                    { return insertion; }
    public String getNewSectionId()                           { return newSectionId; }
    public String getSubType()                                { return subType; }
    public String getParentSubType()                          { return parentSubType; }
    public List<String> getExistingChildSubTypes()            { return existingChildSubTypes; }

    public void setLayoutState(Map<String, LayoutNode> layoutState)           { this.layoutState = layoutState; }
    public void setNumCols(int numCols)                                       { this.numCols = numCols; }
    public void setNumRows(int numRows)                                       { this.numRows = numRows; }
    public void setInsertion(SectionInsertion insertion)                      { this.insertion = insertion; }
    public void setNewSectionId(String newSectionId)                          { this.newSectionId = newSectionId; }
    public void setSubType(String subType)                                    { this.subType = subType; }
    public void setParentSubType(String parentSubType)                        { this.parentSubType = parentSubType; }
    public void setExistingChildSubTypes(List<String> existingChildSubTypes)  { this.existingChildSubTypes = existingChildSubTypes; }
}
