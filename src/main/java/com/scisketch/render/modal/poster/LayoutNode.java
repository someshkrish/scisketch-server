package com.scisketch.render.modal.poster;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * Mirrors layoutEngine.ts: LayoutNode
 * Uses double for row/col/rowSpan/colSpan to support fractional splits (e.g. 0.5).
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public class LayoutNode {

    private String id;
    private double row;
    private double col;
    private double rowSpan;
    private double colSpan;

    public LayoutNode() {}

    public LayoutNode(String id, double row, double col, double rowSpan, double colSpan) {
        this.id = id;
        this.row = row;
        this.col = col;
        this.rowSpan = rowSpan;
        this.colSpan = colSpan;
    }

    /** Deep copy constructor */
    public LayoutNode(LayoutNode src) {
        this.id = src.id;
        this.row = src.row;
        this.col = src.col;
        this.rowSpan = src.rowSpan;
        this.colSpan = src.colSpan;
    }

    public String getId()       { return id; }
    public double getRow()      { return row; }
    public double getCol()      { return col; }
    public double getRowSpan()  { return rowSpan; }
    public double getColSpan()  { return colSpan; }

    public void setId(String id)            { this.id = id; }
    public void setRow(double row)          { this.row = row; }
    public void setCol(double col)          { this.col = col; }
    public void setRowSpan(double rowSpan)  { this.rowSpan = rowSpan; }
    public void setColSpan(double colSpan)  { this.colSpan = colSpan; }
}
