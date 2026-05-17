package com.scisketch.render.modal.poster;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

/**
 * Mirrors layoutEngine.ts: SectionInsertion
 * type: "empty" | "left" | "right" | "top" | "bottom"
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public class SectionInsertion {

    private String type;
    private String targetId;
    private List<String> targetIds;
    private Boolean outer;
    private Boolean groupOuter;

    public SectionInsertion() {}

    public SectionInsertion(String type, String targetId, List<String> targetIds, Boolean outer, Boolean groupOuter) {
        this.type = type;
        this.targetId = targetId;
        this.targetIds = targetIds;
        this.outer = outer;
        this.groupOuter = groupOuter;
    }

    public String getType()             { return type; }
    public String getTargetId()         { return targetId; }
    public List<String> getTargetIds()  { return targetIds; }
    public Boolean getOuter()           { return outer; }
    public Boolean getGroupOuter()      { return groupOuter; }

    public void setType(String type)                    { this.type = type; }
    public void setTargetId(String targetId)            { this.targetId = targetId; }
    public void setTargetIds(List<String> targetIds)    { this.targetIds = targetIds; }
    public void setOuter(Boolean outer)                 { this.outer = outer; }
    public void setGroupOuter(Boolean groupOuter)       { this.groupOuter = groupOuter; }
}
