package com.scisketch.render.modal;

import jakarta.persistence.*;
import com.fasterxml.jackson.annotation.JsonIgnore;

@Entity
@Table(name = "graph_style_overrides")
public class GraphStyleOverride {

    @Id
    @Column(name = "graph_id", length = 36)
    private String graphId;

    @JsonIgnore
    @OneToOne(fetch = FetchType.LAZY)
    @MapsId
    @JoinColumn(name = "graph_id")
    private GraphConfig graphConfig;

    @Column(name = "title", length = 255)
    private String title;

    @Column(name = "x_label", length = 255)
    private String xLabel;

    @Column(name = "y_label", length = 255)
    private String yLabel;

    @Column(name = "title_font_size")
    private Integer titleFontSize;

    @Column(name = "title_font_weight", length = 50)
    private String titleFontWeight;

    @Column(name = "axis_font_size")
    private Integer axisFontSize;

    @Column(name = "axis_font_weight", length = 50)
    private String axisFontWeight;

    @Column(name = "tick_font_size")
    private Integer tickFontSize;

    @Column(name = "selected_palette", length = 100)
    private String selectedPalette;

    @Column(name = "bg_color", length = 50)
    private String bgColor;

    @Column(name = "grid_color", length = 50)
    private String gridColor;

    @Column(name = "show_grid")
    private Boolean showGrid;

    @Column(name = "colors", columnDefinition = "TEXT")
    private String colors; // Store JSON array as string

    @Column(name = "legend_position", length = 50)
    private String legendPosition;

    @Column(name = "text_color", length = 50)
    private String textColor;

    @Column(name = "font_family", length = 100)
    private String fontFamily;

    @Column(name = "font_style", length = 50)
    private String fontStyle;

    @Column(name = "category_label", length = 255)
    private String categoryLabel;

    @Column(name = "value_label", length = 255)
    private String valueLabel;

    public GraphStyleOverride() {
    }

    public String getGraphId() {
        return graphId;
    }

    public void setGraphId(String graphId) {
        this.graphId = graphId;
    }

    public GraphConfig getGraphConfig() {
        return graphConfig;
    }

    public void setGraphConfig(GraphConfig graphConfig) {
        this.graphConfig = graphConfig;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public String getxLabel() {
        return xLabel;
    }

    public void setxLabel(String xLabel) {
        this.xLabel = xLabel;
    }

    public String getyLabel() {
        return yLabel;
    }

    public void setyLabel(String yLabel) {
        this.yLabel = yLabel;
    }

    public Integer getTitleFontSize() {
        return titleFontSize;
    }

    public void setTitleFontSize(Integer titleFontSize) {
        this.titleFontSize = titleFontSize;
    }

    public String getTitleFontWeight() {
        return titleFontWeight;
    }

    public void setTitleFontWeight(String titleFontWeight) {
        this.titleFontWeight = titleFontWeight;
    }

    public Integer getAxisFontSize() {
        return axisFontSize;
    }

    public void setAxisFontSize(Integer axisFontSize) {
        this.axisFontSize = axisFontSize;
    }

    public String getAxisFontWeight() {
        return axisFontWeight;
    }

    public void setAxisFontWeight(String axisFontWeight) {
        this.axisFontWeight = axisFontWeight;
    }

    public Integer getTickFontSize() {
        return tickFontSize;
    }

    public void setTickFontSize(Integer tickFontSize) {
        this.tickFontSize = tickFontSize;
    }

    public String getSelectedPalette() {
        return selectedPalette;
    }

    public void setSelectedPalette(String selectedPalette) {
        this.selectedPalette = selectedPalette;
    }

    public String getBgColor() {
        return bgColor;
    }

    public void setBgColor(String bgColor) {
        this.bgColor = bgColor;
    }

    public String getGridColor() {
        return gridColor;
    }

    public void setGridColor(String gridColor) {
        this.gridColor = gridColor;
    }

    public Boolean getShowGrid() {
        return showGrid;
    }

    public void setShowGrid(Boolean showGrid) {
        this.showGrid = showGrid;
    }

    public String getColors() {
        return colors;
    }

    public void setColors(String colors) {
        this.colors = colors;
    }

    public String getLegendPosition() {
        return legendPosition;
    }

    public void setLegendPosition(String legendPosition) {
        this.legendPosition = legendPosition;
    }

    public String getTextColor() {
        return textColor;
    }

    public void setTextColor(String textColor) {
        this.textColor = textColor;
    }

    public String getFontFamily() {
        return fontFamily;
    }

    public void setFontFamily(String fontFamily) {
        this.fontFamily = fontFamily;
    }

    public String getFontStyle() {
        return fontStyle;
    }

    public void setFontStyle(String fontStyle) {
        this.fontStyle = fontStyle;
    }

    public String getCategoryLabel() {
        return categoryLabel;
    }

    public void setCategoryLabel(String categoryLabel) {
        this.categoryLabel = categoryLabel;
    }

    public String getValueLabel() {
        return valueLabel;
    }

    public void setValueLabel(String valueLabel) {
        this.valueLabel = valueLabel;
    }
}
